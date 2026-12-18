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
import java.util.BitSet;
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
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ObjShortConsumer;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortToIntFunction;
import com.landawn.abacus.util.function.ShortUnaryOperator;

/**
 * An iterator-based implementation of ShortStream that processes short elements sequentially.
 * This class serves as the default sequential stream implementation for short values,
 * wrapping a ShortIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public ShortStream factory methods rather than instantiating this class directly.
 *
 * @see ShortStream
 * @see ShortIteratorEx
 */
class IteratorShortStream extends AbstractShortStream {

    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final ShortIteratorEx elements;

    /**
     * Constructs an IteratorShortStream from a ShortIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator iterator = ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * IteratorShortStream stream = new IteratorShortStream(iterator);
     * stream.forEach(System.out::println);   // prints 1, 2, 3, 4, 5
     * }</pre>
     *
     * @param values the short iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorShortStream(final ShortIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorShortStream from a ShortIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator iterator = ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorShortStream stream = new IteratorShortStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the short iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorShortStream(final ShortIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorShortStream from a ShortIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * ShortIterator sortedIterator = ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorShortStream stream = new IteratorShortStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalShort min = stream.min();         // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.get());  // prints Min: 1
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the short iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorShortStream(final ShortIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = ShortIteratorEx.of(values);
    }

    @Override
    public ShortStream filter(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    @Override
    public ShortStream takeWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private ShortStream filterByPredicate(final ShortPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends ShortIteratorEx {
            private ShortPredicate predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private short next;

            Selection(final ShortPredicate test, final boolean stop) {
                predicate = test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorShortStream owner() {
                return IteratorShortStream.this;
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
                        final short candidate = elements.nextShort();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorShortStream.this.isClosed())) {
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
            public short nextShort() throws NoSuchElementException {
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
                        while (elements.hasNext() && predicate.test(elements.nextShort())) {
                            result++;
                        }
                    } else {
                        // Keep count cancellable during an endless sequence of rejected values.
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.nextShort())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorShortStream.this.isClosed()) {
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
            public ShortList toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final ShortList result = new ShortList();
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
                        final short candidate = elements.nextShort();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorShortStream.this.isClosed())) {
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
            final class Group extends PredicateBlock<Selection> implements ShortPredicate {
                private final ShortPredicate last = predicate;

                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final short candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final ShortIteratorEx input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final short candidate = input.nextShort();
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
    public ShortStream dropWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends ShortIteratorEx {
            private boolean hasNext = false;
            private short next = 0;
            private ShortPredicate prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final ShortPredicate prefix) {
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
                            next = elements.nextShort();

                            if (!prefix.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                            // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                            // stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorShortStream.this.isClosed()) {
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
            public short nextShort() throws NoSuchElementException {
                if (exhausted || (prefix != null && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextShort();
            }

        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform extends ShortIteratorEx implements MappingCursor {
        private final ShortIteratorEx previous;
        private final ShortIteratorEx prefix;

        Transform(final ShortIteratorEx previous) {
            this.previous = previous;

            if (previous instanceof Transform right && right.prefix instanceof Transform left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final ShortIteratorEx selectedInput() {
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
            ShortIteratorEx input = prefix;
            while (input instanceof Transform earlier) {
                input = earlier.prefix;
            }

            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final short nextShort() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.nextShort());
        }

        private static short readSelected(final ShortIteratorEx prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform) || !MappingCursor.hasLazyInput(input)) {
                return ((ShortIteratorEx) input).nextShort();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            short value = ((ShortIteratorEx) MappingCursor.through(input, Transform.class, pending)).nextShort();
            while (!pending.isEmpty()) {
                value = ((Transform) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private short applyBlock(final short value) {
            if (previous != prefix) {
                final Transform right = (Transform) previous;
                final Transform left = (Transform) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }

            return apply(value);
        }

        abstract short apply(short value);
    }

    @Override
    public ShortStream map(final ShortUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform(elements) {
            @Override
            short apply(final short value) {
                return mapper.applyAsShort(value);
            }
        }, false);
    }

    @Override
    public IntStream mapToInt(final ShortToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextShort());
            }

        }, false);
    }

    @Override
    public <T> Stream<T> mapToObj(final ShortFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextShort());
            }

        }, false, null);
    }

    @Override
    public ShortStream flatMap(final ShortFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new FlatMappedShortIterator() {
            @Override
            ShortStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final short element = elements.nextShort();
                    if (closed) {
                        return null;
                    }

                    final ShortStream s = mapper.apply(element);
                    if (s instanceof final IteratorShortStream mapped && (mapped.elements == elements || mapped.elements == this)) {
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
    public ShortStream flatmap(final ShortFunction<? extends Collection<Short>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new CollectionMappedShortIterator() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final short value = elements.nextShort();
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
    public ShortStream flatMapArray(final ShortFunction<short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends ShortIteratorEx {
            private MappedArrayCursor<ShortIteratorEx, ShortFunction<short[]>, short[]> active;

            ArrayIterator(final ShortIteratorEx source, final ShortFunction<short[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ShortIteratorEx, ShortFunction<short[]>, short[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final short value = cursor.input.nextShort();
                        if (active == null) {
                            return false;
                        }

                        final short[] mapped = cursor.mapper.apply(value);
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
            public short nextShort() throws NoSuchElementException {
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

        final ShortIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapToInt(final ShortFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final short element = elements.nextShort();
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
    public <T> Stream<T> flatMapToObj(final ShortFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final short element = elements.nextShort();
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
    public <T> Stream<T> flatmapToObj(final ShortFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final short value = elements.nextShort();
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
    public ShortStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted() || elements instanceof PrimitiveSeries<?> || elements instanceof PrimitiveOrder) {
            final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
                private boolean closed = false;
                // deep review 2026-11-30 G39: volatile copy of closed for the scan loop of hasNext() only (a long run of
                // equal elements is skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private short prev = 0;
                private short next = 0;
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

                            next = elements.nextShort();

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
                public short nextShort() throws NoSuchElementException {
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
            // A short has only 65536 possible values: a lazy BitSet indexed by the unsigned value (at most 8 KB)
            // avoids per-element boxing/hashing and is released upon exhaustion or stream close.
            final ShortIteratorEx iter = new ShortIteratorEx() {
                private BitSet seen;
                private int distinctCount;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G39: volatile copy of closed for the scan loop of hasNext() only (duplicates are
                // skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private boolean selecting;
                private short next = 0;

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
                        BitSet s = seen;

                        // The volatile flag is read between batches of pulls only, outside the inner loop (see SCAN_CLOSED_CHECK_MASK).
                        for (;;) {
                            int budget = SCAN_CLOSED_CHECK_MASK + 1;

                            while (budget > 0 && elements.hasNext()) {
                                budget--;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                final short candidate = elements.nextShort();

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (s == null) {
                                    s = new BitSet();
                                    seen = s;
                                }

                                final int index = candidate & 0xFFFF;

                                if (!s.get(index)) {
                                    s.set(index);
                                    next = candidate;

                                    if (closed) {
                                        seen = null;
                                        return false;
                                    }

                                    // No later item can be new once the entire 16-bit domain has appeared.
                                    if (++distinctCount == (1 << Short.SIZE)) {
                                        exhausted = true;
                                        seen = null;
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
                public short nextShort() throws NoSuchElementException {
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
    public ShortStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(ShortIteratorEx.empty(), isSorted());
        }

        final class LimitIterator extends ShortIteratorEx implements LimitCursor {
            private final IteratorShortStream owner;
            private final ShortIteratorEx elements;
            private long remaining;

            LimitIterator(final IteratorShortStream owner, final long requested) {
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
            public IteratorShortStream parent() {
                return owner;
            }

            @Override
            public ShortIteratorEx input() {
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
            public short nextShort() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.nextShort();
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

                        nextShort();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextShort() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of ShortIteratorEx.advanceResumably's.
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
                            nextShort();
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

                        nextShort();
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
    public ShortStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends ShortIteratorEx implements SkipCursor {
            private ShortIteratorEx elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorShortStream owner = IteratorShortStream.this;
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
            public IteratorShortStream parent() {
                return IteratorShortStream.this;
            }

            @Override
            public ShortIteratorEx input() {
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
                        elements.nextShort();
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
            public short nextShort() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextShort();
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
            public short[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_SHORT_ARRAY : elements.toArray();
            }

            @Override
            public ShortList toList() {
                skipElements();

                return remainingToSkip < 0 ? new ShortList() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted());
    }

    @Override
    public ShortStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, SHORT_COMPARATOR);
    }

    @Override
    public ShortStream top(final int n, final Comparator<? super Short> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(ShortIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 G33: the sorted-tail path emits the n largest in this stream's (ascending) order, so its
        // result is marked sorted, as ArrayShortStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            // deep review 2026-11-30 G39: volatile copy of closed for the pull loops of init() only, read once per
            // SCAN_CLOSED_CHECK_INTERVAL pulls (as in flatmap above): init() reads the whole source without emitting,
            // possibly on another thread than the one that closes.
            private volatile boolean closeRequested = false;
            private boolean initialized = false;
            private boolean initializing;
            private short[] aar = N.EMPTY_SHORT_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private ShortList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private short[] primitiveHeap;
            private int primitiveHeapSize;
            private InternalUtil.TopCandidates<Short> heap;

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
            public short nextShort() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final short[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;
                final short ret = a[c];

                if (c + 1 >= to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_SHORT_ARRAY;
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
                aar = N.EMPTY_SHORT_ARRAY;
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
                    aar = N.EMPTY_SHORT_ARRAY;
                }
            }

            @Override
            public short[] toArray() {
                if (closed) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final short[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_SHORT_ARRAY;
                    return N.EMPTY_SHORT_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final short[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_SHORT_ARRAY;
                return res;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }

            // The source and comparator can both close this view. Keep the input read separate from
            // the heap update so neither a failed read nor a failed comparison changes earlier candidates.
            private boolean offerTopByComparator(final InternalUtil.TopCandidates<Short> candidates, final int maxPulls) {
                for (int k = 0; k < maxPulls && !closed; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final Short value = elements.nextShort();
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
                    final boolean natural = isSameComparator(comparator, SHORT_COMPARATOR);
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

                        final ShortList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_SHORT_ARRAY;
                        } else {
                            final int size = w.size();
                            final short[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final short[] res = new short[size];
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
                            short[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            if (!onlyPrefix && elements instanceof ShortIteratorEx.Ordered ordered && !closeRequested && !closed
                                    && ordered.order().loadedRemainingForCount() >= SCAN_CLOSED_CHECK_INTERVAL
                                    && ordered.order().values() instanceof ShortStream.RangeIterator range) {
                                final SeriesOrder<Short> order = ordered.order();
                                final int[] ranks = order.topRanks(n, false, () -> closeRequested);
                                if (ranks != null) {
                                    h = new short[n];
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
                                final short value = elements.nextShort();

                                if (closed || ((++pulled & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new short[Math.min(n, 16)];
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
                                aar = N.EMPTY_SHORT_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            InternalUtil.TopCandidates<Short> q = heap;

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
                            final short[] selected = len == 0 ? N.EMPTY_SHORT_ARRAY : new short[len];
                            for (int i = 0; i < len; i++) {
                                selected[i] = q.get(i);
                            }
                            aar = selected;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_SHORT_ARRAY;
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
                        IteratorShortStream.this.close();
                    }
                } finally {
                    initializing = false;
                }
            }

            // The volatile close request is checked between batches.
            private boolean fillWindow(final int maxPulls) {
                ShortList w = window;

                for (int k = 0; k < maxPulls; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final short next = elements.nextShort();
                    if (closed) {
                        return false;
                    }

                    if (w == null) {
                        w = new ShortList(Math.min(n, 16));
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
                final InternalUtil.TopCandidates<Short> candidates = heap;
                if (candidates != null) {
                    candidates.stop();
                    heap = null;
                }
                aar = N.EMPTY_SHORT_ARRAY;
                to = 0;
                window = null;
                primitiveHeap = null;
                primitiveHeapSize = 0;
                closeRequested = true;
            }
        };

        return newStream(iter, sortedTail, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    private static void siftUp(final short[] heap, int k, final short key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final short e = heap[parent];

            if (key >= e) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final short[] heap, int k, final int n, final short key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            short c = heap[child];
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
    public ShortStream onEach(final ShortConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform(elements) {
            @Override
            short apply(final short value) {
                action.accept(value);
                return value;
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.ShortConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedShortIterator mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.nextShort());
                }
            } else if (elements instanceof final CollectionMappedShortIterator grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.nextShort());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.nextShort());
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
    protected short[] toArray(final boolean closeStream) throws IllegalStateException {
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
    public ShortList toShortList() throws IllegalStateException {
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
    public List<Short> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    @Override
    public Set<Short> toSet() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedSet(elements);
        }

        try {
            final Set<Short> result = Suppliers.<Short> ofSet().get();

            if (elements.hasNext()) {
                if (isSorted()) {
                    short prev = elements.nextShort();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final short next = elements.nextShort();

                        if (next != prev) {
                            prev = next;
                            result.add(next);
                        }
                    }
                } else {
                    final BitSet seen = new BitSet();

                    do {
                        final short next = elements.nextShort();
                        final int index = next & 0xFFFF;

                        if (!seen.get(index)) {
                            seen.set(index);
                            result.add(next);
                        }
                    } while (elements.hasNext());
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
    public <C extends Collection<Short>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (elements.hasNext()) {
                preparePrimitiveCollection(result, elements);
                do {
                    result.add(elements.nextShort());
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

    private static final int TO_MULTISET_HISTOGRAM_SPILL = 4096;

    @Override
    public Multiset<Short> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedMultiset(elements);
        }

        try {
            if (!elements.hasNext()) {
                return N.newMultiset();
            }

            final Multiset<Short> result = N.newMultiset();

            if (isSorted()) {
                short runVal = elements.nextShort();
                int runLen = 1;

                while (elements.hasNext()) {
                    final short next = elements.nextShort();

                    if (next == runVal) {
                        if (runLen == Integer.MAX_VALUE) {
                            result.add(runVal, Integer.MAX_VALUE);
                            result.add(runVal);
                        } else {
                            runLen++;
                        }
                    } else {
                        result.add(runVal, runLen);
                        runVal = next;
                        runLen = 1;
                    }
                }

                result.add(runVal, runLen);
                return result;
            }

            for (int i = 0; i < TO_MULTISET_HISTOGRAM_SPILL; i++) {
                result.add(elements.nextShort());

                if (!elements.hasNext()) {
                    return result;
                }
            }

            // Keep the existing entries in place. Batching only starts after a full prefix.
            final MultisetCounts16 counts = new MultisetCounts16();
            for (final Multiset.Entry<Short> entry : result.entrySet()) {
                counts.seed((char) entry.element().shortValue(), entry.count());
            }

            do {
                final short value = elements.nextShort();
                if (!counts.tryIncrement((char) value)) {
                    result.setCount(value, Integer.MAX_VALUE);
                    result.add(value);
                }
            } while (elements.hasNext());

            counts.copyShortsTo(result);
            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Throwables.ShortFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            short next = 0;

            while (elements.hasNext()) {
                next = elements.nextShort();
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Collector<? super Short, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Short> downstreamAccumulator = (BiConsumer<Object, ? super Short>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            short next = 0;

            while (elements.hasNext()) {
                next = elements.nextShort();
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
    public short reduce(final short identity, final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            short result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsShort(result, elements.nextShort());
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
    public OptionalShort reduce(final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalShort.empty();
            }

            short result = elements.nextShort();

            while (elements.hasNext()) {
                result = accumulator.applyAsShort(result, elements.nextShort());
            }

            return OptionalShort.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjShortConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextShort());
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
    public OptionalShort min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalShort.empty();
            } else if (isSorted()) {
                return OptionalShort.of(elements.nextShort());
            } else if (elements instanceof RankSelection source) {
                source.retainMinimum();
            }

            short candidate = elements.nextShort();
            short next = 0;

            while (elements.hasNext()) {
                next = elements.nextShort();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalShort.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort max() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return last();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(1);
            }

            if (!elements.hasNext()) {
                return OptionalShort.empty();
            }

            short candidate = elements.nextShort();
            short next = 0;

            while (elements.hasNext()) {
                next = elements.nextShort();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalShort.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(k);
                return elements.hasNext() ? OptionalShort.of(elements.nextShort()) : OptionalShort.empty();
            }

            if (isSorted()) {
                final long retained = skipToTail(elements, k);
                if (retained >= 0) {
                    if (retained < k) {
                        elements.advance(retained);
                        return OptionalShort.empty();
                    }

                    final short selected = elements.nextShort();
                    elements.advance(k - 1L);
                    return OptionalShort.of(selected);
                }
            }

            // Keep the sorted ring no larger than the fixed histogram below.
            if (isSorted() && k <= 65536 * Integer.BYTES / Short.BYTES) {
                short[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final short v = elements.nextShort();
                    if (window == null) {
                        window = new short[Math.min(k, 16)];
                    }
                    if (size < k) {
                        if (size == window.length) {
                            window = Arrays.copyOf(window, Math.min(k, window.length << 1));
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
                    return OptionalShort.empty();
                }
                return OptionalShort.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalShort.empty();
            }

            // Small inputs or ranks favor a primitive min-heap. Larger ranks spill to a
            // fixed histogram only when enough values arrive to justify its allocation.
            return kthLargestByHeap(elements, k, k <= KTH_LARGEST_HEAP_ONLY_K ? Long.MAX_VALUE : KTH_LARGEST_HISTOGRAM_SPILL);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Above this {@code k}, {@link #kthLargest(int)} spills its heap to a histogram once
     * {@link #KTH_LARGEST_HISTOGRAM_SPILL} elements have been read; up to it the heap alone is faster.
     */
    private static final int KTH_LARGEST_HEAP_ONLY_K = 512;

