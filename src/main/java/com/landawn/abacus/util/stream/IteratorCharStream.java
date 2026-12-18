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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharToIntFunction;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.function.ObjCharConsumer;

/**
 * An iterator-based implementation of CharStream that processes char elements sequentially.
 * This class serves as the default sequential stream implementation for char values,
 * wrapping a CharIterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public CharStream factory methods rather than instantiating this class directly.
 *
 * @see CharStream
 * @see CharIteratorEx
 */
class IteratorCharStream extends AbstractCharStream {

    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final CharIteratorEx elements;

    /**
     * Constructs an IteratorCharStream from a CharIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * IteratorCharStream stream = new IteratorCharStream(iterator);
     * stream.forEach(System.out::println);   // prints a, b, c, d, e
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorCharStream from a CharIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorCharStream stream = new IteratorCharStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorCharStream from a CharIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * CharIterator sortedIterator = CharIterator.of('a', 'b', 'c', 'd', 'e');
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorCharStream stream = new IteratorCharStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalChar min = stream.min();          // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.get());  // prints Min: a
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the char iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorCharStream(final CharIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = CharIteratorEx.of(values);
    }

    /**
     * Returns a stream consisting of elements of this stream that match the given predicate.
     * Lazily iterates the underlying iterator, advancing it only as the returned stream is consumed.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream filter(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    /**
     * Returns a stream consisting of elements from this stream while the given predicate holds.
     * Once an element fails the predicate, no further elements are included.
     * Lazily iterates the underlying iterator.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} of elements from the start while {@code predicate} is satisfied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream takeWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private CharStream filterByPredicate(final CharPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends CharIteratorEx {
            private CharPredicate predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private char next;

            Selection(final CharPredicate test, final boolean stop) {
                predicate = test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorCharStream owner() {
                return IteratorCharStream.this;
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
                        final char candidate = elements.nextChar();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorCharStream.this.isClosed())) {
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
            public char nextChar() throws NoSuchElementException {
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
                        while (elements.hasNext() && predicate.test(elements.nextChar())) {
                            result++;
                        }
                    } else {
                        // Keep count cancellable during an endless sequence of rejected values.
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.nextChar())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorCharStream.this.isClosed()) {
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
            public CharList toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final CharList result = new CharList();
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
                        final char candidate = elements.nextChar();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorCharStream.this.isClosed())) {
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
            final class Group extends PredicateBlock<Selection> implements CharPredicate {
                private final CharPredicate last = predicate;

                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final char candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final CharIteratorEx input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final char candidate = input.nextChar();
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
     * @return a new {@code CharStream} with leading elements dropped while {@code predicate} holds
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream dropWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends CharIteratorEx {
            private boolean hasNext = false;
            private char next = 0;
            private CharPredicate prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final CharPredicate prefix) {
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
                            next = elements.nextChar();

                            if (!prefix.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                            // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                            // stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorCharStream.this.isClosed()) {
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
            public char nextChar() throws NoSuchElementException {
                if (exhausted || (prefix != null && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextChar();
            }

        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform extends CharIteratorEx implements MappingCursor {
        private final CharIteratorEx previous;
        private final CharIteratorEx prefix;

        Transform(final CharIteratorEx previous) {
            this.previous = previous;

            if (previous instanceof Transform right && right.prefix instanceof Transform left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final CharIteratorEx selectedInput() {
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
            CharIteratorEx input = prefix;
            while (input instanceof Transform earlier) {
                input = earlier.prefix;
            }

            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final char nextChar() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.nextChar());
        }

        private static char readSelected(final CharIteratorEx prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform) || !MappingCursor.hasLazyInput(input)) {
                return ((CharIteratorEx) input).nextChar();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            char value = ((CharIteratorEx) MappingCursor.through(input, Transform.class, pending)).nextChar();
            while (!pending.isEmpty()) {
                value = ((Transform) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private char applyBlock(final char value) {
            if (previous != prefix) {
                final Transform right = (Transform) previous;
                final Transform left = (Transform) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }

            return apply(value);
        }

        abstract char apply(char value);
    }

    /**
     * Returns a stream consisting of the results of applying the given function to the elements of this stream.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code CharStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream map(final CharUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform(elements) {
            @Override
            char apply(final char value) {
                return mapper.applyAsChar(value);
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
    public IntStream mapToInt(final CharToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextChar());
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
    public <T> Stream<T> mapToObj(final CharFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextChar());
            }

        }, false, null);
    }

    /**
     * Returns a stream consisting of the results of replacing each element of this stream
     * with the contents of a mapped stream. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code CharStream}
     * @return a new {@code CharStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMap(final CharFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new FlatMappedCharIterator() {
            @Override
            CharStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final char element = elements.nextChar();
                    if (closed) {
                        return null;
                    }

                    final CharStream s = mapper.apply(element);
                    if (s instanceof final IteratorCharStream mapped && (mapped.elements == elements || mapped.elements == this)) {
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
     * Returns a stream consisting of the results of replacing each element with the contents
     * of a mapped {@code Collection<Character>}. {@code null} or empty collections contribute no elements.
     * A {@code null} {@link Character} element inside a returned collection is emitted as {@code '\0'}.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a collection of chars
     * @return a new {@code CharStream} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatmap(final CharFunction<? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CollectionMappedCharIterator() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final char value = elements.nextChar();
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
     * Returns a stream formed by replacing each element of this stream with the contents
     * of a mapped {@code char[]} array. {@code null} or empty arrays contribute no elements.
     * Lazily iterates the underlying iterator.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code char[]}
     * @return a new {@code CharStream} formed by concatenating the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapArray(final CharFunction<char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends CharIteratorEx {
            private MappedArrayCursor<CharIteratorEx, CharFunction<char[]>, char[]> active;

            ArrayIterator(final CharIteratorEx source, final CharFunction<char[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<CharIteratorEx, CharFunction<char[]>, char[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final char value = cursor.input.nextChar();
                        if (active == null) {
                            return false;
                        }

                        final char[] mapped = cursor.mapper.apply(value);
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
            public char nextChar() throws NoSuchElementException {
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

        final CharIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns an {@code IntStream} formed by replacing each element of this stream with the contents
     * of a mapped {@code IntStream}. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper a non-interfering, stateless function mapping each element to an {@code IntStream}
     * @return a new {@code IntStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final CharFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final char element = elements.nextChar();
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
     * Returns a {@code Stream} formed by replacing each element of this stream with the contents
     * of a mapped {@code Stream<T>}. Lazily iterates the underlying iterator;
     * each mapped stream is closed after its contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a {@code Stream<T>}
     * @return a new {@code Stream<T>} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final CharFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final char element = elements.nextChar();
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
     * Returns a {@code Stream} formed by replacing each element of this stream with the contents
     * of a mapped {@code Collection<T>}. {@code null} or empty collections contribute no elements.
     * Lazily iterates the underlying iterator.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each element to a collection of objects
     * @return a new {@code Stream<T>} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final CharFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final char value = elements.nextChar();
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
     * Sorted streams and direct ranges compare adjacent elements.
     * Other streams track previously seen values in a bit set indexed by char value.
     * Lazily iterates the underlying iterator.
     *
     * @return a new {@code CharStream} containing only distinct elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted() || elements instanceof PrimitiveSeries<?> || elements instanceof PrimitiveOrder) {
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
                // Plain close flag on the per-element fast path (no volatile load per element).
                private boolean closed = false;
                // Volatile shadow of closed polled only once per SCAN_CLOSED_CHECK_INTERVAL skipped duplicates
                // so cross-thread close() cannot be hoisted by JIT out of a long run of equal elements.
                private volatile boolean closeRequested;
                private boolean hasNext = false;
                private boolean selecting;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private char prev = 0;
                private char next = 0;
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

                            next = elements.nextChar();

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

                            // Poll the volatile shadow flag periodically while skipping equal elements so
                            // cross-thread cancellation stops long duplicate runs without per-element overhead.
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
                public char nextChar() throws NoSuchElementException {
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
                    // Written last so any thread observing closeRequested also observes closed and hasNext = false.
                    closeRequested = true;
                }
            };

            return newStream(iter, isSorted(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        } else {
            // A char has only 65536 possible values: a BitSet (at most 8 KB, grown only up to the largest char seen)
            // replaces a boxed HashSet, which costs a hash lookup and (for a char above 127) a Character allocation per
            // element, plus a node per distinct value.
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
                private BitSet seen;
                private int distinctCount;
                // Latched once the source reports no more elements: seen is released then, so polling a source
                // that later yields more elements cannot restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Plain close flag on the per-element fast path (no volatile load per element).
                private boolean closed = false;
                // Volatile shadow of closed polled only once per SCAN_CLOSED_CHECK_INTERVAL skipped duplicates
                // so cross-thread close() cannot be hoisted by JIT out of a long duplicate-skipping scan.
                private volatile boolean closeRequested;
                private boolean hasNext = false;
                private boolean selecting;
                private char next = 0;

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
                        BitSet s = seen;

                        while (elements.hasNext()) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final char ch = elements.nextChar();

                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new BitSet();
                                seen = s;
                            }

                            if (!s.get(ch)) {
                                s.set(ch);
                                next = ch;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                // No later item can be new once the entire 16-bit domain has appeared.
                                if (++distinctCount == (1 << Character.SIZE)) {
                                    exhausted = true;
                                    seen = null;
                                }

                                hasNext = true;
                                return true;
                            }

                            // Poll the volatile shadow flag periodically while skipping duplicates so
                            // cross-thread cancellation stops long duplicate runs without per-element overhead.
                            if (--budget == 0) {
                                if (closeRequested) {
                                    seen = null;
                                    return false;
                                }
                                budget = SCAN_CLOSED_CHECK_INTERVAL;
                            }
                        }

                        exhausted = true;
                        seen = null;
                    } finally {
                        selecting = false;
                    }

                    return hasNext;
                }

                @Override
                public char nextChar() throws NoSuchElementException {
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
                    // Written last so any thread observing closeRequested also observes closed, hasNext = false, and seen = null.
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
     * @return a new {@code CharStream} containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public CharStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(CharIteratorEx.empty(), isSorted());
        }

        final class LimitIterator extends CharIteratorEx implements LimitCursor {
            private final IteratorCharStream owner;
            private final CharIteratorEx elements;
            private long remaining;

            LimitIterator(final IteratorCharStream owner, final long requested) {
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
            public IteratorCharStream parent() {
                return owner;
            }

            @Override
            public CharIteratorEx input() {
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
            public char nextChar() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.nextChar();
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

                        nextChar();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextChar() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of CharIteratorEx.advanceResumably's.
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
                            nextChar();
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

                        nextChar();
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
     * @return a {@code CharStream} with the first {@code n} elements skipped (this stream if {@code n} is 0)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public CharStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends CharIteratorEx implements SkipCursor {
            private CharIteratorEx elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorCharStream owner = IteratorCharStream.this;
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
            public IteratorCharStream parent() {
                return IteratorCharStream.this;
            }

            @Override
            public CharIteratorEx input() {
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
                        elements.nextChar();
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
            public char nextChar() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextChar();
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
            public char[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_CHAR_ARRAY : elements.toArray();
            }

            @Override
            public CharList toList() {
                skipElements();

                return remainingToSkip < 0 ? new CharList() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted());
    }

    /**
     * Returns a stream that performs the given action on each element as it is consumed,
     * primarily for debugging purposes. Lazily iterates the underlying iterator.
     *
     * @param action a non-interfering action to perform on each element as it is pulled
     * @return a new {@code CharStream} that applies the action to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream onEach(final CharConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform(elements) {
            @Override
            char apply(final char value) {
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
    public <E extends Exception> void forEach(final Throwables.CharConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedCharIterator mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.nextChar());
                }
            } else if (elements instanceof final CollectionMappedCharIterator grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.nextChar());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.nextChar());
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
     * Returns all remaining elements of this stream as a {@code char[]}, optionally closing the stream.
     * This is an internal method used by stream infrastructure.
     *
     * @param closeStream if {@code true}, the stream is closed after the array is collected
     * @return a {@code char[]} containing all remaining elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected char[] toArray(final boolean closeStream) throws IllegalStateException {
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
     * Collects all elements of this stream into a {@code CharList} and closes the stream.
     *
     * @return a {@code CharList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharList toCharList() throws IllegalStateException {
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
     * Collects all elements of this stream into a {@code List<Character>} and closes the stream.
     *
     * @return a {@code List<Character>} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Character> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    /**
     * Collects all elements of this stream into a {@code Set<Character>} and closes the stream.
     *
     * @return a {@code Set<Character>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Character> toSet() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedSet(elements);
        }

        try {
            final Set<Character> result = Suppliers.<Character> ofSet().get();

            if (elements.hasNext()) {
                if (isSorted()) {
                    char prev = elements.nextChar();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final char ch = elements.nextChar();

                        if (ch != prev) {
                            prev = ch;
                            result.add(ch);
                        }
                    }
                } else {
                    final BitSet seen = new BitSet();

                    do {
                        final char ch = elements.nextChar();

                        if (!seen.get(ch)) {
                            seen.set(ch);
                            result.add(ch);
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
    public <C extends Collection<Character>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (elements.hasNext()) {
                preparePrimitiveCollection(result, elements);
                do {
                    result.add(elements.nextChar());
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

    /**
     * Collects all elements of this stream into a {@code Multiset<Character>} and closes the stream.
     * Elements with equal values will have their counts incremented accordingly.
     *
     * @return a {@code Multiset<Character>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Character> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (elements.repeatedSource() != null || isRepeatedOrder(elements)) {
            return collectRepeatedMultiset(elements);
        }

        try {
            if (!elements.hasNext()) {
                return N.newMultiset();
            }

            final Multiset<Character> result = N.newMultiset();

            if (isSorted()) {
                char runVal = elements.nextChar();
                int runLen = 1;

                while (elements.hasNext()) {
                    final char next = elements.nextChar();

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
                result.add(elements.nextChar());

                if (!elements.hasNext()) {
                    return result;
                }
            }

            // Keep the existing entries in place. Batching only starts after a full prefix.
            final MultisetCounts16 counts = new MultisetCounts16();
            for (final Multiset.Entry<Character> entry : result.entrySet()) {
                counts.seed(entry.element(), entry.count());
            }

            do {
                final char value = elements.nextChar();
                if (!counts.tryIncrement(value)) {
                    result.setCount(value, Integer.MAX_VALUE);
                    result.add(value);
                }
            } while (elements.hasNext());

            counts.copyCharsTo(result);
            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Character> downstreamAccumulator = (BiConsumer<Object, ? super Character>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();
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
    public char reduce(final char identity, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            char result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsChar(result, elements.nextChar());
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
     * and returns an {@code OptionalChar} describing the reduced value, or empty if the stream is empty.
     * Consumes the entire underlying iterator. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalChar} containing the result, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalChar reduce(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return OptionalChar.empty();
            }

            char result = elements.nextChar();

            while (elements.hasNext()) {
                result = accumulator.applyAsChar(result, elements.nextChar());
            }

            return OptionalChar.of(result);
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
     * CharList list = CharStream.of('a', 'b', 'c').collect(CharList::new, CharList::add, CharList::addAll);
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
    public <R> R collect(final Supplier<R> supplier, final ObjCharConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextChar());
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
     * Returns the minimum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the first element is returned without full iteration;
     * otherwise all elements are scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                return OptionalChar.of(elements.nextChar());
            } else if (elements instanceof RankSelection source) {
                source.retainMinimum();
            }

            char candidate = elements.nextChar();
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalChar.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the last element is returned as by {@link #last()};
     * otherwise all elements are scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar max() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return last();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(1);
            }

            if (!elements.hasNext()) {
                return OptionalChar.empty();
            }

            char candidate = elements.nextChar();
            char next = 0;

            while (elements.hasNext()) {
                next = elements.nextChar();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalChar.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream (1-based), or an empty {@code OptionalChar}
     * if the stream contains fewer than {@code k} elements.
     * The underlying iterator is fully consumed. Closes the stream.
     *
     * @param k the 1-based rank of the desired largest element (e.g. 1 = largest, 2 = second largest)
     * @return an {@code OptionalChar} containing the k-th largest element, or empty if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @Override
    public OptionalChar kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        if (k == 1) {
            return max();
        }

        try {
            if (elements instanceof RankSelection source) {
                source.retainLargest(k);
                return elements.hasNext() ? OptionalChar.of(elements.nextChar()) : OptionalChar.empty();
            }

            if (isSorted()) {
                final long retained = skipToTail(elements, k);
                if (retained >= 0) {
                    if (retained < k) {
                        elements.advance(retained);
                        return OptionalChar.empty();
                    }

                    final char selected = elements.nextChar();
                    elements.advance(k - 1L);
                    return OptionalChar.of(selected);
                }
            }

            // Keep the sorted ring no larger than the fixed histogram below.
            if (isSorted() && k <= 65536 * Integer.BYTES / Character.BYTES) {
                char[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final char v = elements.nextChar();
                    if (window == null) {
                        window = new char[Math.min(k, 16)];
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
                    return OptionalChar.empty();
                }
                return OptionalChar.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalChar.empty();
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
    private static OptionalChar kthLargestByHeap(final CharIteratorEx iter, final int k, long limit) {
        char[] heap = new char[Math.min(k, 16)];
        int size = 0;
        final int half = k >>> 1;

        do {
            limit--;
            final char v = iter.nextChar();

            if (size < k) {
                if (size == heap.length) {
                    heap = Arrays.copyOf(heap, Math.min(k, heap.length << 1));
                }

                int i = size++;

                while (i > 0) {
                    final int parent = (i - 1) >>> 1;
                    final char pVal = heap[parent];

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
                    char cVal = heap[child];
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

        return size < k ? OptionalChar.empty() : OptionalChar.of(heap[0]);
    }

    /**
     * Returns the {@code k}-th largest of the first {@code size} values of {@code heap} plus every remaining element of
     * {@code iter}, counted in a 65536-bin histogram. The heap holds the {@code k} largest values read so far, and
     * every value it rejected is not greater than any of the {@code k} retained ones (ties are rejected too), so
     * dropping it cannot change the k-th largest value.
     */
    private static OptionalChar kthLargestByHistogram(final CharIteratorEx iter, final char[] heap, final int size, final int k) {
        final int[] counts = new int[65536];

        for (int i = 0; i < size; i++) {
            counts[heap[i]]++;
        }

        // Cap each bin at k. Even a single repeated value can occur more than Integer.MAX_VALUE times.
        do {
            final int slot = iter.nextChar();
            if (counts[slot] < k) {
                counts[slot]++;
            }
        } while (iter.hasNext());

        int remaining = k;

        for (int slot = counts.length - 1; slot >= 0; slot--) {
            remaining -= counts[slot];

            if (remaining <= 0) {
                return OptionalChar.of((char) slot);
            }
        }

        return OptionalChar.empty();
    }

