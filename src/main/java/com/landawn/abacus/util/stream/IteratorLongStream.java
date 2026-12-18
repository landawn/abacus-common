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

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.Set;
import java.util.Spliterators;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.LongBinaryOperator;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;
import java.util.function.LongToIntFunction;
import java.util.function.LongUnaryOperator;
import java.util.function.ObjLongConsumer;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.StreamSupport;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongToFloatFunction;

/**
 * An iterator-based implementation of LongStream that processes long elements sequentially.
 * It wraps a LongIterator: sequential streams over an iterator-like source (a {@code LongIterator}, a generator,
 * most ranges) are of this class, and so is the result of most intermediate operations of any sequential long
 * stream (a stream over an array starts as an {@code ArrayLongStream}).
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public LongStream factory methods rather than instantiating this class directly.
 *
 * @see LongStream
 * @see LongIteratorEx
 */
class IteratorLongStream extends AbstractLongStream {

    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final LongIteratorEx elements;

    /**
     * Constructs an IteratorLongStream from a LongIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * IteratorLongStream stream = new IteratorLongStream(iterator);
     * stream.forEach(System.out::println);   // prints 1, 2, 3, 4, 5
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorLongStream from a LongIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorLongStream stream = new IteratorLongStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorLongStream from a LongIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * LongIterator sortedIterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorLongStream stream = new IteratorLongStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalLong min = stream.min();                // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.getAsLong());  // prints Min: 1
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = LongIteratorEx.of(values);
    }

    @Override
    public LongStream filter(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    @Override
    public LongStream takeWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private LongStream filterByPredicate(final LongPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends LongIteratorEx {
            private LongPredicate predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private long next;

            Selection(final LongPredicate test, final boolean stop) {
                predicate = test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorLongStream owner() {
                return IteratorLongStream.this;
            }

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    if (state > UNBUFFERED) {
                        checkSelection(state == SELECTING);
                        return state == BUFFERED;
                    }
                    if (state <= GROUP_READY) {
                        return state == GROUP_BUFFERED || selectGroup();
                    }
                }

                state = SELECTING;
                try {
                    int skipped = 0;
                    while (elements.hasNext()) {
                        final long candidate = elements.nextLong();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorLongStream.this.isClosed())) {
                            break;
                        }
                    }

                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = state == BUFFERED ? UNBUFFERED : GROUP_READY;
                return next;
            }

            // Keep the stop/continue decision outside tight counting loops. Each failed test
            // consumes just that candidate, as it does during ordinary iteration.
            @Override
            public long count() {
                if (state <= GROUP_READY) {
                    return super.count();
                }

                if (state == EXHAUSTED) {
                    return 0;
                }
                checkSelection(state == SELECTING);
                long result = state == BUFFERED ? 1 : 0;
                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (elements.hasNext() && predicate.test(elements.nextLong())) {
                            result++;
                        }
                    } else {
                        // Keep count cancellable during an endless sequence of rejected values.
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.nextLong())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorLongStream.this.isClosed()) {
                                break;
                            }
                        }
                    }

                    state = EXHAUSTED;
                    return result;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public LongList toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final LongList result = new LongList();
                if (state == EXHAUSTED) {
                    return result;
                }

                if (state == BUFFERED) {
                    result.add(next);
                }

                state = SELECTING;
                try {
                    int skipped = 0;
                    while (elements.hasNext()) {
                        final long candidate = elements.nextLong();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorLongStream.this.isClosed())) {
                            break;
                        }
                    }

                    state = EXHAUSTED;
                    return result;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            // Store the block in the last test slot so short pipelines need no extra field.
            // The earlier tests are still called in source order and keep their own close checks.
            final class Group extends PredicateBlock<Selection> implements LongPredicate {
                private final LongPredicate last = predicate;

                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final long candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final LongIteratorEx input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final long candidate = input.nextLong();
                        for (int i = 0; i < block.size(); i++) {
                            final Selection stage = block.get(i);
                            if (stage.predicate.test(candidate)) {
                                block.accepted(i);
                            } else if (stage.stopOnMismatch || (block.checkClose(i) && stage.owner().isClosed())) {
                                break scan;
                            } else {
                                continue scan;
                            }
                        }

                        next = candidate;
                        state = GROUP_BUFFERED;
                        return true;
                    }

                    // Discard the temporary arrays even when the exhausted iterator is retained.
                    predicate = block.last;
                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = GROUP_READY;
                    block.reset();
                    throw failure;
                }
            }
        }

        return newStream(new Selection(predicate, stopOnMismatch), isSorted());
    }

    @Override
    public LongStream dropWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends LongIteratorEx {
            private boolean hasNext = false;
            private long next = 0;
            private LongPredicate prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final LongPredicate prefix) {
                this.prefix = prefix;
            }

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    return false;
                }

                if (prefix != null) {
                    checkSelection(selecting);
                    selecting = true;
                    try {
                        int fruitless = 0;

                        while (elements.hasNext()) {
                            next = elements.nextLong();

                            if (!prefix.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                            // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                            // stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorLongStream.this.isClosed()) {
                                break;
                            }
                        }

                        prefix = null;
                    } finally {
                        selecting = false;
                    }
                    exhausted = !hasNext;
                    return hasNext;
                }

                if (hasNext || elements.hasNext()) {
                    return true;
                }

                exhausted = true;
                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (exhausted || (prefix != null && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextLong();
            }

        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform extends LongIteratorEx implements MappingCursor {
        private final LongIteratorEx previous;
        private final LongIteratorEx prefix;

        Transform(final LongIteratorEx previous) {
            this.previous = previous;

            if (previous instanceof Transform right && right.prefix instanceof Transform left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final LongIteratorEx selectedInput() {
            return prefix;
        }

        private static boolean sameHeight(Transform left, Transform right) {
            while (left.previous != left.prefix && right.previous != right.prefix) {
                left = (Transform) left.previous;
                right = (Transform) right.previous;
            }

            return left.previous == left.prefix && right.previous == right.prefix;
        }

        @Override
        public final boolean hasNext() {
            LongIteratorEx input = prefix;
            while (input instanceof Transform earlier) {
                input = earlier.prefix;
            }

            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final long nextLong() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.nextLong());
        }

        private static long readSelected(final LongIteratorEx prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform) || !MappingCursor.hasLazyInput(input)) {
                return ((LongIteratorEx) input).nextLong();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            long value = ((LongIteratorEx) MappingCursor.through(input, Transform.class, pending)).nextLong();
            while (!pending.isEmpty()) {
                value = ((Transform) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private long applyBlock(final long value) {
            if (previous != prefix) {
                final Transform right = (Transform) previous;
                final Transform left = (Transform) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }

            return apply(value);
        }

        abstract long apply(long value);
    }

    @Override
    public LongStream map(final LongUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform(elements) {
            @Override
            long apply(final long value) {
                return mapper.applyAsLong(value);
            }
        }, false);
    }

    @Override
    public IntStream mapToInt(final LongToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextLong());
            }

        }, false);
    }

    @Override
    public FloatStream mapToFloat(final LongToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.nextLong());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final LongToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.nextLong());
            }

        }, false);
    }

    @Override
    public <T> Stream<T> mapToObj(final LongFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextLong());
            }

        }, false, null);
    }

    @Override
    public LongStream flatMap(final LongFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new FlatMappedLongIterator() {
            @Override
            LongStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final long element = elements.nextLong();
                    if (closed) {
                        return null;
                    }

                    final LongStream s = mapper.apply(element);
                    if (s instanceof final IteratorLongStream mapped && (mapped.elements == elements || mapped.elements == this)) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream flatmap(final LongFunction<? extends Collection<Long>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new CollectionMappedLongIterator() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final long value = elements.nextLong();
                    if (!closed && open(mapper.apply(value))) {
                        return true;
                    }
                }

                return false;
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream flatMapArray(final LongFunction<long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends LongIteratorEx {
            private MappedArrayCursor<LongIteratorEx, LongFunction<long[]>, long[]> active;

            ArrayIterator(final LongIteratorEx source, final LongFunction<long[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<LongIteratorEx, LongFunction<long[]>, long[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final long value = cursor.input.nextLong();
                        if (active == null) {
                            return false;
                        }

                        final long[] mapped = cursor.mapper.apply(value);
                        if (active == null) {
                            return false;
                        }
                        if (cursor.install(mapped, N.len(mapped))) {
                            return true;
                        }

                        if (--budget == 0) {
                            if (cursor.closeRequested) {
                                return false;
                            }
                            budget = SCAN_CLOSED_CHECK_INTERVAL;
                        }
                    }

                    active = null;
                    return false;
                } finally {
                    cursor.refilling = false;
                }
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                final var cursor = active;
                if (cursor == null || (!cursor.hasNext() && !refill(cursor))) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int index = cursor.index;
                return cursor.takeArray()[index];
            }

            @Override
            public long count() {
                final var cursor = active;
                return cursor == null ? 0 : cursor.countRemaining(this);
            }

            @Override
            public void closeResource() {
                final var cursor = active;
                active = null;
                if (cursor != null) {
                    cursor.closeRequested = true;
                }
            }
        }

        final LongIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapToInt(final LongFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final long element = elements.nextLong();
                    if (closed) {
                        return null;
                    }

                    final IntStream s = mapper.apply(element);
                    if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public FloatStream flatMapToFloat(final LongFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FlatMappedFloatIterator() {
            @Override
            FloatStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final long element = elements.nextLong();
                    if (closed) {
                        return null;
                    }

                    final FloatStream s = mapper.apply(element);
                    if (s instanceof final IteratorFloatStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public DoubleStream flatMapToDouble(final LongFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new FlatMappedDoubleIterator() {
            @Override
            DoubleStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final long element = elements.nextLong();
                    if (closed) {
                        return null;
                    }

                    final DoubleStream s = mapper.apply(element);
                    if (s instanceof final IteratorDoubleStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public <T> Stream<T> flatMapToObj(final LongFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final long element = elements.nextLong();
                    if (isClosed()) {
                        return null;
                    }

                    final Stream<? extends T> s = mapper.apply(element);
                    if (s instanceof final IteratorStream<?> mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public <T> Stream<T> flatmapToObj(final LongFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final long value = elements.nextLong();
                    if (!closed && open(mapper.apply(value))) {
                        return true;
                    }
                }

                return false;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream distinct() throws IllegalStateException {
        assertNotClosed();

        // A descending or reordered range has no duplicates either.
        if (isSorted() || elements instanceof PrimitiveSeries<?> || elements instanceof PrimitiveOrder) {
            final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
                private boolean closed = false;
                // deep review 2026-11-30 G27: volatile copy of closed for the scan loop of hasNext() only (a long run of
                // equal elements is skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private long prev = 0;
                private long next = 0;
                private boolean isFirst = true;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        return false;
                    }

                    if (hasNext || exhausted) {
                        return hasNext;
                    }

                    // Keep the first value lazy. Only a later request may drain a
                    // direct repetition, which cannot run an upstream callback.
                    if (!isFirst && (elements.repeatedSource() != null || isRepeatedOrder(elements))) {
                        elements.count();
                        exhausted = true;
                        return false;
                    }

                    // An input callback must not replace a candidate still being selected.
                    checkSelection(selecting);
                    selecting = true;
                    try {
                        int scanned = 0;

                        while (!closed && elements.hasNext()) {
                            if (closed || ((++scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested)) {
                                return false;
                            }

                            next = elements.nextLong();

                            if (closed) {
                                return false;
                            }

                            if (isFirst) {
                                isFirst = false;
                                hasNext = true;
                                break;
                            } else if (next != prev) {
                                hasNext = true;
                                break;
                            }
                        }

                        if (!hasNext && !closed) {
                            exhausted = true;
                        }
                    } finally {
                        selecting = false;
                    }

                    return hasNext;
                }

                @Override
                public long nextLong() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    prev = next;

                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                    closeRequested = true;
                }
            };

            return newStream(iter, isSorted(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        } else {
            final LongIteratorEx iter = new LongIteratorEx() {
                private LongDistinctSet seen;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G27: volatile copy of closed for the scan loop of hasNext() only (duplicates are
                // skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                private long next = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    if (hasNext || exhausted) {
                        return hasNext;
                    }

                    // An input callback must not replace a candidate still being selected.
                    checkSelection(selecting);
                    selecting = true;
                    try {
                        LongDistinctSet s = seen;

                        // The volatile flag is read between batches of pulls only, outside the inner loop (see SCAN_CLOSED_CHECK_MASK).
                        for (;;) {
                            int budget = SCAN_CLOSED_CHECK_MASK + 1;

                            while (budget > 0 && elements.hasNext()) {
                                budget--;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                final long candidate = elements.nextLong();

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (s == null) {
                                    s = new LongDistinctSet(16);
                                    seen = s;
                                }

                                if (s.add(candidate)) {
                                    next = candidate;

                                    if (closed) {
                                        seen = null;
                                        return false;
                                    }

                                    hasNext = true;
                                    break;
                                }
                            }

                            if (hasNext || budget > 0) { // found one, or the source ended
                                break;
                            }

                            if (closeRequested) {
                                seen = null;
                                return false;
                            }
                        }

                        if (!hasNext) {
                            exhausted = true;
                            seen = null;
                        }
                    } finally {
                        selecting = false;
                    }

                    return hasNext;
                }

                @Override
                public long nextLong() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                    seen = null;
                    closeRequested = true;
                }
            };

            return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        }
    }

    @Override
    public LongStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(LongIteratorEx.empty(), isSorted());
        }

        final class LimitIterator extends LongIteratorEx implements LimitCursor {
            private final IteratorLongStream owner;
            private final LongIteratorEx elements;
            private long remaining;

            LimitIterator(final IteratorLongStream owner, final long requested) {
                this.owner = owner;
                if (owner.elements instanceof LimitIterator previous && owner.directlyFollows(previous.owner)) {
                    elements = previous.elements;
                    remaining = Math.min(previous.remaining, requested);
                } else {
                    elements = owner.elements;
                    remaining = beforeLimit(owner, elements, requested);
                }
            }

            @Override
            public IteratorLongStream parent() {
                return owner;
            }

            @Override
            public LongIteratorEx input() {
                return elements;
            }

            @Override
            public long pending() {
                return remaining;
            }

            @Override
            public boolean hasNext() {
                if (remaining == 0 || !elements.hasNext()) {
                    return false;
                }
                return remaining > 0; // Checking the source can run a child close handler that reads this cursor.
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.nextLong();
                } catch (final Throwable failure) {
                    remaining++;
                    throw failure;
                }
            }

            @Override
            long remainingForCount() {
                return remaining == 0 ? 0 : boundedRemaining(elements.remainingForCount(), remaining);
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                if (remaining == 0) {
                    return 0;
                }

                // Combine another limit without overflowing skipped + cap or reading past either boundary.
                final long bound = prefix ? Math.min(remaining, skipped + Math.min(cap, Long.MAX_VALUE - skipped)) : remaining;
                final long total = elements.tryCountCycle(0, bound, true);
                if (total < 0) {
                    return -1;
                }
                // A downstream limit may consume only a prefix of this retained view.
                remaining = total < bound ? 0 : remaining - total;
                return total <= skipped ? 0 : Math.min(cap, total - skipped);
            }

            @Override
            public long count() {
                final long start = remaining;

                while (remaining > 0) {
                    final long available = remainingForCount();

                    if (available >= 0 && (available == 0 || elements.supportsFailureAtomicAdvance())) {
                        // An overlong limit probes past the final selection. A stepped source
                        // must then consume its trailing gap, just as ordinary iteration does.
                        if (available < remaining && primitiveSource(elements, true) instanceof PrimitiveStep) {
                            final long total = start - remaining + available;
                            advance(remaining);
                            return total;
                        }

                        advance(available);
                        break;
                    }

                    // The entire remainder fits. A fresh period can count without a replay
                    // cache even when no retryable prefix seek is available.
                    if (available > 0 && available < remaining) {
                        final long rest = elements.count();
                        final long total = start - remaining + rest;
                        remaining = 0;
                        return total;
                    }

                    remaining -= skipBufferedInput(remaining);

                    // A cycle becomes sized after caching its first round. Probe again in batches,
                    // without reading ahead on a shorter limit or skipping user callbacks.
                    for (int i = 0; i < SCAN_CLOSED_CHECK_INTERVAL; i++) {
                        if (!hasNext()) {
                            return start - remaining;
                        }

                        nextLong();
                    }
                }

                return start - remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return remaining == 0 || elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || remaining == 0) {
                    return;
                }

                if (!elements.supportsFailureAtomicAdvance()) {
                    super.advance(n);
                    return;
                }

                final long reserved = Math.min(n, remaining);
                if (reserved == 0) {
                    return;
                }

                remaining -= reserved;
                try {
                    elements.advance(reserved);
                } catch (final Throwable failure) {
                    remaining += reserved;
                    throw failure;
                }
            }

            // deep review 2026-11-30 (round 8, T-2): exactly advance(n), counted, as IteratorStream.limit (round 7, step):
            // over a failure-atomic upstream its one bulk advance (which consumes nothing if it throws); over any other
            // this iterator read element by element, in this class's own loop (hasNext()/nextLong() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of LongIteratorEx.advanceResumably's.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || remaining == 0) {
                    return;
                }

                try {
                    if (elements.supportsFailureAtomicAdvance()) {
                        advance(n);
                        return;
                    }
                } catch (final Throwable e) {
                    left[0] = n; // The capability check can itself fail before consuming anything.
                    throw e;
                }

                if (n == 1) {
                    try {
                        if (hasNext()) {
                            nextLong();
                        } else {
                            left[0] = ObjIteratorEx.END_OF_SOURCE;
                        }
                    } catch (final Throwable e) {
                        left[0] = 1;
                        throw e;
                    }

                    return;
                }

                long rest = n;

                while (rest > 0) {
                    try {
                        if (!hasNext()) {
                            left[0] = ObjIteratorEx.END_OF_SOURCE;
                            return;
                        }

                        nextLong();
                    } catch (final Throwable e) {
                        left[0] = rest;
                        throw e;
                    }

                    rest--;
                }
            }
        }

        return newStream(new LimitIterator(this, maxSize), isSorted());
    }

    @Override
    public LongStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends LongIteratorEx implements SkipCursor {
            private LongIteratorEx elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorLongStream owner = IteratorLongStream.this;
                // Leave overflowing prefixes separate so even a cycle larger than long can be skipped exactly.
                if (owner.elements instanceof SkipIterator previous && previous.remainingToSkip > 0 && previous.remainingToSkip <= Long.MAX_VALUE - requested
                        && owner.directlyFollows(previous.parent())) {
                    elements = previous.elements;
                    remainingToSkip = previous.remainingToSkip + requested;
                } else {
                    elements = owner.elements;
                    remainingToSkip = requested;
                }
            }

            @Override
            public IteratorLongStream parent() {
                return IteratorLongStream.this;
            }

            @Override
            public LongIteratorEx input() {
                return elements;
            }

            @Override
            public long pending() {
                return skipping ? -1 : remainingToSkip;
            }

            @Override
            public boolean exhausted() {
                return remainingToSkip < 0;
            }

            @Override
            public void markSkipping(final boolean active) {
                checkSelection(active && skipping);
                skipping = active;
            }

            @Override
            public SkipCursor previousPart() {
                return previousPart;
            }

            @Override
            public void prepend(final SkipCursor first) {
                previousPart = (SkipIterator) first;
                elements = previousPart.elements;
                remainingToSkip += previousPart.remainingToSkip;
            }

            @Override
            public void retryAfter(final long before) {
                // Keep the remaining cumulative distances relative to the new input position.
                final long consumed = before - remainingToSkip;
                if (consumed > 0) {
                    for (SkipIterator part = previousPart; part != null && part.remainingToSkip > 0; part = part.previousPart) {
                        part.remainingToSkip = Math.max(0, part.remainingToSkip - consumed);
                    }
                }
            }

            // deep review 2026-11-30 (round 21): remainingToSkip is -1 once the skip has ended without reaching its
            // count, because the source ended inside it or this stream was closed while it was being read (a reader
            // thread of a downstream buffered() or parallel stage runs this walk, where nothing else stops it: skip(n)
            // with a huge n over an endless source read on for ever after close()). The stream has then ended, and the
            // source is not asked again, as in Stream.skip (round 16). A bulk advance of a failure-atomic source does
            // not tell where it stopped: the source is asked as before after it.
            private void skipElements() {
                if (remainingToSkip <= 0) {
                    return;
                }

                // A callback that probes this iterator mid-skip would consume the same prefix twice.
                markSkipping(true);
                try {
                    final boolean bulk = elements.supportsFailureAtomicAdvance();
                    if (previousPart != null) {
                        skipParts(this, remainingToSkip, bulk);
                    } else {
                        skipPart(parent(), remainingToSkip, bulk);
                    }
                } finally {
                    skipping = false;
                }
            }

            @Override
            public boolean skipPart(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final long length, final boolean bulk) {
                final long suffix = remainingToSkip - length;
                if (bulk) {
                    elements.advance(length);
                } else {
                    while (remainingToSkip > suffix && elements.hasNext()) {
                        elements.nextLong();
                        remainingToSkip--;

                        // A cached cycle can become seekable during this prefix. Keep each
                        // original 1024-element boundary when checking that or cancellation.
                        final long rest = remainingToSkip - suffix;
                        if ((rest & 1023) == 0 && rest > 0) {
                            if (elements.supportsFailureAtomicAdvance()) {
                                elements.advance(rest);
                                remainingToSkip = suffix;
                                break;
                            }

                            if (source.isClosed()) {
                                remainingToSkip = -1;
                                return false;
                            }

                            remainingToSkip -= skipBufferedInput(rest);
                        }
                    }

                    if (remainingToSkip > suffix) {
                        remainingToSkip = -1; // The source ended inside this prefix.
                        return false;
                    }
                }
                remainingToSkip = suffix;
                return true;
            }

            @Override
            public boolean hasNext() {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        return false;
                    }
                }

                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextLong();
            }

            @Override
            public long count() {
                skipElements();

                return remainingToSkip < 0 ? 0 : elements.count();
            }

            @Override
            long remainingForCount() {
                skipElements();
                return remainingToSkip < 0 ? 0 : elements.remainingForCount();
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                if (length == 0) {
                    return remainingToSkip < 0
                            || (remainingToSkip > 0 ? probe(elements, input -> input.coversPrefixForCount(0)) : elements.coversPrefixForCount(0));
                }
                skipElements();
                return remainingToSkip == 0 && elements.coversPrefixForCount(length);
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                if (remainingToSkip < 0) {
                    return 0;
                }
                // Counting the prefix can run source callbacks before the skip commits.
                checkSelection(skipping);
                skipping = remainingToSkip > 0;
                try {
                    final long result = remainingToSkip <= Long.MAX_VALUE - skipped ? elements.tryCountCycle(remainingToSkip + skipped, cap, prefix)
                            : tryCountWideCycle(elements, skipped, remainingToSkip, cap, prefix ? new CycleWindow(parent()) : null);
                    if (result >= 0) {
                        // A prefix spends the skip but leaves the suffix available through an alias.
                        remainingToSkip = prefix ? 0 : -1;
                    }
                    return result;
                } finally {
                    skipping = false;
                }
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return remainingToSkip > 0 ? probe(elements, input -> input.supportsFailureAtomicAdvance()) : elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n2) {
                if (n2 <= 0) {
                    return;
                }

                skipElements();

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                elements.advance(n2);
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n2), as IteratorStream.skip (round 7, step): the rest of the
            // prefix first, then the upstream's own skip - its resumable skip, or its own advance(n) as before if it has
            // one and no resumable one (see ObjIteratorEx.skipKind). upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n2, final long[] left) {
                if (n2 <= 0) {
                    return;
                }

                if (remainingToSkip > 0) {
                    left[0] = n2; // a failure while the prefix is skipped skipped nothing of n2
                    skipElements();
                }

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(elements, n2, left);
                } else {
                    elements.advanceResumably(n2, left);
                }
            }

            @Override
            public long[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_LONG_ARRAY : elements.toArray();
            }

            @Override
            public LongList toList() {
                skipElements();

                return remainingToSkip < 0 ? new LongList() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted());
    }

    @Override
    public LongStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, LONG_COMPARATOR);
    }

    @Override
    public LongStream top(final int n, final Comparator<? super Long> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(LongIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 (coordinator, as G14-3/G33-2): the sorted-tail path emits the n largest in this stream's
        // (ascending) order, so its result is marked sorted, as ArrayLongStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            // deep review 2026-11-30 G27: volatile copy of closed for the pull loops of init() only, read once per
            // SCAN_CLOSED_CHECK_INTERVAL pulls (as in flatmap above): init() reads the whole source without emitting,
            // possibly on another thread than the one that closes.
            private volatile boolean closeRequested = false;
            private boolean initialized = false;
            private boolean initializing;
            private long[] aar = N.EMPTY_LONG_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private LongList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private long[] primitiveHeap;
            private int primitiveHeapSize;
            private InternalUtil.TopCandidates<Long> heap;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return !closed && cursor < to;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final long[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;
                final long ret = a[c];

                if (c + 1 >= to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                }

                return ret;
            }

            @Override
            public long count() {
                if (closed) {
                    return 0;
                }

                if (!initialized) {
                    init();
                }

                if (closed) {
                    return 0;
                }

                final long ret = Math.max(0, to - cursor);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                if (closed) {
                    return;
                }

                cursor = n < to - cursor ? cursor + (int) n : to;

                if (cursor >= to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                }
            }

            @Override
            public long[] toArray() {
                if (closed) {
                    return N.EMPTY_LONG_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final long[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                    return N.EMPTY_LONG_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final long[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
                return res;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }

            // The source and comparator can both close this view. Keep the input read separate from
            // the heap update so neither a failed read nor a failed comparison changes earlier candidates.
            private boolean offerTopByComparator(final InternalUtil.TopCandidates<Long> candidates, final int maxPulls) {
                for (int k = 0; k < maxPulls && !closed; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final Long value = elements.nextLong();
                    if (closed) {
                        return false;
                    }
                    if (candidates.size() < n || (comparator.compare(value, candidates.get(0)) > 0 && !closed)) {
                        candidates.addSelected(value);
                    }
                }

                return !closed;
            }

            @SuppressWarnings("deprecation")
            private void init() {
                // A source or comparison callback can probe this cursor before its candidate buffer is ready.
                checkSelection(initializing);
                initializing = true;
                try {
                    int len = 0;

                    // Keep the window/heap across retries so a failed source read does not drop already-accepted candidates.
                    // Check the volatile close request once per batch. Source callbacks can close this
                    // view synchronously, so the pull loops also check the plain flag around each read.
                    final boolean natural = isSameComparator(comparator, LONG_COMPARATOR);
                    if ((sortedTail || natural) && !closeRequested && !closed && elements instanceof PrimitiveOrder typed) {
                        // Loading closes the input. A handler can close this view during that call.
                        typed.order().load();
                    }

                    if (sortedTail || (natural && (elements.repeatedSource() != null || isRepeatedOrder(elements)))) {
                        if (window == null && !closeRequested && !closed) {
                            skipToTail(elements, n);
                        }

                        while (!closeRequested && !closed) {
                            if (!fillWindow(SCAN_CLOSED_CHECK_INTERVAL)) {
                                break;
                            }
                        }

                        final LongList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_LONG_ARRAY;
                        } else {
                            final int size = w.size();
                            final long[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final long[] res = new long[size];
                                final int tail = size - wc;
                                System.arraycopy(raw, wc, res, 0, tail);
                                System.arraycopy(raw, 0, res, tail, wc);
                                aar = res;
                            }

                            len = size;
                        }
                    } else {
                        if (natural) {
                            final boolean onlyPrefix = !closed && !closeRequested && selectTopPrefix(elements, n);
                            // Boxing-free primitive min-heap using the exact PriorityQueue siftUp / poll+offer transitions so
                            // element order matches the comparator heap path identically.
                            long[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            if (!onlyPrefix && elements instanceof LongIteratorEx.Ordered ordered && !closeRequested && !closed
                                    && ordered.order().loadedRemainingForCount() >= SCAN_CLOSED_CHECK_INTERVAL
                                    && ordered.order().values() instanceof LongStream.RangeIterator range) {
                                final SeriesOrder<Long> order = ordered.order();
                                final int[] ranks = order.topRanks(n, false, () -> closeRequested);
                                if (ranks != null) {
                                    h = new long[n];
                                    while (size < n && ((size & SCAN_CLOSED_CHECK_MASK) != 0 || !closeRequested)) {
                                        h[size] = range.rawAt(order.topIndex(ranks[size], n, false));
                                        size++;
                                    }
                                    if (!closeRequested) {
                                        order.drain();
                                    }
                                }
                            }

                            final int last = n - 1;
                            int pulled = 0;

                            while (!closed && elements.hasNext()) {
                                if (closed) {
                                    break;
                                }
                                final long value = elements.nextLong();

                                if (closed || ((++pulled & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new long[Math.min(n, 16)];
                                        primitiveHeap = h;
                                    } else if (size == h.length) {
                                        h = Arrays.copyOf(h, nextSelectionCapacity(h.length, n));
                                        primitiveHeap = h;
                                    }

                                    siftUp(h, size, value);
                                    primitiveHeapSize = ++size;
                                    if (size == n && onlyPrefix && skipToTail(elements, 0) >= 0) {
                                        break;
                                    }
                                } else if (value > h[0]) {
                                    if (last > 0) {
                                        siftDown(h, 0, last, h[last]);
                                    }

                                    siftUp(h, last, value);
                                }
                            }

                            if (closed || size == 0) {
                                aar = N.EMPTY_LONG_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            InternalUtil.TopCandidates<Long> q = heap;

                            if (q == null) {
                                q = new InternalUtil.TopCandidates<>(n, comparator);
                                heap = q;
                            }

                            while (!closeRequested && !closed) {
                                if (!offerTopByComparator(q, SCAN_CLOSED_CHECK_INTERVAL)) {
                                    break;
                                }
                            }

                            len = closed ? 0 : q.size();
                            final long[] selected = len == 0 ? N.EMPTY_LONG_ARRAY : new long[len];
                            for (int i = 0; i < len; i++) {
                                selected[i] = q.get(i);
                            }
                            aar = selected;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_LONG_ARRAY;
                        len = 0;
                    }

                    to = len;
                    window = null;
                    primitiveHeap = null;
                    primitiveHeapSize = 0;
                    heap = null;
                    initialized = true;

                    if (!closed) {
                        // deep review 2026-11-30 (round 9, B3): this stream has been read completely, so it is
                        // closed now, before the first element is returned, as sorted()/reversed() close it once
                        // they have loaded it and as Stream.top does - not only when the returned stream is closed.
                        // Only after a complete read: after a failed read it stays open, so that a retried traversal
                        // resumes, and the close handlers of the returned stream close it. Each handler still runs
                        // once (they are run-once, and a second close() does nothing). A close handler of this
                        // stream that closes the returned stream empties the buffer through closeResource(), and
                        // every accessor re-checks closed after init().
                        IteratorLongStream.this.close();
                    }
                } finally {
                    initializing = false;
                }
            }

            // The volatile close request is checked between batches.
            private boolean fillWindow(final int maxPulls) {
                LongList w = window;

                for (int k = 0; k < maxPulls; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final long next = elements.nextLong();
                    if (closed) {
                        return false;
                    }

                    if (w == null) {
                        w = new LongList(Math.min(n, 16));
                        window = w;
                    }

                    if (w.size() < n) {
                        w.add(next);
                    } else {
                        w.set(windowCursor, next);

                        if (++windowCursor == n) {
                            windowCursor = 0;
                        }
                    }
                }

                return true; // Only a full batch needs another source probe.
            }

            @Override
            public void closeResource() {
                closed = true;
                final InternalUtil.TopCandidates<Long> candidates = heap;
                if (candidates != null) {
                    candidates.stop();
                    heap = null;
                }
                aar = N.EMPTY_LONG_ARRAY;
                to = 0;
                window = null;
                primitiveHeap = null;
                primitiveHeapSize = 0;
                closeRequested = true;
            }
        };

        return newStream(iter, sortedTail, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    private static void siftUp(final long[] heap, int k, final long key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final long e = heap[parent];

            if (key >= e) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final long[] heap, int k, final int n, final long key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            long c = heap[child];
            final int right = child + 1;

            if (right < n && c > heap[right]) {
                c = heap[child = right];
            }

            if (key <= c) {
                break;
            }

            heap[k] = c;
            k = child;
        }

        heap[k] = key;
    }

    @Override
    public LongStream onEach(final LongConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform(elements) {
            @Override
            long apply(final long value) {
                action.accept(value);
                return value;
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.LongConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedLongIterator mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.nextLong());
                }
            } else if (elements instanceof final CollectionMappedLongIterator grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.nextLong());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.nextLong());
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    protected long[] toArray(final boolean closeStream) throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.toArray();
        } catch (final Throwable e) {
            if (closeStream) {
                closeAfterFailure(e);
            }

            throw e;
        } finally {
            if (closeStream) {
                close();
            }
        }
    }

    @Override
    public LongList toLongList() throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.toList();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public List<Long> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    @Override
    public Set<Long> toSet() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedSet(elements);
        }

        if (isSorted()) {
            try {
                final Set<Long> result = Suppliers.<Long> ofSet().get();

                if (elements.hasNext()) {
                    long prev = elements.nextLong();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final long next = elements.nextLong();

                        if (next != prev) {
                            prev = next;
                            result.add(next);
                        }
                    }
                }

                return result;
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            } finally {
                close();
            }
        }

        return toCollection(Suppliers.ofSet());
    }

    @Override
    public <C extends Collection<Long>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (elements.hasNext()) {
                preparePrimitiveCollection(result, elements);
                do {
                    result.add(elements.nextLong());
                } while (elements.hasNext());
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
    public Multiset<Long> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedMultiset(elements);
        }

        return toMultiset(Suppliers.ofMultiset());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.LongFunction<? extends K, E> keyMapper,
            final Throwables.LongFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();
                Collectors.merge(result, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.LongFunction<? extends K, E> keyMapper,
            final Collector<? super Long, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Long> downstreamAccumulator = (BiConsumer<Object, ? super Long>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();
                // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                key = keyMapper.apply(next);

                if ((v = intermediate.get(key)) == null) {
                    v = downstreamSupplier.get();
                    intermediate.put(key, v);
                }

                downstreamAccumulator.accept(v, next);
            }

            // A non-identity collector whose finisher() returned null must fail when applied (NPE), not silently
            // return the raw containers: test the characteristic, not the finisher reference.
            if (!identityFinish) {
                final BiFunction<? super K, Object, Object> function = (k, v1) -> downstreamFinisher.apply(v1);

                Collectors.replaceAll(intermediate, function);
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
    public long reduce(final long identity, final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            long result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsLong(result, elements.nextLong());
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
    public OptionalLong reduce(final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalLong.empty();
            }

            long result = elements.nextLong();

            while (elements.hasNext()) {
                result = accumulator.applyAsLong(result, elements.nextLong());
            }

            return OptionalLong.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjLongConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextLong());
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
    public OptionalLong min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                return OptionalLong.of(elements.nextLong());
            } else if (elements instanceof RankSelection source) {
                source.retainMinimum();
            }

            long candidate = elements.nextLong();
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalLong.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong max() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return last();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(1);
            }

            if (!elements.hasNext()) {
                return OptionalLong.empty();
            }

            long candidate = elements.nextLong();
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalLong.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(k);
                return elements.hasNext() ? OptionalLong.of(elements.nextLong()) : OptionalLong.empty();
            }

            if (isSorted()) {
                final long retained = skipToTail(elements, k);
                if (retained >= 0) {
                    if (retained < k) {
                        elements.advance(retained);
                        return OptionalLong.empty();
                    }

                    final long selected = elements.nextLong();
                    elements.advance(k - 1L);
                    return OptionalLong.of(selected);
                }

                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                long[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final long v = elements.nextLong();
                    if (window == null) {
                        window = new long[Math.min(k, 16)];
                    }
                    if (size < k) {
                        if (size == window.length) {
                            window = Arrays.copyOf(window, nextSelectionCapacity(window.length, k));
                        }

                        window[size++] = v;
                    } else {
                        window[idx] = v;
                        // Wrap with a compare instead of a per-element integer division ('%' by a non-constant k).
                        if (++idx == k) {
                            idx = 0;
                        }
                    }
                }
                if (size < k) {
                    return OptionalLong.empty();
                }
                return OptionalLong.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalLong.empty();
            }

            // Primitive min-heap of the k largest values seen so far; avoids boxed Stream<Long> + PriorityQueue<Long>.
            long[] heap = new long[Math.min(k, 16)];
            int size = 0;
            final int half = k >>> 1;

            do {
                final long v = elements.nextLong();
                if (size < k) {
                    if (size == heap.length) {
                        heap = Arrays.copyOf(heap, nextSelectionCapacity(heap.length, k));
                    }
                    int i = size++;
                    while (i > 0) {
                        final int parent = (i - 1) >>> 1;
                        final long pVal = heap[parent];
                        if (v >= pVal) {
                            break;
                        }
                        heap[i] = pVal;
                        i = parent;
                    }
                    heap[i] = v;
                } else if (v > heap[0]) {
                    int i = 0;
                    while (i < half) {
                        int child = (i << 1) + 1;
                        long cVal = heap[child];
                        final int right = child + 1;
                        if (right < k && heap[right] < cVal) {
                            child = right;
                            cVal = heap[right];
                        }
                        if (v <= cVal) {
                            break;
                        }
                        heap[i] = cVal;
                        i = child;
                    }
                    heap[i] = v;
                }
            } while (elements.hasNext());

            return size < k ? OptionalLong.empty() : OptionalLong.of(heap[0]);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long sum() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RepeatedIntegral repeated) {
                return repeated.repeatedValue() * repeated.count();
            }

            if (elements instanceof RangeIterator range) {
                return range.drainSum();
            }
            if (elements instanceof PrimitiveOrder ordered && elements.hasNext()) {
                return new OrderedIntegral(ordered).drainSum();
            }

            long result = 0;

            while (elements.hasNext()) {
                result += elements.nextLong();
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the arithmetic mean of the elements of this stream.
     *
     * <p>As in {@link N#average(long[], int, int)}, the exact sum is divided by the
     * count and the result rounded once, even if a partial sum overflows.</p>
     *
     * @return an {@code OptionalDouble} containing the arithmetic mean, or an empty optional if this stream is empty
     * @throws IllegalStateException if this stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            if (elements instanceof RepeatedIntegral repeated) {
                return OptionalDouble.of(repeated.mean(true));
            }

            if (elements instanceof RangeIterator range) {
                return OptionalDouble.of(range.drainMean());
            }
            if (elements instanceof PrimitiveOrder ordered) {
                return OptionalDouble.of(OrderedIntegral.drainMean(ordered, true));
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed): the exact total is carry * 2^64 + sum
            long count = 0;

            do {
                final long value = elements.nextLong();
                final long r = sum + value;

                // Math.addExact's overflow test, inlined so that the wrap is counted instead of switching to a BigInteger
                // accumulator (which allocated two BigIntegers per element once a partial sum had left the long range).
                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            return OptionalDouble.of(exactMean(carry, sum, count));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long count() throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.countForTerminal();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public LongSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RepeatedIntegral repeated) {
                final long size = repeated.count();
                if (size == 0) {
                    return new LongSummaryStatistics();
                }

                final long value = repeated.repeatedValue();
                // Match the JDK statistics accumulator, whose sum wraps on overflow.
                return new LongSummaryStatistics(size, value, value, value * size);
            }
            if (elements instanceof LongStream.RangeIterator range) {
                return range.drainStatistics();
            }
            if (elements instanceof PrimitiveOrder ordered && elements.hasNext()) {
                final OrderedIntegral range = new OrderedIntegral(ordered);
                return new LongSummaryStatistics(range.size, range.min, range.max, range.drainStatisticsSum(false));
            }

            final LongSummaryStatistics result = new LongSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextLong());
                if (result.getCount() < 0) {
                    throw new ArithmeticException("The number of elements exceeds Long.MAX_VALUE");
                }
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
    public <E extends Exception> boolean anyMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextLong())) {
                    return true;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return false;
    }

    @Override
    public <E extends Exception> boolean allMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextLong())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextLong())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    @Override
    public <E extends Exception> OptionalLong findFirst(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final long e = elements.nextLong();

                if (predicate.test(e)) {
                    return OptionalLong.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalLong.empty();
    }

    @Override
    public <E extends Exception> OptionalLong findLast(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            long e = 0;
            long result = 0;

            while (elements.hasNext()) {
                e = elements.nextLong();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalLong.of(result) : OptionalLong.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public FloatStream asFloatStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new FloatIteratorEx.Widened<>(elements) {
            @Override
            public float nextFloat() throws NoSuchElementException {
                return source.nextLong();
            }

            // deep review 2026-11-30 G27 (hint S15): no bulk toArray()/toList() here, unlike asDoubleStream() below. Converting
            // the source's long[] costs 8 bytes per element of transient memory against the 4 of the float buffer, so for a
            // source without an exact bulk toList() (filter, map, a plain iterator) it measured +75% allocation.
        }, isSorted());
    }

    @Override
    public DoubleStream asDoubleStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new DoubleIteratorEx.Widened<>(elements) {
            @Override
            public double nextDouble() throws NoSuchElementException {
                return source.nextLong();
            }

            // deep review 2026-11-30 G27 (hint S15): convert the source's own bulk toList() into one exactly sized double[]
            // instead of growing a DoubleList element by element and trimming it: half the allocation and about twice as
            // fast when the source has an exact bulk toList() (array-backed, sorted, reversed, top ...), and no more
            // allocation than before when it has not (toList() rather than toArray(), which would add a trimming copy).
            // This stage runs no callback, so the order of upstream side effects is unchanged.
            // No toList() override: built on toArray() it would allocate the result array on top of the source list,
            // 32-37% more than the inherited toList() for a source without an exact bulk toList() (filter, a plain iterator).
            @SuppressWarnings("deprecation")
            @Override
            public double[] toArray() {
                final LongList list = source.toList();
                final int len = list.size();

                if (len == 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final long[] a = list.internalArray();
                final double[] ret = new double[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }
        }, isSorted());
    }

    @Override
    public java.util.stream.LongStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final PrimitiveIterator.OfLong spliterator = new PrimitiveIterator.OfLong() {
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return elements.nextLong();
            }
        };

        //noinspection MagicConstant
        return StreamSupport.longStream(Spliterators.spliteratorUnknownSize(spliterator, DEFAULT_CHARACTERISTICS_PRIMITIVE_JDK_STREAM), isParallel())
                .onClose(this::close);
    }

    /**
     * Returns the backing {@link LongIteratorEx} for internal stream pipeline operations.
     *
     * @return the underlying {@link LongIteratorEx}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    LongIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return shareIterator(elements);
    }

    @Override
    public LongStream appendIfEmpty(final Supplier<? extends LongStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    @Override
    public LongStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    @Override
    protected LongStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorLongStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