    /**
     * Number of elements {@link #kthLargest(int)} offers to its heap before a large {@code k} switches to the
     * 65536-bin histogram (256 KiB), so inputs up to this size never allocate the histogram.
     */
    private static final long KTH_LARGEST_HISTOGRAM_SPILL = 4096;

    /**
     * Keeps the largest values in a primitive heap, spilling only when more elements follow a full batch.
     */
    private static OptionalShort kthLargestByHeap(final ShortIteratorEx iter, final int k, long limit) {
        short[] heap = new short[Math.min(k, 16)];
        int size = 0;
        final int half = k >>> 1;

        do {
            limit--;
            final short v = iter.nextShort();

            if (size < k) {
                if (size == heap.length) {
                    heap = Arrays.copyOf(heap, Math.min(k, heap.length << 1));
                }

                int i = size++;

                while (i > 0) {
                    final int parent = (i - 1) >>> 1;
                    final short pVal = heap[parent];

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
                    short cVal = heap[child];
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
        } while (limit > 0 && iter.hasNext());

        // A positive remaining budget means the source already reported its end.
        if (limit == 0 && iter.hasNext()) {
            return kthLargestByHistogram(iter, heap, size, k);
        }

        return size < k ? OptionalShort.empty() : OptionalShort.of(heap[0]);
    }

    /**
     * Returns the {@code k}-th largest of the first {@code size} values of {@code heap} plus every remaining element of
     * {@code iter}, counted in a 65536-bin histogram. The heap holds the {@code k} largest values read so far, and
     * every value it rejected is not greater than any of the {@code k} retained ones (ties are rejected too), so
     * dropping it cannot change the k-th largest value.
     */
    private static OptionalShort kthLargestByHistogram(final ShortIteratorEx iter, final short[] heap, final int size, final int k) {
        final int[] counts = new int[65536];

        for (int i = 0; i < size; i++) {
            counts[heap[i] - Short.MIN_VALUE]++;
        }

        // Cap each bin at k. Even a single repeated value can occur more than Integer.MAX_VALUE times.
        do {
            final int slot = iter.nextShort() - Short.MIN_VALUE;
            if (counts[slot] < k) {
                counts[slot]++;
            }
        } while (iter.hasNext());

        int remaining = k;

        for (int slot = counts.length - 1; slot >= 0; slot--) {
            remaining -= counts[slot];

            if (remaining <= 0) {
                return OptionalShort.of((short) (slot + Short.MIN_VALUE));
            }
        }

        return OptionalShort.empty();
    }

    @Override
    public int sum() throws IllegalStateException, ArithmeticException {
        assertNotClosed();

        try {
            if (elements instanceof RepeatedIntegral repeated) {
                return repeated.sumToInt();
            }

            if (elements instanceof RangeIterator range) {
                return Numbers.toIntExact(range.drainSum());
            }
            if (elements instanceof PrimitiveOrder ordered && elements.hasNext()) {
                return new OrderedIntegral(ordered).drainIntSum();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)

            while (elements.hasNext()) {
                // An iterator-backed stream can hold more than 2^48 elements, so the long accumulator itself can wrap.
                // Math.addExact threw "long overflow" as soon as a PARTIAL sum left the long range,
                // even when the exact total fits the documented int. Same wrap-safe accumulation as average(): detect the
                // wrap with the addExact bit test (no exception, no allocation per element) and count it, so the exact
                // total is carry * 2^64 + sum and the documented ArithmeticException is thrown only for a total outside
                // the int range.
                final short value = elements.nextShort();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
            }

            if (carry != 0) {
                // The exact total carry * 2^64 + sum (with sum in the long range) is at least 2^63 in magnitude, so it
                // cannot fit an int; same message as Math.toIntExact below. Reaching this branch takes more than
                // 2^48 elements, which no unit test can afford (see PrimitiveStreamsReview20260925Test).
                throw new ArithmeticException("integer overflow");
            }

            return Numbers.toIntExact(sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the arithmetic mean of the elements in this stream as an {@code OptionalDouble}, or an empty
     * {@code OptionalDouble} if the stream is empty. The underlying iterator is fully consumed. Closes the stream.
     *
     * <p>The elements are summed exactly: the {@code long} accumulator's wraps are counted, so the total
     * {@code carry * 2^64 + sum} cannot overflow however many elements there are (a wrap needs more than about
     * 2^48 {@code short} elements). The exact total is then converted to {@code double} and divided by the element count.</p>
     *
     * @return an {@code OptionalDouble} containing the average, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            if (elements instanceof RepeatedIntegral repeated) {
                return OptionalDouble.of(repeated.mean(false));
            }

            if (elements instanceof RangeIterator range) {
                final long size = range.remainingForCount();
                return OptionalDouble.of((double) range.drainSum() / size);
            }
            if (elements instanceof PrimitiveOrder ordered) {
                return OptionalDouble.of(OrderedIntegral.drainMean(ordered, false));
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)
            long count = 0;

            do {
                // Detect a long wrap with Math.addExact's bit test (no exception, no allocation per element) and count it,
                // so the exact total is carry * 2^64 + sum. A try/catch around Math.addExact cannot be used: the
                // iterator itself may throw ArithmeticException.
                final short value = elements.nextShort();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            return OptionalDouble.of(narrowMean(carry, sum, count));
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
    public ShortSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RepeatedIntegral repeated) {
                final long size = elements.remainingForCount();
                if (size == 0) {
                    return new ShortSummaryStatistics();
                }

                final short value = (short) repeated.repeatedValue();
                return new ShortSummaryStatistics(size, value, value, repeated.drainCheckedSum(size));
            }

            if (elements instanceof RangeIterator range) {
                return range.drainStatistics();
            }
            if (elements instanceof PrimitiveOrder ordered && elements.hasNext()) {
                final OrderedIntegral range = new OrderedIntegral(ordered);
                return new ShortSummaryStatistics(range.size, (short) range.min, (short) range.max, range.drainStatisticsSum(true));
            }

            final ShortSummaryStatistics result = new ShortSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextShort());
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
    public <E extends Exception> boolean anyMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextShort())) {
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
    public <E extends Exception> boolean allMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextShort())) {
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
    public <E extends Exception> boolean noneMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextShort())) {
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
    public <E extends Exception> OptionalShort findFirst(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final short e = elements.nextShort();

                if (predicate.test(e)) {
                    return OptionalShort.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalShort.empty();
    }

    @Override
    public <E extends Exception> OptionalShort findLast(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            short e = 0;
            short result = 0;

            while (elements.hasNext()) {
                e = elements.nextShort();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalShort.of(result) : OptionalShort.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public IntStream asIntStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new IntIteratorEx.Widened<>(elements) {
            @Override
            public int nextInt() throws NoSuchElementException {
                return source.nextShort();
            }

            // deep review 2026-11-30 G39: widen the source's own bulk toArray() into one exactly sized int[] instead of
            // growing an IntList element by element and trimming it (measured: see DeepReview20261130G39Test).
            @Override
            public int[] toArray() {
                final short[] a = source.toArray();
                final int len = a.length;

                if (len == 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] ret = new int[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns the backing {@link ShortIteratorEx} for internal stream pipeline operations.
     *
     * @return the underlying {@link ShortIteratorEx}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    ShortIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return shareIterator(elements);
    }

    @Override
    public ShortStream appendIfEmpty(final Supplier<? extends ShortStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    @Override
    public ShortStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    @Override
    protected ShortStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorShortStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