    /**
     * Returns the sum of the char values (treated as unsigned integers) in this stream.
     * The underlying iterator is fully consumed. Closes the stream.
     *
     * @return the integer sum of all elements in this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows an {@code int}
     */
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
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (char values are non-negative, so it only increments)

            while (elements.hasNext()) {
                // An iterator-backed stream can hold more than 2^47 elements, so the long accumulator itself can wrap.
                // Math.addExact threw "long overflow" as soon as a PARTIAL sum left the long range,
                // even when the exact total fits the documented int. Same wrap-safe accumulation as average(): detect the
                // wrap with the addExact bit test (no exception, no allocation per element) and count it, so the exact
                // total is carry * 2^64 + sum and the documented ArithmeticException is thrown only for a total outside
                // the int range.
                final char value = elements.nextChar();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry++;
                }

                sum = r;
            }

            if (carry != 0) {
                // The exact total carry * 2^64 + sum (with sum in the long range) is at least 2^63 in magnitude, so it
                // cannot fit an int; same message as Math.toIntExact below. Reaching this branch takes more than
                // 2^47 elements, which no unit test can afford (see PrimitiveStreamsReview20260925Test).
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
     * 2^47 {@code char} elements). The exact total is then converted to {@code double} and divided by the element count.</p>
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
                final char value = elements.nextChar();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry++; // A char is unsigned, so only positive overflow is possible.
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
     * Returns a {@code CharSummaryStatistics} describing various aggregate values (count, sum, min, max, average)
     * of the elements in this stream. The underlying iterator is fully consumed. Closes the stream.
     *
     * @return a {@code CharSummaryStatistics} for this stream's elements
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the running count or sum exceeds the range of a {@code long}
     */
    @Override
    public CharSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            if (elements instanceof RepeatedIntegral repeated) {
                final long size = elements.remainingForCount();
                if (size == 0) {
                    return new CharSummaryStatistics();
                }

                final char value = (char) repeated.repeatedValue();
                return new CharSummaryStatistics(size, value, value, repeated.drainCheckedSum(size));
            }

            if (elements instanceof RangeIterator range) {
                return range.drainStatistics();
            }
            if (elements instanceof PrimitiveOrder ordered && elements.hasNext()) {
                final OrderedIntegral range = new OrderedIntegral(ordered);
                return new CharSummaryStatistics(range.size, (char) range.min, (char) range.max, range.drainStatisticsSum(true));
            }

            final CharSummaryStatistics result = new CharSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextChar());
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
    public <E extends Exception> boolean anyMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextChar())) {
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
    public <E extends Exception> boolean allMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextChar())) {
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
    public <E extends Exception> boolean noneMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextChar())) {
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
     * Returns the first element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findFirst(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final char element = elements.nextChar();

                if (predicate.test(element)) {
                    return OptionalChar.of(element);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalChar.empty();
    }

    /**
     * Returns the last element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. The entire underlying iterator is consumed to find the last match.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findLast(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            char element = 0;
            char result = 0;

            while (elements.hasNext()) {
                element = elements.nextChar();

                if (predicate.test(element)) {
                    result = element;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalChar.of(result) : OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@code IntStream} consisting of the {@code int} values of the elements of this stream.
     * Each {@code char} element is widened to an {@code int} without sign-extension.
     * Lazily iterates the underlying iterator.
     *
     * @return an {@code IntStream} with the same elements widened to {@code int}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public IntStream asIntStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new IntIteratorEx.Widened<>(elements) {
            @Override
            public int nextInt() throws NoSuchElementException {
                return source.nextChar();
            }

            // deep review 2026-11-30 G42: widen the source's own bulk toArray() into one exactly sized int[] instead of
            // growing an IntList element by element and trimming it. This stage runs no callback, so the order of the
            // upstream side effects is unchanged.
            @Override
            public int[] toArray() {
                final char[] a = source.toArray();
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
     * Returns the underlying {@code CharIteratorEx} for this stream.
     * This is an internal method used by stream infrastructure.
     *
     * @return the underlying {@code CharIteratorEx}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    CharIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return shareIterator(elements);
    }

    /**
     * Returns a stream with the same elements as this stream if it is non-empty; otherwise the supplier is invoked
     * and a stream of the supplied stream's elements is returned.
     * The supplier is not invoked until the stream is consumed. Closes any produced stream on close.
     *
     * @param supplier a supplier of a substitute {@code CharStream} to use when this stream is empty
     * @return a stream of this stream's elements if non-empty, or of the elements of the stream produced by the supplier
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public CharStream appendIfEmpty(final Supplier<? extends CharStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    /**
     * Executes the given action if this stream is empty, then returns a stream of the same elements.
     * The action is invoked lazily when the returned stream is first iterated.
     *
     * @param action a {@code Runnable} to execute if the stream is empty
     * @return a {@code CharStream} that invokes {@code action} once on iteration if empty, then proceeds normally
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    /**
     * Returns a new {@link ParallelIteratorCharStream} that processes this stream's elements
     * in parallel using the specified configuration.
     *
     * @param maxThreadNum the maximum number of threads to use
     * @param splitStrategy the strategy for splitting the work among threads
     * @param asyncExecutor the executor for asynchronous parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code CharStream} backed by the same iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected CharStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorCharStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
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
