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
import java.util.DoubleSummaryStatistics;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.Set;
import java.util.Spliterators;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoublePredicate;
import java.util.function.DoubleToIntFunction;
import java.util.function.DoubleToLongFunction;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.StreamSupport;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.DoubleToFloatFunction;

/**
 * An iterator-based implementation of DoubleStream that processes double elements sequentially.
 * This class serves as the default sequential stream implementation for double values,
 * wrapping a DoubleIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public DoubleStream factory methods rather than instantiating this class directly.
 *
 * @see DoubleStream
 * @see DoubleIteratorEx
 */
class IteratorDoubleStream extends AbstractDoubleStream {

    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final DoubleIteratorEx elements;

    /**
     * Constructs an IteratorDoubleStream from a DoubleIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iterator = DoubleIterator.of(1.0, 2.5, 3.7, 4.2, 5.9);
     * IteratorDoubleStream stream = new IteratorDoubleStream(iterator);
     * stream.forEach(System.out::println);   // prints 1.0, 2.5, 3.7, 4.2, 5.9
     * }</pre>
     *
     * @param values the double iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorDoubleStream(final DoubleIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorDoubleStream from a DoubleIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iterator = DoubleIterator.of(1.0, 2.5, 3.7, 4.2, 5.9);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorDoubleStream stream = new IteratorDoubleStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the double iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorDoubleStream(final DoubleIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorDoubleStream from a DoubleIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like max(), kthLargest(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * DoubleIterator sortedIterator = DoubleIterator.of(1.0, 2.5, 3.7, 4.2, 5.9);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorDoubleStream stream = new IteratorDoubleStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalDouble max = stream.max();                // returns the last element (optimized for sorted input)
     *     System.out.println("Max: " + max.getAsDouble());  // prints Max: 5.9
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the double iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorDoubleStream(final DoubleIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = DoubleIteratorEx.of(values);
    }

    /**
     * Returns a stream consisting of elements of this stream that match the given predicate.
     * Lazily iterates the underlying iterator, advancing it only as the returned stream is consumed.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code DoubleStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public DoubleStream filter(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    /**
     * Returns a stream consisting of elements from this stream while the given predicate holds.
     * Once an element fails the predicate, no further elements are included.
     * Lazily iterates the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code DoubleStream} of elements from the start while {@code predicate} is satisfied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public DoubleStream takeWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private DoubleStream filterByPredicate(final DoublePredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends DoubleIteratorEx {
            private DoublePredicate predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private double next;

            Selection(final DoublePredicate test, final boolean stop) {
                predicate = test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorDoubleStream owner() {
                return IteratorDoubleStream.this;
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
                        final double candidate = elements.nextDouble();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorDoubleStream.this.isClosed())) {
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
            public double nextDouble() throws NoSuchElementException {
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
                        while (elements.hasNext() && predicate.test(elements.nextDouble())) {
                            result++;
                        }
                    } else {
                        // Keep count cancellable during an endless sequence of rejected values.
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.nextDouble())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorDoubleStream.this.isClosed()) {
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
            public DoubleList toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final DoubleList result = new DoubleList();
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
                        final double candidate = elements.nextDouble();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorDoubleStream.this.isClosed())) {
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
            final class Group extends PredicateBlock<Selection> implements DoublePredicate {
                private final DoublePredicate last = predicate;

                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final double candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final DoubleIteratorEx input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final double candidate = input.nextDouble();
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

    /**
     * Returns a stream that skips elements from the start of this stream while the given predicate holds,
     * then includes all remaining elements. Lazily iterates the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code DoubleStream} with leading elements dropped while {@code predicate} holds
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public DoubleStream dropWhile(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends DoubleIteratorEx {
            private boolean hasNext = false;
            private double next = 0;
            private DoublePredicate prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final DoublePredicate prefix) {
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
                            next = elements.nextDouble();

                            if (!prefix.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                            // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                            // stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorDoubleStream.this.isClosed()) {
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
            public double nextDouble() throws NoSuchElementException {
                if (exhausted || (prefix != null && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextDouble();
            }

        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform extends DoubleIteratorEx implements MappingCursor {
        private final DoubleIteratorEx previous;
        private final DoubleIteratorEx prefix;

        Transform(final DoubleIteratorEx previous) {
            this.previous = previous;

            if (previous instanceof Transform right && right.prefix instanceof Transform left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final DoubleIteratorEx selectedInput() {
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
            DoubleIteratorEx input = prefix;
            while (input instanceof Transform earlier) {
                input = earlier.prefix;
            }

            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final double nextDouble() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.nextDouble());
        }

        private static double readSelected(final DoubleIteratorEx prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform) || !MappingCursor.hasLazyInput(input)) {
                return ((DoubleIteratorEx) input).nextDouble();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            double value = ((DoubleIteratorEx) MappingCursor.through(input, Transform.class, pending)).nextDouble();
            while (!pending.isEmpty()) {
                value = ((Transform) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private double applyBlock(final double value) {
            if (previous != prefix) {
                final Transform right = (Transform) previous;
                final Transform left = (Transform) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }

            return apply(value);
        }

        abstract double apply(double value);
    }

    /**
     * Returns a stream consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code DoubleStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream map(final DoubleUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform(elements) {
            @Override
            double apply(final double value) {
                return mapper.applyAsDouble(value);
            }
        }, false);
    }

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} of mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final DoubleToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextDouble());
            }

        }, false);
    }

    /**
     * Returns a {@code LongStream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code LongStream} of mapped long values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final DoubleToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.nextDouble());
            }

        }, false);
    }

    /**
     * Returns a {@code FloatStream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code FloatStream} of mapped float values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream mapToFloat(final DoubleToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.nextDouble());
            }

        }, false);
    }

    /**
     * Returns a {@code Stream} consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param <T> the type of elements of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} of mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final DoubleFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextDouble());
            }

        }, false, null);
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code DoubleStream}.
     * Lazily iterates the underlying iterator; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code DoubleStream}
     * @return a new {@code DoubleStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMap(final DoubleFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new FlatMappedDoubleIterator() {
            @Override
            DoubleStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final double element = elements.nextDouble();
                    if (closed) {
                        return null;
                    }

                    final DoubleStream s = mapper.apply(element);
                    if (s instanceof final IteratorDoubleStream mapped && (mapped.elements == elements || mapped.elements == this)) {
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

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code Collection<Double>}.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a collection of doubles
     * @return a new {@code DoubleStream} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatmap(final DoubleFunction<? extends Collection<Double>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new CollectionMappedDoubleIterator() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final double value = elements.nextDouble();
                    if (!closed && open(mapper.apply(value))) {
                        return true;
                    }
                }

                return false;
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code double[]} array.
     * Mapped {@code null} or empty arrays contribute no elements. Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code double[]}
     * @return a new {@code DoubleStream} formed by concatenating the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapArray(final DoubleFunction<double[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends DoubleIteratorEx {
            private MappedArrayCursor<DoubleIteratorEx, DoubleFunction<double[]>, double[]> active;

            ArrayIterator(final DoubleIteratorEx source, final DoubleFunction<double[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<DoubleIteratorEx, DoubleFunction<double[]>, double[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final double value = cursor.input.nextDouble();
                        if (active == null) {
                            return false;
                        }

                        final double[] mapped = cursor.mapper.apply(value);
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
            public double nextDouble() throws NoSuchElementException {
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

        final DoubleIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns an {@code IntStream} formed by replacing each element with the contents of a mapped {@code IntStream}.
     * Lazily iterates the underlying iterator; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to an {@code IntStream}
     * @return a new {@code IntStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final DoubleFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final double element = elements.nextDouble();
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

    /**
     * Returns a {@code LongStream} formed by replacing each element with the contents of a mapped {@code LongStream}.
     * Lazily iterates the underlying iterator; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code LongStream}
     * @return a new {@code LongStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final DoubleFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new FlatMappedLongIterator() {
            @Override
            LongStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final double element = elements.nextDouble();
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

    /**
     * Returns a {@code FloatStream} formed by replacing each element with the contents of a mapped {@code FloatStream}.
     * Lazily iterates the underlying iterator; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code FloatStream}
     * @return a new {@code FloatStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapToFloat(final DoubleFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FlatMappedFloatIterator() {
            @Override
            FloatStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final double element = elements.nextDouble();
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

    /**
     * Returns a {@code Stream} formed by replacing each element with the contents of a mapped {@code Stream<T>}.
     * Lazily iterates the underlying iterator; each mapped stream is closed after its contents are consumed.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a {@code Stream<T>}
     * @return a new {@code Stream<T>} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final DoubleFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final double element = elements.nextDouble();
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

    /**
     * Returns a {@code Stream} formed by replacing each element with the contents of a mapped {@code Collection<T>}.
     * Lazily iterates the underlying iterator.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a collection of objects
     * @return a new {@code Stream<T>} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final DoubleFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final double value = elements.nextDouble();
                    if (!closed && open(mapper.apply(value))) {
                        return true;
                    }
                }

                return false;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream consisting of distinct elements of this stream.
     * If the stream is sorted, adjacent-element comparison is used (efficient O(n));
     * otherwise an open-addressing primitive bit-pattern set is used to track seen elements without boxing
     * (falling back to a boxed set only on extreme hash collisions or capacity limits).
     * Lazily iterates the underlying iterator.
     *
     * @return a new {@code DoubleStream} containing only distinct elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public DoubleStream distinct() throws IllegalStateException {
        assertNotClosed();

        // A NaN repetition is not flagged as sorted.
        if (isSorted() || elements instanceof PrimitiveSeries<?> || elements instanceof PrimitiveOrder) {
            final DoubleIteratorEx iter = new DoubleIteratorEx() { //NOSONAR
                private boolean closed = false;
                private volatile boolean closeRequested;
                private boolean hasNext = false;
                private boolean selecting;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private double prev = 0;
                private double next = 0;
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
                        int budget = SCAN_CLOSED_CHECK_INTERVAL;
                        while (!closed && elements.hasNext()) {
                            if (closed) {
                                return false;
                            }

                            next = elements.nextDouble();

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

                            if (--budget == 0) {
                                if (closeRequested) {
                                    return false;
                                }
                                budget = SCAN_CLOSED_CHECK_INTERVAL;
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
                public double nextDouble() throws NoSuchElementException {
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
            final DoubleIteratorEx iter = new DoubleIteratorEx() {
                private LongDistinctSet seen;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                private boolean closed = false;
                private volatile boolean closeRequested;
                private boolean hasNext = false;
                private boolean selecting;
                private double next = 0;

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
                        int budget = SCAN_CLOSED_CHECK_INTERVAL;
                        LongDistinctSet s = seen;

                        while (elements.hasNext()) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final double candidate = elements.nextDouble();

                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new LongDistinctSet(16);
                                seen = s;
                            }

                            // doubleToLongBits matches Double.equals: distinguishes -0.0/+0.0 and canonicalizes all NaNs.
                            if (s.add(Double.doubleToLongBits(candidate))) {
                                next = candidate;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                hasNext = true;
                                break;
                            }

                            if (--budget == 0) {
                                if (closeRequested) {
                                    seen = null;
                                    return false;
                                }
                                budget = SCAN_CLOSED_CHECK_INTERVAL;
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
                public double nextDouble() throws NoSuchElementException {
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

    /**
     * Returns a stream consisting of at most {@code maxSize} elements from the start of this stream.
     * Lazily iterates the underlying iterator and stops after {@code maxSize} elements are pulled.
     *
     * @param maxSize the maximum number of elements the stream should contain; must be &gt;= 0
     * @return a new {@code DoubleStream} containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public DoubleStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(DoubleIteratorEx.empty(), isSorted());
        }

        final class LimitIterator extends DoubleIteratorEx implements LimitCursor {
            private final IteratorDoubleStream owner;
            private final DoubleIteratorEx elements;
            private long remaining;

            LimitIterator(final IteratorDoubleStream owner, final long requested) {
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
            public IteratorDoubleStream parent() {
                return owner;
            }

            @Override
            public DoubleIteratorEx input() {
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
            public double nextDouble() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.nextDouble();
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

                        nextDouble();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextDouble() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of DoubleIteratorEx.advanceResumably's.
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
                            nextDouble();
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

                        nextDouble();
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

    /**
     * Returns a stream consisting of the remaining elements of this stream after discarding the first {@code n} elements.
     * The underlying iterator is advanced lazily when the returned stream is first consumed.
     *
     * @param n the number of leading elements to skip; must be &gt;= 0
     * @return a {@code DoubleStream} with the first {@code n} elements skipped (this stream if {@code n} is 0)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public DoubleStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends DoubleIteratorEx implements SkipCursor {
            private DoubleIteratorEx elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorDoubleStream owner = IteratorDoubleStream.this;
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
            public IteratorDoubleStream parent() {
                return IteratorDoubleStream.this;
            }

            @Override
            public DoubleIteratorEx input() {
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
                        elements.nextDouble();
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
            public double nextDouble() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextDouble();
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
            public double[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_DOUBLE_ARRAY : elements.toArray();
            }

            @Override
            public DoubleList toList() {
                skipElements();

                return remainingToSkip < 0 ? new DoubleList() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted());
    }

    /**
     * Returns a stream consisting of the top {@code n} elements of this stream
     * according to natural ordering. When {@code n > 0}, traversal of the result first consumes
     * the underlying iterator to determine the top elements.
     *
     * @param n the number of top elements to include; must be &gt;= 0
     * @return a new {@code DoubleStream} containing the top {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public DoubleStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, DOUBLE_COMPARATOR);
    }

    /**
     * Returns a stream consisting of the top {@code n} elements of this stream according to the given comparator.
     * When {@code n > 0}, traversal of the result first consumes the underlying iterator to determine the top elements.
     *
     * @param n the number of top elements to include; must be &gt;= 0
     * @param comparator the comparator used to determine element ordering
     * @return a new {@code DoubleStream} containing the top {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @Override
    public DoubleStream top(final int n, final Comparator<? super Double> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(DoubleIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 (coordinator, as G14-3/G33-2): the sorted-tail path emits the n largest in this stream's
        // (ascending) order, so its result is marked sorted, as ArrayDoubleStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final DoubleIteratorEx iter = new DoubleIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            // deep review 2026-11-30 G31: volatile copy of closed for the pull loops of init() only, read once per
            // SCAN_CLOSED_CHECK_INTERVAL pulls (as in flatmap above): init() reads the whole source without emitting,
            // possibly on another thread than the one that closes.
            private volatile boolean closeRequested = false;
            private boolean initialized = false;
            private boolean initializing;
            private double[] aar = N.EMPTY_DOUBLE_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private DoubleList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private double[] primitiveHeap;
            private int primitiveHeapSize;
            private InternalUtil.TopCandidates<Double> heap;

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
            public double nextDouble() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final double[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;
                final double ret = a[c];

                if (c + 1 >= to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_DOUBLE_ARRAY;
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
                aar = N.EMPTY_DOUBLE_ARRAY;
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
                    aar = N.EMPTY_DOUBLE_ARRAY;
                }
            }

            @Override
            public double[] toArray() {
                if (closed) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final double[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_DOUBLE_ARRAY;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final double[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_DOUBLE_ARRAY;
                return res;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }

            // The source and comparator can both close this view. Keep the input read separate from
            // the heap update so neither a failed read nor a failed comparison changes earlier candidates.
            private boolean offerTopByComparator(final InternalUtil.TopCandidates<Double> candidates, final int maxPulls) {
                for (int k = 0; k < maxPulls && !closed; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final Double value = elements.nextDouble();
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
                    final boolean natural = isSameComparator(comparator, DOUBLE_COMPARATOR);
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

                        final DoubleList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_DOUBLE_ARRAY;
                        } else {
                            final int size = w.size();
                            final double[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final double[] res = new double[size];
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
                            // Boxing-free primitive min-heap using Double.compare (matching DOUBLE_COMPARATOR total order incl. NaN
                            // and -0.0) and the exact PriorityQueue siftUp / poll+offer transitions.
                            double[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            final int last = n - 1;
                            int pulled = 0;

                            while (!closed && elements.hasNext()) {
                                if (closed) {
                                    break;
                                }
                                final double value = elements.nextDouble();

                                if (closed || ((++pulled & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new double[Math.min(n, 16)];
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
                                } else if (Double.compare(value, h[0]) > 0) {
                                    if (last > 0) {
                                        siftDown(h, 0, last, h[last]);
                                    }

                                    siftUp(h, last, value);
                                }
                            }

                            if (closed || size == 0) {
                                aar = N.EMPTY_DOUBLE_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            InternalUtil.TopCandidates<Double> q = heap;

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
                            final double[] selected = len == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[len];
                            for (int i = 0; i < len; i++) {
                                selected[i] = q.get(i);
                            }
                            aar = selected;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_DOUBLE_ARRAY;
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
                        IteratorDoubleStream.this.close();
                    }
                } finally {
                    initializing = false;
                }
            }

            // The volatile close request is checked between batches.
            private boolean fillWindow(final int maxPulls) {
                DoubleList w = window;

                for (int k = 0; k < maxPulls; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final double next = elements.nextDouble();
                    if (closed) {
                        return false;
                    }

                    if (w == null) {
                        w = new DoubleList(Math.min(n, 16));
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
                final InternalUtil.TopCandidates<Double> candidates = heap;
                if (candidates != null) {
                    candidates.stop();
                    heap = null;
                }
                aar = N.EMPTY_DOUBLE_ARRAY;
                to = 0;
                window = null;
                primitiveHeap = null;
                primitiveHeapSize = 0;
                closeRequested = true;
            }
        };

        return newStream(iter, sortedTail, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    private static void siftUp(final double[] heap, int k, final double key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final double e = heap[parent];

            if (Double.compare(key, e) >= 0) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final double[] heap, int k, final int n, final double key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            double c = heap[child];
            final int right = child + 1;

            if (right < n && Double.compare(c, heap[right]) > 0) {
                c = heap[child = right];
            }

            if (Double.compare(key, c) <= 0) {
                break;
            }

            heap[k] = c;
            k = child;
        }

        heap[k] = key;
    }

    /**
     * Returns a stream that performs the given action on each element as it is consumed,
     * primarily for debugging purposes. Lazily iterates the underlying iterator.
     *
     * @param action a non-interfering action to perform on each element as it is pulled
     * @return a new {@code DoubleStream} that applies the action to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public DoubleStream onEach(final DoubleConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform(elements) {
            @Override
            double apply(final double value) {
                action.accept(value);
                return value;
            }
        }, isSorted());
    }

    /**
     * Performs the given action on each element of this stream, in encounter order. Closes the stream.
     *
     * @param <E> the type of exception the action may throw
     * @param action a non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.DoubleConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedDoubleIterator mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.nextDouble());
                }
            } else if (elements instanceof final CollectionMappedDoubleIterator grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.nextDouble());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.nextDouble());
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns all remaining elements of this stream as a {@code double[]}, optionally closing the stream.
     * This is an internal method used by stream infrastructure.
     *
     * @param closeStream if {@code true}, the stream is closed after the array is collected
     * @return a {@code double[]} containing all remaining elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected double[] toArray(final boolean closeStream) throws IllegalStateException {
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

    /**
     * Collects all elements of this stream into a {@code DoubleList} and closes the stream.
     *
     * @return a {@code DoubleList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public DoubleList toDoubleList() throws IllegalStateException {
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

    /**
     * Collects all elements of this stream into a {@code List<Double>} and closes the stream.
     *
     * @return a {@code List<Double>} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Double> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    /**
     * Collects all elements of this stream into a {@code Set<Double>} and closes the stream.
     *
     * @return a {@code Set<Double>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Double> toSet() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedSet(elements);
        }

        if (isSorted()) {
            try {
                final Set<Double> result = Suppliers.<Double> ofSet().get();

                if (elements.hasNext()) {
                    double prev = elements.nextDouble();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final double next = elements.nextDouble();

                        if (Double.compare(next, prev) != 0) {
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

    /**
     * Collects all elements of this stream into a collection created by the given supplier, then closes the stream.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that returns a new, empty collection to populate
     * @return the collection populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed, or if the destination is a plain
     *         {@link java.util.ArrayList} and a direct range or repetition contains more than
     *         {@code Integer.MAX_VALUE - 8} remaining elements
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a non-empty collection
     * @throws NullPointerException if {@code supplier} returns {@code null}
     */
    @Override
    public <C extends Collection<Double>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (elements.hasNext()) {
                preparePrimitiveCollection(result, elements);
                do {
                    result.add(elements.nextDouble());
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

    /**
     * Collects all elements of this stream into a {@code Multiset<Double>} and closes the stream.
     * Elements with equal values will have their counts incremented accordingly.
     *
     * @return a {@code Multiset<Double>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Double> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedMultiset(elements);
        }

        return toMultiset(Suppliers.ofMultiset());
    }

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}, with collision resolution via
     * {@code mergeFunction}. Closes the stream.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param <E2> the exception type that {@code valueMapper} may throw
     * @param keyMapper function to derive the map key from each element
     * @param valueMapper function to derive the map value from each element
     * @param mergeFunction function to resolve collisions between values with the same key
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     * @throws E2 if {@code valueMapper} throws
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Throwables.DoubleFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            double next = 0;

            while (elements.hasNext()) {
                next = elements.nextDouble();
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

    /**
     * Groups elements by {@code keyMapper}, applies a downstream collector to each group, and closes the stream.
     *
     * @param <K> the type of map keys
     * @param <D> the type of downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param keyMapper function to classify each element into a group key; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream collector for aggregating elements within each group
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from group key to downstream collection result
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Collector<? super Double, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Double> downstreamAccumulator = (BiConsumer<Object, ? super Double>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            double next = 0;

            while (elements.hasNext()) {
                next = elements.nextDouble();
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

    /**
     * Performs a reduction on the elements of this stream using the provided identity value
     * and an associative accumulation function, and returns the reduced value.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public double reduce(final double identity, final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            double result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsDouble(result, elements.nextDouble());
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
     * Performs a reduction on the elements of this stream using an associative accumulation function,
     * and returns an {@code OptionalDouble} describing the reduced value, or empty if the stream is empty.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalDouble} containing the result, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalDouble reduce(final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            double result = elements.nextDouble();

            while (elements.hasNext()) {
                result = accumulator.applyAsDouble(result, elements.nextDouble());
            }

            return OptionalDouble.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream using the provided supplier,
     * accumulator, and combiner functions, and returns the resulting container.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * <pre>{@code
     * DoubleList list = DoubleStream.of(1d, 2d, 3d).collect(DoubleList::new, DoubleList::add, DoubleList::addAll);
     * }</pre>
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the container
     * @param combiner a function that combines two partial containers (used in parallel; ignored here)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjDoubleConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextDouble());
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
     * Returns the minimum element of this stream, or an empty {@code OptionalDouble} if the stream is empty.
     * All elements are scanned using {@code Math.min} so that a {@code NaN} element propagates to the
     * result; no sorted-stream shortcut is used because {@code NaN} sorts last. Closes the stream.
     *
     * @return an {@code OptionalDouble} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RankSelection source) {
                source.retainMinimum();
            }

            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            // No sorted-first-element shortcut for doubles: NaN sorts LAST, so the first element of
            // a sorted stream silently dropped the NaN that min() must propagate. The Math.min scan
            // below (NaN-propagating, consistent with java.util.stream.DoubleStream.min) is correct
            // for sorted input too.
            double candidate = elements.nextDouble();

            while (elements.hasNext()) {
                candidate = Math.min(candidate, elements.nextDouble());
            }

            return OptionalDouble.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty {@code OptionalDouble} if the stream is empty.
     * If the stream is sorted, the last element is returned as by {@link #last()};
     * otherwise all elements are scanned. Closes the stream.
     *
     * @return an {@code OptionalDouble} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble max() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return last();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(1);
            }

            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            // Use Math.max so NaN propagates, consistent with ArrayDoubleStream.max and
            // java.util.DoubleSummaryStatistics / java.util.stream.DoubleStream.max.
            double candidate = elements.nextDouble();

            while (elements.hasNext()) {
                candidate = Math.max(candidate, elements.nextDouble());
            }

            return OptionalDouble.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream (1-based), or an empty {@code OptionalDouble}
     * if the stream contains fewer than {@code k} elements.
     * The underlying iterator is fully consumed. Closes the stream.
     *
     * @param k the 1-based rank of the desired largest element (e.g. 1 = largest, 2 = second largest)
     * @return an {@code OptionalDouble} containing the k-th largest element, or empty if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @Override
    public OptionalDouble kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(k);
                return elements.hasNext() ? OptionalDouble.of(elements.nextDouble()) : OptionalDouble.empty();
            }

            if (isSorted()) {
                final long retained = skipToTail(elements, k);
                if (retained >= 0) {
                    if (retained < k) {
                        elements.advance(retained);
                        return OptionalDouble.empty();
                    }

                    final double selected = elements.nextDouble();
                    elements.advance(k - 1L);
                    return OptionalDouble.of(selected);
                }

                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                double[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final double v = elements.nextDouble();
                    if (window == null) {
                        window = new double[Math.min(k, 16)];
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
                    return OptionalDouble.empty();
                }
                return OptionalDouble.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            // Primitive min-heap ordered by Double.compare (matching DOUBLE_COMPARATOR for -0.0d and NaN) without boxing.
            double[] heap = new double[Math.min(k, 16)];
            int size = 0;
            final int half = k >>> 1;

            do {
                final double v = elements.nextDouble();
                if (size < k) {
                    if (size == heap.length) {
                        heap = Arrays.copyOf(heap, nextSelectionCapacity(heap.length, k));
                    }
                    int i = size++;
                    while (i > 0) {
                        final int parent = (i - 1) >>> 1;
                        final double pVal = heap[parent];
                        if (Double.compare(v, pVal) >= 0) {
                            break;
                        }
                        heap[i] = pVal;
                        i = parent;
                    }
                    heap[i] = v;
                } else if (Double.compare(v, heap[0]) > 0) {
                    int i = 0;
                    while (i < half) {
                        int child = (i << 1) + 1;
                        double cVal = heap[child];
                        final int right = child + 1;
                        if (right < k && Double.compare(heap[right], cVal) < 0) {
                            child = right;
                            cVal = heap[right];
                        }
                        if (Double.compare(v, cVal) <= 0) {
                            break;
                        }
                        heap[i] = cVal;
                        i = child;
                    }
                    heap[i] = v;
                }
            } while (elements.hasNext());

            return size < k ? OptionalDouble.empty() : OptionalDouble.of(heap[0]);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the number of elements in this stream.
     * The underlying iterator is fully consumed to count elements. Closes the stream.
     *
     * @return the element count
     * @throws IllegalStateException if the stream is already closed
     */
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

    /**
     * Returns a {@code DoubleSummaryStatistics} describing various aggregate values (count, sum, min, max, average)
     * of the elements in this stream. The underlying iterator is fully consumed. Closes the stream.
     *
     * @return a {@code DoubleSummaryStatistics} for this stream's elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public DoubleSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final DoubleSummaryStatistics result = new DoubleSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextDouble());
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
     * Returns {@code true} if any element of this stream matches the provided predicate.
     * Short-circuits as soon as a match is found. Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if any element matches, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.DoublePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextDouble())) {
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

    /**
     * Returns {@code true} if all elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a non-matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if all elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.DoublePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextDouble())) {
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

    /**
     * Returns {@code true} if no elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if no elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.DoublePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextDouble())) {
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

    /**
     * Returns the first element that matches the given predicate as an {@code OptionalDouble},
     * or empty if no element matches. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalDouble} containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalDouble findFirst(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final double e = elements.nextDouble();

                if (predicate.test(e)) {
                    return OptionalDouble.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalDouble.empty();
    }

    /**
     * Returns the last element that matches the given predicate as an {@code OptionalDouble},
     * or empty if no element matches. The entire underlying iterator is consumed to find the last match.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalDouble} containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalDouble findLast(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            double e = 0;
            double result = 0;

            while (elements.hasNext()) {
                e = elements.nextDouble();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalDouble.of(result) : OptionalDouble.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a {@code java.util.stream.DoubleStream} view of this stream's elements,
     * bridging to the JDK standard stream API. If this stream is parallel, a parallel JDK stream is returned.
     * Closing the returned JDK stream closes this stream and invokes any registered close handlers.
     *
     * @return a JDK {@code java.util.stream.DoubleStream} backed by this stream's elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public java.util.stream.DoubleStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final PrimitiveIterator.OfDouble spliterator = new PrimitiveIterator.OfDouble() {
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return elements.nextDouble();
            }
        };

        //noinspection MagicConstant
        return StreamSupport.doubleStream(Spliterators.spliteratorUnknownSize(spliterator, DEFAULT_CHARACTERISTICS_PRIMITIVE_JDK_STREAM), isParallel())
                .onClose(this::close);
    }

    /**
     * Returns the underlying {@code DoubleIteratorEx} for this stream.
     * This is an internal method used by stream infrastructure.
     *
     * @return the underlying {@code DoubleIteratorEx}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    DoubleIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return shareIterator(elements);
    }

    /**
     * Returns a stream with the same elements as this stream if it is non-empty; otherwise the supplier is invoked
     * and a stream of the supplied stream's elements is returned.
     * The supplier is not invoked until the stream is consumed. Closes any produced stream on close.
     *
     * @param supplier a supplier of a substitute {@code DoubleStream} to use when this stream is empty
     * @return a stream of this stream's elements if non-empty, or of the elements of the stream produced by the supplier
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public DoubleStream appendIfEmpty(final Supplier<? extends DoubleStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    /**
     * Executes the given action if this stream is empty, then returns a stream of the same elements.
     * The action is invoked lazily when the returned stream is first iterated.
     *
     * @param action a {@code Runnable} to execute if the stream is empty
     * @return a {@code DoubleStream} that invokes {@code action} once on iteration if empty, then proceeds normally
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public DoubleStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    /**
     * Returns a new {@link ParallelIteratorDoubleStream} that processes this stream's elements
     * in parallel using the specified configuration.
     *
     * @param maxThreadNum the maximum number of threads to use
     * @param splitStrategy the strategy for splitting the work among threads
     * @param asyncExecutor the executor for asynchronous parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code DoubleStream} backed by the same iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected DoubleStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorDoubleStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns {@code true} if this stream has no more elements to iterate (i.e. the underlying iterator
     * reports {@code hasNext() == false}).
     *
     * @return {@code true} if the stream is empty, {@code false} otherwise
     */
    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
