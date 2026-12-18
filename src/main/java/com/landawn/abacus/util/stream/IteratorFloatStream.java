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
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatToDoubleFunction;
import com.landawn.abacus.util.function.FloatToIntFunction;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.function.ObjFloatConsumer;

/**
 * An iterator-based implementation of FloatStream that processes float elements sequentially.
 * This class serves as the default sequential stream implementation for float values,
 * wrapping a FloatIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public FloatStream factory methods rather than instantiating this class directly.
 *
 * @see FloatStream
 * @see FloatIteratorEx
 */
class IteratorFloatStream extends AbstractFloatStream {

    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final FloatIteratorEx elements;

    /**
     * Constructs an IteratorFloatStream from a FloatIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iterator = FloatIterator.of(1.0f, 2.5f, 3.7f, 4.2f, 5.9f);
     * IteratorFloatStream stream = new IteratorFloatStream(iterator);
     * stream.forEach(System.out::println);   // prints 1.0, 2.5, 3.7, 4.2, 5.9
     * }</pre>
     *
     * @param values the float iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorFloatStream(final FloatIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorFloatStream from a FloatIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iterator = FloatIterator.of(1.0f, 2.5f, 3.7f, 4.2f, 5.9f);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorFloatStream stream = new IteratorFloatStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the float iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorFloatStream(final FloatIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorFloatStream from a FloatIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like max(), kthLargest(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * FloatIterator sortedIterator = FloatIterator.of(1.0f, 2.5f, 3.7f, 4.2f, 5.9f);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorFloatStream stream = new IteratorFloatStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalFloat max = stream.max();         // returns the last element (optimized for sorted input)
     *     System.out.println("Max: " + max.get());  // prints Max: 5.9
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the float iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorFloatStream(final FloatIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = FloatIteratorEx.of(values);
    }

    @Override
    public FloatStream filter(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    @Override
    public FloatStream takeWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private FloatStream filterByPredicate(final FloatPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends FloatIteratorEx {
            private FloatPredicate predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private float next;

            Selection(final FloatPredicate test, final boolean stop) {
                predicate = test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorFloatStream owner() {
                return IteratorFloatStream.this;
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
                        final float candidate = elements.nextFloat();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorFloatStream.this.isClosed())) {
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
            public float nextFloat() throws NoSuchElementException {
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
                        while (elements.hasNext() && predicate.test(elements.nextFloat())) {
                            result++;
                        }
                    } else {
                        // Keep count cancellable during an endless sequence of rejected values.
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.nextFloat())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorFloatStream.this.isClosed()) {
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
            public FloatList toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final FloatList result = new FloatList();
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
                        final float candidate = elements.nextFloat();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorFloatStream.this.isClosed())) {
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
            final class Group extends PredicateBlock<Selection> implements FloatPredicate {
                private final FloatPredicate last = predicate;

                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final float candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final FloatIteratorEx input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final float candidate = input.nextFloat();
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
    public FloatStream dropWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends FloatIteratorEx {
            private boolean hasNext = false;
            private float next = 0;
            private FloatPredicate prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final FloatPredicate prefix) {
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
                            next = elements.nextFloat();

                            if (!prefix.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                            // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                            // stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorFloatStream.this.isClosed()) {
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
            public float nextFloat() throws NoSuchElementException {
                if (exhausted || (prefix != null && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextFloat();
            }

        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform extends FloatIteratorEx implements MappingCursor {
        private final FloatIteratorEx previous;
        private final FloatIteratorEx prefix;

        Transform(final FloatIteratorEx previous) {
            this.previous = previous;

            if (previous instanceof Transform right && right.prefix instanceof Transform left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final FloatIteratorEx selectedInput() {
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
            FloatIteratorEx input = prefix;
            while (input instanceof Transform earlier) {
                input = earlier.prefix;
            }

            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final float nextFloat() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.nextFloat());
        }

        private static float readSelected(final FloatIteratorEx prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform) || !MappingCursor.hasLazyInput(input)) {
                return ((FloatIteratorEx) input).nextFloat();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            float value = ((FloatIteratorEx) MappingCursor.through(input, Transform.class, pending)).nextFloat();
            while (!pending.isEmpty()) {
                value = ((Transform) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private float applyBlock(final float value) {
            if (previous != prefix) {
                final Transform right = (Transform) previous;
                final Transform left = (Transform) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }

            return apply(value);
        }

        abstract float apply(float value);
    }

    @Override
    public FloatStream map(final FloatUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform(elements) {
            @Override
            float apply(final float value) {
                return mapper.applyAsFloat(value);
            }
        }, false);
    }

    @Override
    public IntStream mapToInt(final FloatToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextFloat());
            }

        }, false);
    }

    @Override
    public LongStream mapToLong(final FloatToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.nextFloat());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final FloatToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.nextFloat());
            }

        }, false);
    }

    @Override
    public <T> Stream<T> mapToObj(final FloatFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextFloat());
            }

        }, false, null);
    }

    @Override
    public FloatStream flatMap(final FloatFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FlatMappedFloatIterator() {
            @Override
            FloatStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final float element = elements.nextFloat();
                    if (closed) {
                        return null;
                    }

                    final FloatStream s = mapper.apply(element);
                    if (s instanceof final IteratorFloatStream mapped && (mapped.elements == elements || mapped.elements == this)) {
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
    public FloatStream flatmap(final FloatFunction<? extends Collection<Float>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new CollectionMappedFloatIterator() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final float value = elements.nextFloat();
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
    public FloatStream flatMapArray(final FloatFunction<float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends FloatIteratorEx {
            private MappedArrayCursor<FloatIteratorEx, FloatFunction<float[]>, float[]> active;

            ArrayIterator(final FloatIteratorEx source, final FloatFunction<float[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<FloatIteratorEx, FloatFunction<float[]>, float[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final float value = cursor.input.nextFloat();
                        if (active == null) {
                            return false;
                        }

                        final float[] mapped = cursor.mapper.apply(value);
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
            public float nextFloat() throws NoSuchElementException {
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

        final FloatIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapToInt(final FloatFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final float element = elements.nextFloat();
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
    public LongStream flatMapToLong(final FloatFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new FlatMappedLongIterator() {
            @Override
            LongStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final float element = elements.nextFloat();
                    if (closed) {
                        return null;
                    }

                    final LongStream s = mapper.apply(element);
                    if (s instanceof final IteratorLongStream mapped && mapped.elements == this) {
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
    public DoubleStream flatMapToDouble(final FloatFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new FlatMappedDoubleIterator() {
            @Override
            DoubleStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final float element = elements.nextFloat();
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
    public <T> Stream<T> flatMapToObj(final FloatFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final float element = elements.nextFloat();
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
    public <T> Stream<T> flatmapToObj(final FloatFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final float value = elements.nextFloat();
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
    public FloatStream distinct() throws IllegalStateException {
        assertNotClosed();

        // A NaN repetition is not flagged as sorted.
        if (isSorted() || elements instanceof PrimitiveSeries<?> || elements instanceof PrimitiveOrder) {
            final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
                private boolean closed = false;
                // deep review 2026-11-30 G35: volatile copy of closed for the scan loop of hasNext() only (a long run of
                // equal elements is skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private float prev = 0;
                private float next = 0;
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

                            next = elements.nextFloat();

                            if (closed) {
                                return false;
                            }

                            if (isFirst) {
                                isFirst = false;
                                hasNext = true;
                                break;
                            } else if (!N.equals(next, prev)) {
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
                public float nextFloat() throws NoSuchElementException {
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
            final FloatIteratorEx iter = new FloatIteratorEx() {
                private IntDistinctSet seen;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G35: volatile copy of closed for the scan loop of hasNext() only (duplicates are
                // skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                private float next = 0;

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
                        IntDistinctSet s = seen;

                        // The volatile flag is read between batches of pulls only, outside the inner loop (see SCAN_CLOSED_CHECK_MASK).
                        for (;;) {
                            int budget = SCAN_CLOSED_CHECK_MASK + 1;

                            while (budget > 0 && elements.hasNext()) {
                                budget--;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                final float candidate = elements.nextFloat();

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (s == null) {
                                    s = new IntDistinctSet(16);
                                    seen = s;
                                }

                                // floatToIntBits matches Float.equals: distinguishes -0.0f/+0.0f and canonicalizes all NaNs.
                                if (s.add(Float.floatToIntBits(candidate))) {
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
                public float nextFloat() throws NoSuchElementException {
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
    public FloatStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(FloatIteratorEx.empty(), isSorted());
        }

        final class LimitIterator extends FloatIteratorEx implements LimitCursor {
            private final IteratorFloatStream owner;
            private final FloatIteratorEx elements;
            private long remaining;

            LimitIterator(final IteratorFloatStream owner, final long requested) {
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
            public IteratorFloatStream parent() {
                return owner;
            }

            @Override
            public FloatIteratorEx input() {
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
            public float nextFloat() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.nextFloat();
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

                        nextFloat();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextFloat() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of FloatIteratorEx.advanceResumably's.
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
                            nextFloat();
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

                        nextFloat();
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
    public FloatStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends FloatIteratorEx implements SkipCursor {
            private FloatIteratorEx elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorFloatStream owner = IteratorFloatStream.this;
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
            public IteratorFloatStream parent() {
                return IteratorFloatStream.this;
            }

            @Override
            public FloatIteratorEx input() {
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
                        elements.nextFloat();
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
            public float nextFloat() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextFloat();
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
            public float[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_FLOAT_ARRAY : elements.toArray();
            }

            @Override
            public FloatList toList() {
                skipElements();

                return remainingToSkip < 0 ? new FloatList() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted());
    }

    @Override
    public FloatStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, FLOAT_COMPARATOR);
    }

    @Override
    public FloatStream top(final int n, final Comparator<? super Float> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(FloatIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 (coordinator, as G14-3/G33-2): the sorted-tail path emits the n largest in this stream's
        // (ascending) order, so its result is marked sorted, as ArrayFloatStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            private volatile boolean closeRequested;
            private boolean initialized = false;
            private boolean initializing;
            private float[] aar = N.EMPTY_FLOAT_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private FloatList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private float[] primitiveHeap;
            private int primitiveHeapSize;
            private InternalUtil.TopCandidates<Float> heap;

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
            public float nextFloat() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final float[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;
                final float ret = a[c];

                if (c + 1 >= to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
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
                aar = N.EMPTY_FLOAT_ARRAY;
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
                    aar = N.EMPTY_FLOAT_ARRAY;
                }
            }

            @Override
            public float[] toArray() {
                if (closed) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final float[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final float[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_FLOAT_ARRAY;
                return res;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            // The source and comparator can both close this view. Keep the input read separate from
            // the heap update so neither a failed read nor a failed comparison changes earlier candidates.
            private boolean offerTopByComparator(final InternalUtil.TopCandidates<Float> candidates, final int maxPulls) {
                for (int k = 0; k < maxPulls && !closed; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final Float value = elements.nextFloat();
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
                    final boolean natural = isSameComparator(comparator, FLOAT_COMPARATOR);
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

                        final FloatList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_FLOAT_ARRAY;
                        } else {
                            final int size = w.size();
                            final float[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final float[] res = new float[size];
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
                            // Boxing-free primitive min-heap using Float.compare (matching FLOAT_COMPARATOR total order incl. NaN
                            // and -0.0f) and the exact PriorityQueue siftUp / poll+offer transitions.
                            float[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            final int last = n - 1;
                            int pulled = 0;

                            while (!closed && elements.hasNext()) {
                                if (closed) {
                                    break;
                                }
                                final float value = elements.nextFloat();

                                if (closed || ((++pulled & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new float[Math.min(n, 16)];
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
                                } else if (Float.compare(value, h[0]) > 0) {
                                    if (last > 0) {
                                        siftDown(h, 0, last, h[last]);
                                    }

                                    siftUp(h, last, value);
                                }
                            }

                            if (closed || size == 0) {
                                aar = N.EMPTY_FLOAT_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            InternalUtil.TopCandidates<Float> q = heap;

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
                            final float[] selected = len == 0 ? N.EMPTY_FLOAT_ARRAY : new float[len];
                            for (int i = 0; i < len; i++) {
                                selected[i] = q.get(i);
                            }
                            aar = selected;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_FLOAT_ARRAY;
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
                        IteratorFloatStream.this.close();
                    }
                } finally {
                    initializing = false;
                }
            }

            // The volatile close request is checked between batches.
            private boolean fillWindow(final int maxPulls) {
                FloatList w = window;

                for (int k = 0; k < maxPulls; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final float next = elements.nextFloat();
                    if (closed) {
                        return false;
                    }

                    if (w == null) {
                        w = new FloatList(Math.min(n, 16));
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
                final InternalUtil.TopCandidates<Float> candidates = heap;
                if (candidates != null) {
                    candidates.stop();
                    heap = null;
                }
                aar = N.EMPTY_FLOAT_ARRAY;
                to = 0;
                window = null;
                primitiveHeap = null;
                primitiveHeapSize = 0;
                closeRequested = true;
            }
        };

        return newStream(iter, sortedTail, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    private static void siftUp(final float[] heap, int k, final float key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final float e = heap[parent];

            if (Float.compare(key, e) >= 0) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final float[] heap, int k, final int n, final float key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            float c = heap[child];
            final int right = child + 1;

            if (right < n && Float.compare(c, heap[right]) > 0) {
                c = heap[child = right];
            }

            if (Float.compare(key, c) <= 0) {
                break;
            }

            heap[k] = c;
            k = child;
        }

        heap[k] = key;
    }

    @Override
    public FloatStream onEach(final FloatConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform(elements) {
            @Override
            float apply(final float value) {
                action.accept(value);
                return value;
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.FloatConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedFloatIterator mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.nextFloat());
                }
            } else if (elements instanceof final CollectionMappedFloatIterator grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.nextFloat());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.nextFloat());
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
    protected float[] toArray(final boolean closeStream) throws IllegalStateException {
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
    public FloatList toFloatList() throws IllegalStateException {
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
    public List<Float> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    @Override
    public Set<Float> toSet() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedSet(elements);
        }

        if (isSorted()) {
            try {
                final Set<Float> result = Suppliers.<Float> ofSet().get();

                if (elements.hasNext()) {
                    float prev = elements.nextFloat();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final float next = elements.nextFloat();

                        if (Float.compare(next, prev) != 0) {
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
    public <C extends Collection<Float>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (elements.hasNext()) {
                preparePrimitiveCollection(result, elements);
                do {
                    result.add(elements.nextFloat());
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
    public Multiset<Float> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedMultiset(elements);
        }

        return toMultiset(Suppliers.ofMultiset());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            float next = 0;

            while (elements.hasNext()) {
                next = elements.nextFloat();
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Float> downstreamAccumulator = (BiConsumer<Object, ? super Float>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            float next = 0;

            while (elements.hasNext()) {
                next = elements.nextFloat();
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
    public float reduce(final float identity, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            float result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsFloat(result, elements.nextFloat());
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
    public OptionalFloat reduce(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalFloat.empty();
            }

            float result = elements.nextFloat();

            while (elements.hasNext()) {
                result = accumulator.applyAsFloat(result, elements.nextFloat());
            }

            return OptionalFloat.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjFloatConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextFloat());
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
    public OptionalFloat min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RankSelection source) {
                source.retainMinimum();
            }

            if (!elements.hasNext()) {
                return OptionalFloat.empty();
            }

            // No sorted-first-element shortcut for floats: NaN sorts LAST, so the first element of
            // a sorted stream silently dropped the NaN that min() must propagate. The Math.min scan
            // below (NaN-propagating, consistent with java.util.stream.DoubleStream.min semantics)
            // is correct for sorted input too.
            float candidate = elements.nextFloat();

            while (elements.hasNext()) {
                candidate = Math.min(candidate, elements.nextFloat());
            }

            return OptionalFloat.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalFloat max() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return last();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(1);
            }

            if (!elements.hasNext()) {
                return OptionalFloat.empty();
            }

            // Use Math.max so NaN propagates, consistent with ArrayFloatStream.max and
            // FloatSummaryStatistics / java.util.stream.DoubleStream.max semantics.
            float candidate = elements.nextFloat();

            while (elements.hasNext()) {
                candidate = Math.max(candidate, elements.nextFloat());
            }

            return OptionalFloat.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalFloat kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(k);
                return elements.hasNext() ? OptionalFloat.of(elements.nextFloat()) : OptionalFloat.empty();
            }

            if (isSorted()) {
                final long retained = skipToTail(elements, k);
                if (retained >= 0) {
                    if (retained < k) {
                        elements.advance(retained);
                        return OptionalFloat.empty();
                    }

                    final float selected = elements.nextFloat();
                    elements.advance(k - 1L);
                    return OptionalFloat.of(selected);
                }

                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                float[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final float v = elements.nextFloat();
                    if (window == null) {
                        window = new float[Math.min(k, 16)];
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
                    return OptionalFloat.empty();
                }
                return OptionalFloat.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalFloat.empty();
            }

            // Primitive min-heap ordered by Float.compare (matching FLOAT_COMPARATOR for -0.0f and NaN) without boxing.
            float[] heap = new float[Math.min(k, 16)];
            int size = 0;
            final int half = k >>> 1;

            do {
                final float v = elements.nextFloat();
                if (size < k) {
                    if (size == heap.length) {
                        heap = Arrays.copyOf(heap, nextSelectionCapacity(heap.length, k));
                    }
                    int i = size++;
                    while (i > 0) {
                        final int parent = (i - 1) >>> 1;
                        final float pVal = heap[parent];
                        if (Float.compare(v, pVal) >= 0) {
                            break;
                        }
                        heap[i] = pVal;
                        i = parent;
                    }
                    heap[i] = v;
                } else if (Float.compare(v, heap[0]) > 0) {
                    int i = 0;
                    while (i < half) {
                        int child = (i << 1) + 1;
                        float cVal = heap[child];
                        final int right = child + 1;
                        if (right < k && Float.compare(heap[right], cVal) < 0) {
                            child = right;
                            cVal = heap[right];
                        }
                        if (Float.compare(v, cVal) <= 0) {
                            break;
                        }
                        heap[i] = cVal;
                        i = child;
                    }
                    heap[i] = v;
                }
            } while (elements.hasNext());

            return size < k ? OptionalFloat.empty() : OptionalFloat.of(heap[0]);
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
    public FloatSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final FloatSummaryStatistics result = new FloatSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextFloat());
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
    public <E extends Exception> boolean anyMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextFloat())) {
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
    public <E extends Exception> boolean allMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextFloat())) {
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
    public <E extends Exception> boolean noneMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextFloat())) {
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
    public <E extends Exception> OptionalFloat findFirst(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final float e = elements.nextFloat();

                if (predicate.test(e)) {
                    return OptionalFloat.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalFloat.empty();
    }

    @Override
    public <E extends Exception> OptionalFloat findLast(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            float e = 0;
            float result = 0;

            while (elements.hasNext()) {
                e = elements.nextFloat();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalFloat.of(result) : OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public DoubleStream asDoubleStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new DoubleIteratorEx.Widened<>(elements) {
            @Override
            public double nextDouble() throws NoSuchElementException {
                return source.nextFloat();
            }

            // deep review 2026-11-30 G35 (S15): widen the source's own bulk toArray() into one exactly sized double[] instead
            // of growing a DoubleList element by element and trimming it. The stage runs no callback, so the upstream
            // calls are the same; (double) f is the conversion nextDouble() applies.
            @Override
            public double[] toArray() {
                final float[] a = source.toArray();
                final int len = a.length;

                if (len == 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] ret = new double[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns the backing {@link FloatIteratorEx} for internal stream pipeline operations.
     *
     * @return the underlying {@link FloatIteratorEx}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    FloatIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return shareIterator(elements);
    }

    @Override
    public FloatStream appendIfEmpty(final Supplier<? extends FloatStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    @Override
    public FloatStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    @Override
    protected FloatStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorFloatStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
