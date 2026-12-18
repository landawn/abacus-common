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

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;
import java.util.stream.StreamSupport;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * An iterator-based implementation of Stream that processes elements sequentially.
 * This class serves as the default sequential stream implementation for object references,
 * wrapping an Iterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public Stream factory methods rather than instantiating this class directly.
 *
 * <p>{@link ParallelIteratorStream} extends this class, so every operation that it does not override runs the
 * sequential implementation below on a parallel stream as well (and {@code newStream(..)} keeps the result parallel).
 * Such an implementation must therefore not assume {@code isParallel() == false}; where the parallel stream should
 * use another path, it checks {@link #isParallel()} (see {@code flatMapArrayToChar} and its siblings).
 *
 * @param <T> the type of stream elements
 * @see Stream
 * @see ObjIteratorEx
 * @see ParallelIteratorStream
 */
class IteratorStream<T> extends AbstractStream<T> {

    private static final Object NONE = new Object();

    // Poll for cancellation in batches during long scans and chunk/window fills. Must be a power of two.
    private static final int TOP_CLOSED_CHECK_INTERVAL = 1024;

    // Long gaps can span billions of elements. Poll for cancellation while skipping on a worker thread.
    private static final int GAP_CLOSED_CHECK_INTERVAL = 1024;

    // Keep iterator state simple for ordinary, short-lived object pipelines. Do not add
    // per-element reference clearing, eager child detachment, or field-to-local rewrites
    // solely for earlier GC; resource ownership and close/cancellation cleanup still apply.

    /**
     * The backing element source. A source that is already an {@link ObjIteratorEx} is used as-is;
     * any other {@link Iterator} is wrapped. It is consumed lazily, so it must not be advanced
     * externally once this stream has been created.
     */
    final ObjIteratorEx<T> elements;

    // Tracks whether this stream's iterator has been handed out (or inherited by a retained downstream view).
    boolean iteratorExposed;

    /**
     * Largest chunk/window size for which {@code split}/{@code sliding} pre-size the list they read a chunk or
     * window into to exactly that size. A larger size is only an upper bound (e.g. {@code split(Integer.MAX_VALUE)}
     * on a 3-element source), so the list starts at this capacity and grows only for chunks that actually hold more
     * elements. Either way a default-factory chunk that ends up holding fewer elements than its capacity (the last
     * chunk, a short source, or a grown list) is trimmed before it is emitted, so no emitted list keeps spare capacity.
     */
    private static final int EXACT_PRESIZE_THRESHOLD = 1 << 16;

    /**
     * Constructs an IteratorStream from an Iterator.
     * Creates an unsorted stream with no close handlers.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorStream(final Iterator<? extends T> values) throws IllegalArgumentException {
        this(values, null);
    }

    /**
     * Constructs an IteratorStream from an Iterator with close handlers.
     * Creates an unsorted stream with no comparator that will execute the provided close handlers when closed.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorStream(final Iterator<? extends T> values, final Collection<LocalRunnable> closeHandlers) throws IllegalArgumentException {
        this(values, false, null, closeHandlers);
    }

    /**
     * Constructs an IteratorStream from an Iterator with sorting, comparator, and close handlers.
     * This is the primary constructor that all other constructors delegate to.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted according to the comparator, {@code false} otherwise
     * @param comparator the comparator used for ordering, may be {@code null} for natural ordering
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    IteratorStream(final Iterator<? extends T> values, final boolean sorted, final Comparator<? super T> comparator,
            final Collection<LocalRunnable> closeHandlers) throws IllegalArgumentException {
        super(sorted, comparator, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = ObjIteratorEx.of((Iterator<T>) values);
    }

    /**
     * Constructs an IteratorStream over the elements of another {@code Stream}.
     * The source stream's iterator is adopted, and the source stream's own close handlers are
     * merged with the specified ones, so closing this stream also closes the source stream.
     *
     * @param stream the source stream to iterate over; a {@code null} stream is treated as empty
     * @param sorted {@code true} if the elements are already sorted according to the comparator, {@code false} otherwise
     * @param comparator the comparator used for ordering, may be {@code null} for natural ordering
     * @param closeHandlers additional close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalStateException if {@code stream} is already closed
     */
    IteratorStream(final Stream<T> stream, final boolean sorted, final Comparator<? super T> comparator, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException {
        super(sorted, comparator, mergeCloseHandlers(closeHandlers, stream));

        try {
            elements = iterate(stream);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    /**
     * Returns a stream consisting of the elements of this stream that match the given predicate.
     *
     * <p>This is a stateless intermediate operation. The sorted state and comparator of this
     * stream are preserved in the returned stream.
     *
     * @param predicate the predicate to apply to each element
     * @return a new stream containing only the elements that match the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> filter(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    /**
     * Returns a stream consisting of the elements from this stream, taking elements
     * as long as the given predicate returns {@code true}. Once the predicate returns
     * {@code false} for an element, no further elements are included.
     *
     * <p>This is a short-circuit stateful intermediate operation. The sorted state and
     * comparator of this stream are preserved in the returned stream.
     *
     * @param predicate the predicate to apply to each element to decide whether to include it
     * @return a new stream containing the longest prefix of elements matching the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> takeWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private Stream<T> filterByPredicate(final Predicate<? super T> predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class Selection extends ObjIteratorEx<T> {
            private Predicate<T> predicate;
            private final boolean stopOnMismatch;
            private byte state;
            private T next;

            @SuppressWarnings("unchecked")
            Selection(final Predicate<? super T> test, final boolean stop) {
                // The test only receives values of T.
                predicate = (Predicate<T>) test;
                stopOnMismatch = stop;
                if (elements instanceof Selection previous && previous.state >= GROUP_READY && previous.state <= UNBUFFERED
                        && directlyFollows(previous.owner())) {
                    state = (byte) Math.max(GROUP_READY, previous.state - 1);
                }
            }

            private IteratorStream<T> owner() {
                return IteratorStream.this;
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return this;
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
                        final T candidate = elements.next();
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        // A failed test ends takeWhile. Only filter scans for a later match.
                        if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorStream.this.isClosed())) {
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
            public T next() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = state == BUFFERED ? UNBUFFERED : GROUP_READY;
                final T result = next;
                next = null;
                return result;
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
                next = null;
                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (elements.hasNext() && predicate.test(elements.next())) {
                            result++;
                        }
                    } else {
                        int skipped = 0;
                        while (elements.hasNext()) {
                            if (predicate.test(elements.next())) {
                                result++;
                                skipped = 0;
                            } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorStream.this.isClosed()) {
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
            public List<T> toList() {
                if (state <= GROUP_READY) {
                    return super.toList();
                }

                checkSelection(state == SELECTING);
                final List<T> result = new ArrayList<>();
                if (state == EXHAUSTED) {
                    return result;
                }

                if (state == BUFFERED) {
                    result.add(next);
                    next = null;
                }

                state = SELECTING;
                try {
                    int skipped = 0;
                    while (elements.hasNext()) {
                        final T candidate = elements.next();
                        if (predicate.test(candidate)) {
                            result.add(candidate);
                            skipped = 0;
                        } else if (stopOnMismatch || ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && IteratorStream.this.isClosed())) {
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
            final class Group extends PredicateBlock<Selection> implements Predicate<T> {
                private final Predicate<T> last = predicate;

                @SuppressWarnings("unchecked")
                Group() {
                    super(Selection.this, stage -> stage.state < UNBUFFERED ? (Selection) stage.owner().elements : null);
                }

                @Override
                public boolean test(final T candidate) {
                    return last.test(candidate);
                }
            }

            private boolean selectGroup() {
                if (!(predicate instanceof Group)) {
                    predicate = new Group();
                }

                state = SELECTING;
                final Group block = (Group) predicate;
                final ObjIteratorEx<T> input = block.get(0).owner().elements;
                try {
                    scan: while (input.hasNext()) {
                        final T candidate = input.next();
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

        return newStream(new Selection(predicate, stopOnMismatch), isSorted(), comparator());
    }

    /**
     * Returns a stream that skips elements from the start of this stream as long as the given
     * predicate returns {@code true}, and then includes all remaining elements.
     *
     * <p>This is a stateful intermediate operation. The sorted state and comparator of this
     * stream are preserved in the returned stream.
     *
     * @param predicate the predicate applied to leading elements to decide how many to skip
     * @return a new stream that drops the longest prefix of elements matching the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> dropWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends ObjIteratorEx<T> implements PrefixPosition {
            private boolean hasNext = false;
            private T next = null;
            private Predicate<? super T> prefix;
            private boolean selecting;
            private boolean exhausted;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final Predicate<? super T> prefix) {
                this.prefix = prefix;
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return exhausted ? null : elements;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && !exhausted) {
                    checkSelection(selecting);
                    selecting = true;
                    try {
                        if (prefix != null) {
                            int fruitless = 0;

                            while (elements.hasNext()) {
                                final T candidate = elements.next();

                                if (!prefix.test(candidate)) {
                                    next = candidate;
                                    hasNext = true;
                                    break;
                                }

                                // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed -
                                // a reader thread of a downstream buffered() or parallel stage runs this scan, where
                                // nothing else stops it.
                                if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorStream.this.isClosed()) {
                                    break;
                                }
                            }
                            prefix = null;
                        } else if (elements.hasNext()) {
                            next = elements.next();
                            hasNext = true;
                        }

                        exhausted = !hasNext;
                    } finally {
                        selecting = false;
                    }
                }

                return hasNext;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = next;
                next = null;
                hasNext = false;
                return result;
            }

            @Override
            long remainingForCount() {
                if (prefix != null || exhausted) {
                    return exhausted ? 0 : -1;
                }

                final long remaining = elements.remainingForCount();
                return hasNext && remaining >= 0 && remaining < Long.MAX_VALUE ? remaining + 1 : remaining;
            }

            @Override
            ObjIteratorEx<?> seekSource(final boolean reserveLast) {
                return prefix == null && !hasNext && !exhausted ? elements : this;
            }

            @Override
            public ObjIteratorEx<?> unboundedInput() {
                return prefix == null && !exhausted && !selecting ? elements : null;
            }

            @Override
            public BigInteger wideSize(final boolean reserveLast) {
                if (prefix != null || exhausted || selecting) {
                    return null;
                }
                final BigInteger size = positionSize(elements, reserveLast);
                return hasNext && size != null ? size.add(BigInteger.ONE) : size;
            }

            @Override
            public void advanceKnown(final BigInteger count, final boolean reserveLast) {
                if (count.signum() > 0) {
                    // The first nonmatching value is already outside the source cursor.
                    final BigInteger distance = hasNext ? count.subtract(BigInteger.ONE) : count;
                    if (distance.signum() > 0) {
                        advancePosition(elements, distance, reserveLast);
                    }
                    next = null;
                    hasNext = false;
                }
            }

            @Override
            BigInteger wideRemainingForCount() {
                if (!hasNext()) {
                    return null;
                }
                return countWithBufferedValue(elements);
            }

            @Override
            long skipBufferedResults(final long limit) {
                return skipPosition(this, limit, false);
            }

            @Override
            long skipBeforeLast(final long limit) {
                return skipPosition(this, limit, true);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return exhausted || (prefix == null && elements.remainingForCount() >= 0 && elements.supportsFailureAtomicAdvance());
            }

            @Override
            public void advance(final long n) {
                advanceReportingEnd(n);
            }

            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || exhausted) {
                    return n > 0;
                }
                if (!supportsFailureAtomicAdvance()) {
                    return walkReportingEnd(n);
                }

                // Keep the first nonmatching value available until the entire seek succeeds.
                final long distance = hasNext ? n - 1 : n;
                final boolean shortRead = distance > elements.remainingForCount();
                if (distance > 0) {
                    elements.advance(distance);
                }
                next = null;
                hasNext = false;
                exhausted = shortRead;
                return shortRead;
            }

            // Keep step() resumable when the predicate or an upstream read fails during a gap.
            @Override
            void advanceResumably(final long n, final long[] left) {
                super.advanceResumably(n, left);
            }

            @Override
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                if (!hasNext()) {
                    return 0;
                }

                // A final mapper can hide a countable run. Use its source only for the size
                // check and drain through the mapper so it still sees the last value.
                final ObjIteratorEx<?> source = beforeLastSource(elements);
                if (source.remainingForCount() < 0 && !source.canCountWideCycle() && source.knownSizeForCount() == null) {
                    // A custom count() may omit callbacks that the original walk invokes.
                    final long total = count();
                    return total <= skipped ? 0 : Math.min(cap, total - skipped);
                }

                next = null;
                hasNext = false;
                exhausted = true;
                return skipped > 0 ? elements.countForTerminal(skipped - 1, cap) : addCount(elements.countForTerminal(0, cap), 1, cap);
            }
        }

        return newStream(new DropWhileIterator(predicate), isSorted(), comparator());
    }

    static ObjIteratorEx<?> transformInput(ObjIteratorEx<?> input) {
        while (input instanceof Transform<?, ?> earlier) {
            input = earlier.prefix;
        }

        return input;
    }

    // The previous range join has already supplied a row. Apply only the intervening
    // map and onEach stages, preserving their types and balanced traversal.
    @SuppressWarnings("unchecked")
    static <T> T transformValue(final ObjIteratorEx<T> input, final Object value) {
        return (T) (input instanceof Transform<?, ?> chain ? chain.applyAll(value) : value);
    }

    // The previous link keeps every intermediate cursor usable. The prefix skips a
    // whole block of map and onEach stages. Combining two equal blocks with the
    // new stage keeps both the number of blocks and their call depth logarithmic.
    private abstract static class Transform<T, R> extends ObjIteratorEx<R> implements MappingCursor {
        private final ObjIteratorEx<T> previous;
        private final ObjIteratorEx<?> prefix;

        Transform(final ObjIteratorEx<T> previous) {
            this.previous = previous;

            if (previous instanceof Transform<?, ?> right && right.prefix instanceof Transform<?, ?> left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        @Override
        public final ObjIteratorEx<?> selectedInput() {
            return prefix;
        }

        @Override
        final Iterator<?> inputForProbe() {
            return prefix;
        }

        private static boolean sameHeight(Transform<?, ?> left, Transform<?, ?> right) {
            while (left.previous != left.prefix && right.previous != right.prefix) {
                left = (Transform<?, ?>) left.previous;
                right = (Transform<?, ?>) right.previous;
            }

            return left.previous == left.prefix && right.previous == right.prefix;
        }

        @Override
        public final boolean hasNext() {
            final ObjIteratorEx<?> input = transformInput(prefix);
            return isLazyInput(input) ? MappingCursor.hasNextThroughMaps(input) : input.hasNext();
        }

        @Override
        public final R next() {
            return applyBlock(isLazyInput(prefix) ? readSelected(prefix) : prefix.next());
        }

        private static Object readSelected(final ObjIteratorEx<?> prefix) {
            final Iterator<?> input = LazyCursor.unwrap(prefix, true);
            if (!(input instanceof Transform<?, ?>) || !MappingCursor.hasLazyInput(input)) {
                return input.next();
            }
            final ArrayDeque<MappingCursor> pending = new ArrayDeque<>();
            Object value = MappingCursor.through(input, Transform.class, pending).next();
            while (!pending.isEmpty()) {
                value = ((Transform<?, ?>) pending.pop()).applyBlock(value);
            }
            return value;
        }

        private R applyAll(final Object value) {
            return applyBlock(prefix instanceof Transform<?, ?> earlier ? earlier.applyAll(value) : value);
        }

        // Each mapper receives its immediate predecessor's output, even when a block changes types.
        @SuppressWarnings("unchecked")
        private R applyBlock(final Object value) {
            if (previous != prefix) {
                final Transform<?, ?> right = (Transform<?, ?>) previous;
                final Transform<?, ?> left = (Transform<?, ?>) right.prefix;
                return apply((T) right.applyBlock(left.applyBlock(value)));
            }

            return apply((T) value);
        }

        @Override
        final Iterator<?> inputForTailCount() {
            return this;
        }

        abstract R apply(T value);
    }

    /**
     * Returns a stream consisting of the results of applying the given mapper function
     * to the elements of this stream.
     *
     * <p>This is a stateless intermediate operation. The resulting stream is not marked as sorted.
     *
     * @param <R> the type of elements produced by the mapper
     * @param mapper the function to apply to each element
     * @return a new stream consisting of mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> map(final Function<? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new Transform<T, R>(elements) {
            @Override
            R apply(final T value) {
                return mapper.apply(value);
            }
        }, false, null);
    }

    // A read in progress can finish with its private window or group. Detach the cursor
    // on close so an idle stream releases overlaps, boundaries and failed accumulations.
    private static class DetachableIterator<R> extends ObjIteratorEx<R> implements LocalRunnable {
        private ObjIteratorEx<R> delegate;

        DetachableIterator(final ObjIteratorEx<R> delegate) {
            this.delegate = delegate;
        }

        final ObjIteratorEx<R> active() {
            final ObjIteratorEx<R> current = delegate;
            return current == null ? ObjIteratorEx.empty() : current;
        }

        // A probe can read ahead into a group or window. Reject a recursive source,
        // predicate or accumulator before it can take an element from the partial result.
        // Mappers and finishers release the guard after committing the window.
        private static <R> WindowIterator<R> beginRead(final ObjIteratorEx<R> current) {
            if (current instanceof WindowIterator<R> window) {
                checkSelection(window.reading);
                window.reading = true;
                return window;
            }
            return null;
        }

        @Override
        public boolean hasNext() {
            final ObjIteratorEx<R> current = delegate;
            if (current == null) {
                return false;
            }

            final WindowIterator<R> window = beginRead(current);
            try {
                if (current.hasNext()) {
                    return delegate != null;
                }
                delegate = null;
                return false;
            } finally {
                if (window != null) {
                    window.reading = false;
                }
            }
        }

        @Override
        public R next() {
            final ObjIteratorEx<R> current = delegate;
            if (current == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final WindowIterator<R> window = beginRead(current);
            try {
                return current.next();
            } finally {
                if (window != null) {
                    window.reading = false;
                }
            }
        }

        @Override
        public void closeResource() {
            final ObjIteratorEx<R> current = delegate;
            delegate = null;
            if (current != null) {
                current.closeResource();
            }
        }

        @Override
        public void run() {
            closeResource();
        }
    }

    private abstract static class WindowIterator<R> extends ObjIteratorEx<R> {
        boolean reading;
    }

    // Only a known callback-free remainder with a failure-atomic seek can skip
    // the gap in one operation. A failed seek leaves the full distance pending.
    final boolean seekWindowGap(final int gap) {
        if (elements.remainingForCount() >= 0 && elements.supportsFailureAtomicAdvance()) {
            elements.advance(gap);
            return true;
        }
        return false;
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 2;

        final ObjIteratorEx<R> window = new WindowIterator<>() { //NOSONAR
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;

            private T prev = none;
            // deep review 2026-11-30 G15: as Seq.slidingMap, a source failure on the second element of a window (without
            // ignoreNotPaired) no longer drops the first one, which made a retried next() return a shifted window. The
            // first element is stored here only by a catch block of next(), i.e. only when that read has failed; the
            // retry is nextAfterFailedRead(). The normal path keeps the code it had and only tests this field.
            private T bufA = none;
            private int remainingGap = 0;
            // A worker skipping a long gap polls the volatile flag. The hot hasNext() path checks plain
            // mirrors, so cancellation from another thread there is best effort. The reader owns the buffers
            // and can finish an in-flight window even when closeResource() runs concurrently.
            private volatile boolean closed = false;
            // deep review 2026-11-30 (round 14, H4): also set, with slow, once the source has reported its end, as the
            // exhausted latch of Seq.slidingMap: no window can follow then, so hasNext() reports the end from then on
            // through the slow block, as after close(), without asking the source again. It asked again after every end,
            // so a source that reports its end once and then delivers more got windows that are not windows of the source
            // (slidingMap(1, false, ..) went on after (0, null)), with ignoreNotPaired an element read after the end could
            // start a window (a triple came out as (1, 0, 2)), and hasNext() could return true for a next() that then
            // threw NoSuchElementException. No field was added: a separate latch tested in hasNext() measured up to
            // 1.3-1.5x slower (round 10, P17). The two fields are written in place on every path where the source has
            // just answered false: with a small helper method called there (not inlined by C2 at such a rarely taken
            // call site, which stays a call inside the loop of the terminal operation) slidingMap(1, false, ..).count()
            // measured 1.4x slower and slidingMap(6, false, TriFunction).count() 2.5x slower in a JVM running only that.
            private boolean closedMirror = false;
            // True at least while the stream is closed, bufA holds an element or remainingGap > 0, i.e. whenever
            // hasNext() has more to do than to ask the source. Set by closeResource() and by next() where it stores
            // bufA or remainingGap, cleared by hasNext() only. The common path of hasNext() so tests one plain field
            // before it asks the source and the same one after (before round 3: bufA and remainingGap). A separate test
            // of closedMirror in front of those two cost every form of slidingMap(1, ..) 3-9%; with this flag the forms
            // measure between 8% faster and 2% slower than the unchecked code, except the pair form with
            // ignoreNotPaired (about 8% slower). A stream with a gap passes the slow block once per window (1-3% for
            // increment 6, nothing measurable for increment 3000). Round 14 (H4): also set at the end of the source.
            private boolean slow = false;

            @Override
            public void closeResource() {
                closedMirror = true;
                slow = true;
                closed = true;
            }

            /**
             * Skips a gap of more than {@code GAP_CLOSED_CHECK_INTERVAL} elements down to at most that many, in chunks of
             * that size, reading {@code closed} once per chunk. Kept out of {@code hasNext()}, whose own skip loop (for the
             * rest, and for every shorter gap) is the plain one. A source failure leaves the unfinished rest of the gap for
             * the next call.
             *
             * @return {@code false} if the stream was closed while the gap was being skipped, or if the source has ended
             *         inside the gap (round 14, H5: recorded, so that it is not asked again)
             */
            private boolean skipLongGap() {
                if (seekWindowGap(remainingGap)) {
                    remainingGap = 0;
                    return !closed;
                }

                do {
                    final int stop = remainingGap - GAP_CLOSED_CHECK_INTERVAL;

                    while (remainingGap > stop && elements.hasNext()) {
                        elements.next();
                        remainingGap--;
                    }

                    if (remainingGap > stop) {
                        remainingGap = 0; // the source has ended (round 14, H5: recorded as in hasNext())
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (closed) {
                        return false;
                    }
                } while (remainingGap > GAP_CLOSED_CHECK_INTERVAL);

                return true;
            }

            @Override
            public boolean hasNext() {
                if (slow) {
                    // The stream has been closed or the source has ended, a failed next() has kept elements for its
                    // retry, or the gap after the last window has not been skipped yet.
                    if (closedMirror) {
                        prev = none;
                        bufA = none;
                        return false;
                    }

                    if (bufA != none) {
                        return true;
                    }

                    if (remainingGap > 0) {
                        if (remainingGap > GAP_CLOSED_CHECK_INTERVAL && !skipLongGap()) {
                            return false;
                        }

                        while (remainingGap > 0 && elements.hasNext()) {
                            elements.next();
                            remainingGap--;
                        }

                        // deep review 2026-11-30 (round 14, H5): a gap that ran into the end of the source ends the
                        // iteration (the source used to be asked once more below).
                        if (remainingGap > 0) {
                            remainingGap = 0;
                            closedMirror = true;
                            slow = true;
                            return false;
                        }
                    }

                    // Nothing is pending any more. closedMirror is read after the write, so that a close() from another
                    // thread between the test above and this write is not lost.
                    slow = false;

                    if (closedMirror) {
                        slow = true;
                        return false;
                    }
                }

                if (ignoreNotPaired && prev == none && !readAhead()) {
                    return false;
                }

                // slow is tested again after elements.hasNext(): an upstream callback may close the stream there, and on
                // this path nothing but a close can have set it.
                if (elements.hasNext()) {
                    return !slow; // || (!ignoreNotPaired && prev != none);
                }

                closedMirror = true; // the source has ended (round 14, H4): see closedMirror
                slow = true;
                return false;
            }

            /**
             * Reads the first element of the next window ahead if the source has one ({@code ignoreNotPaired} only). Kept
             * out of {@code hasNext()}: with the close test in line there, {@code slidingMap(1, true, ..)} measured about
             * 11% slower than the unchecked code instead of about 8%.
             *
             * @return {@code false} if the stream was closed during the source's {@code hasNext()} (nothing is read then) or
             *         {@code next()}, or if the source has ended (round 14, H4: recorded, and the source is not asked a second time);
             *         {@code true} otherwise
             */
            private boolean readAhead() {
                if (elements.hasNext()) {
                    if (slow) {
                        return false;
                    }

                    prev = elements.next();
                    return !slow; // next() can close the pipeline before the final probe.
                }

                closedMirror = true; // the source has ended (round 14, H4): see closedMirror
                slow = true;
                return false;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Read the required elements first (the already-pulled ones stay in prev, or go to bufA when a read
                // fails), then commit cursor/gap state before invoking mapper, so a throwing upstream read or mapper
                // cannot corrupt subsequent windows on retry.
                if (ignoreNotPaired) {
                    return nextIgnoringNotPaired();
                } else if (bufA != none) {
                    return nextAfterFailedRead();
                } else if (increment == 1) {
                    final T first = prev == none ? elements.next() : prev;
                    final T second;

                    // round 14 (H4): a missing second element ends the iteration (closedMirror and slow), here and
                    // below.
                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        } else {
                            second = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        throw e;
                    }

                    prev = second;

                    reading = false;
                    return mapper.apply(first, second == none ? null : second);
                } else {
                    final T first = elements.next();
                    final T second;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        } else {
                            second = null;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        throw e;
                    }

                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }

                    reading = false;
                    return mapper.apply(first, second);
                }
            }

            /**
             * The window of {@code next()} with {@code ignoreNotPaired}: {@code hasNext()} has read its first element
             * into {@code prev} and seen the second one.
             */
            // deep review 2026-11-30 (round 14, H4): kept out of next(), so that next() stays within 325 bytes of bytecode
            // (C2's FreqInlineSize) with the end latches written in place; above that it is no longer inlined into the
            // loop of the terminal operation (at 326 bytes slidingMap(1, false, ..).count() measured 1.9x slower).
            private R nextIgnoringNotPaired() {
                final T first = prev;
                final T second = elements.next();

                if (increment == 1) {
                    prev = second;
                } else {
                    prev = none;
                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }
                }

                reading = false;
                return mapper.apply(first, second);
            }

            /**
             * The retry of a {@code next()} whose read of the second element failed: the first element of the window
             * is in {@code bufA} (and stays there if the read fails again).
             */
            private R nextAfterFailedRead() {
                final T second;

                if (elements.hasNext()) {
                    second = elements.next();
                } else {
                    second = none;
                    closedMirror = true; // round 14 (H4), as in next()
                    slow = true;
                }

                final T first = bufA;
                bufA = none;

                if (increment == 1) {
                    prev = second;
                } else if (increment > windowSize) {
                    remainingGap = increment - windowSize;
                    slow = true;
                }

                reading = false;
                return mapper.apply(first, second == none ? null : second);
            }
        };

        final DetachableIterator<R> iter = new DetachableIterator<>(window);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 3;

        final ObjIteratorEx<R> window = new WindowIterator<>() { //NOSONAR
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;
            private T prev = none;
            private T prevPrev = none;
            // deep review 2026-11-30 G15: as Seq.slidingMap, a source failure part-way through a window (without
            // ignoreNotPaired) no longer drops the elements already pulled for it, which made a retried next() return a
            // shifted window. They are stored here only by a catch block of next(), i.e. only when a read has failed;
            // the retry is nextAfterFailedRead(). The normal path keeps the code it had and only tests bufA.
            private T bufA = none;
            private T bufB = none;
            private int remainingGap = 0;
            // All three set by closeResource(), which every sequential slidingMap(..) stream registers as a close handler.
            // deep review 2026-11-30 (round 3, after close): the iterator ends when the stream is closed; see the pair
            // form above for the contract, for why hasNext() reads plain copies of the volatile flag of the gap skip and
            // for the slow flag: true at least while the stream is closed, bufA holds an element or remainingGap > 0.
            // deep review 2026-11-30 (round 14, H4): closedMirror and slow are also set once the source has reported its
            // end, as in the pair form (and written in place for the same reason): hasNext() then reports the end without
            // asking the source again.
            private volatile boolean closed = false;
            private boolean closedMirror = false;
            private boolean slow = false;

            @Override
            public void closeResource() {
                closedMirror = true;
                slow = true;
                closed = true;
            }

            /**
             * Skips a gap of more than {@code GAP_CLOSED_CHECK_INTERVAL} elements down to at most that many, in chunks of
             * that size, reading {@code closed} once per chunk. Kept out of {@code hasNext()}, whose own skip loop (for the
             * rest, and for every shorter gap) is the plain one. A source failure leaves the unfinished rest of the gap for
             * the next call.
             *
             * @return {@code false} if the stream was closed while the gap was being skipped, or if the source has ended
             *         inside the gap (round 14, H5: recorded, so that it is not asked again)
             */
            private boolean skipLongGap() {
                if (seekWindowGap(remainingGap)) {
                    remainingGap = 0;
                    return !closed;
                }

                do {
                    final int stop = remainingGap - GAP_CLOSED_CHECK_INTERVAL;

                    while (remainingGap > stop && elements.hasNext()) {
                        elements.next();
                        remainingGap--;
                    }

                    if (remainingGap > stop) {
                        remainingGap = 0; // the source has ended (round 14, H5: recorded as in hasNext())
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (closed) {
                        return false;
                    }
                } while (remainingGap > GAP_CLOSED_CHECK_INTERVAL);

                return true;
            }

            @Override
            public boolean hasNext() {
                if (slow) {
                    // The stream has been closed or the source has ended, a failed next() has kept elements for its
                    // retry, or the gap after the last window has not been skipped yet.
                    if (closedMirror) {
                        prev = none;
                        prevPrev = none;
                        bufA = none;
                        bufB = none;
                        return false;
                    }

                    if (bufA != none) {
                        return true;
                    }

                    if (remainingGap > 0) {
                        if (remainingGap > GAP_CLOSED_CHECK_INTERVAL && !skipLongGap()) {
                            return false;
                        }

                        while (remainingGap > 0 && elements.hasNext()) {
                            elements.next();
                            remainingGap--;
                        }

                        // deep review 2026-11-30 (round 14, H5): a gap that ran into the end of the source ends the
                        // iteration (the source used to be asked once more below).
                        if (remainingGap > 0) {
                            remainingGap = 0;
                            closedMirror = true;
                            slow = true;
                            return false;
                        }
                    }

                    // Nothing is pending any more. closedMirror is read after the write, so that a close() from another
                    // thread between the test above and this write is not lost.
                    slow = false;

                    if (closedMirror) {
                        slow = true;
                        return false;
                    }
                }

                if (ignoreNotPaired && (prevPrev == none || prev == none) && !readAhead()) {
                    return false;
                }

                // slow is tested again after elements.hasNext(): an upstream callback may close the stream there, and on
                // this path nothing but a close can have set it.
                if (elements.hasNext()) {
                    return !slow; // || (!ignoreNotPaired && prev != none);
                }

                closedMirror = true; // the source has ended (round 14, H4): see the pair form
                slow = true;
                return false;
            }

            /**
             * Reads the first two elements of the next window ahead as far as the source has them
             * ({@code ignoreNotPaired} only). Kept out of {@code hasNext()}: see the pair form.
             *
             * @return {@code false} if the stream was closed during the source's {@code hasNext()} or {@code next()} (nothing
             *         more is read then), or if the source has ended (round 14, H4: recorded, and the source is not asked again;
             *         it was asked up to three times, and an element it delivered after the end could start the window);
             *         {@code true} otherwise
             */
            private boolean readAhead() {
                if (prevPrev == none) {
                    if (!elements.hasNext()) {
                        closedMirror = true; // the source has ended (round 14, H4): see the pair form
                        slow = true;
                        return false;
                    }

                    if (slow) {
                        return false;
                    }

                    prevPrev = elements.next();
                    if (slow) {
                        return false;
                    }
                }

                if (prev == none) {
                    if (!elements.hasNext()) {
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (slow) {
                        return false;
                    }

                    prev = elements.next();
                }

                return !slow;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (ignoreNotPaired) {
                    final T first = prevPrev;
                    final T second = prev;
                    final T third = elements.next();

                    if (increment == 1) {
                        prevPrev = second;
                        prev = third;
                    } else if (increment == 2) {
                        prevPrev = third;
                        prev = none;
                    } else {
                        prevPrev = none;
                        prev = none;
                        if (increment > windowSize) {
                            remainingGap = increment - windowSize;
                            slow = true;
                        }
                    }

                    reading = false;
                    return mapper.apply(first, second, third);
                } else if (bufA != none) {
                    return nextAfterFailedRead();
                } else if (increment == 1) {
                    // In the three branches below the third element is asked for only when there is a second one: a
                    // missing second element means that the source has just reported its end.
                    final T first;
                    T second;

                    if (prevPrev == none) {
                        first = elements.next();
                        second = none;
                    } else {
                        first = prevPrev;
                        second = prev;
                    }

                    final T third;

                    // round 14 (H4): a missing element ends the iteration (closedMirror and slow), here and below.
                    try {
                        if (second == none && elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    prevPrev = second;
                    prev = third;

                    reading = false;
                    return mapper.apply(first, second == none ? null : second, third == none ? null : third);
                } else if (increment == 2) {
                    final T first = prev == none ? elements.next() : prev;
                    T second = none;
                    final T third;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    prev = third;

                    reading = false;
                    return mapper.apply(first, second == none ? null : second, third == none ? null : third);
                } else {
                    final T first = elements.next();
                    T second = none;
                    final T third;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = null;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }

                    reading = false;
                    return mapper.apply(first, second == none ? null : second, third);
                }
            }

            /**
             * The retry of a {@code next()} in which a read failed: the first element of the window is in {@code bufA},
             * the second one in {@code bufB} if it had been read. What is read here is kept as well if a read fails again.
             */
            private R nextAfterFailedRead() {
                T second = bufB;

                if (second == none && elements.hasNext()) {
                    second = elements.next();
                    bufB = second;
                }

                final T third;

                if (second != none && elements.hasNext()) {
                    third = elements.next();
                } else {
                    third = none;
                    closedMirror = true; // round 14 (H4), as in next()
                    slow = true;
                }
                final T first = bufA;
                bufA = none;
                bufB = none;

                if (increment == 1) {
                    prevPrev = second;
                    prev = third;
                } else if (increment == 2) {
                    prev = third;
                } else if (increment > windowSize) {
                    remainingGap = increment - windowSize;
                    slow = true;
                }

                reading = false;
                return mapper.apply(first, second == none ? null : second, third == none ? null : third);
            }
        };

        final DetachableIterator<R> iter = new DetachableIterator<>(window);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    // A delegated skipLast or takeLast count may cross skip and mapFirst. The mapper can close the tail
    // before we reach an otherwise callback-free remainder. Forward the existing cursor so
    // that cancellation preserves the unread suffix without allocating a callback per count.
    private abstract static class TailCountCursor<R> extends ObjIteratorEx<R> implements SelectedInput, RetainedCycleCursor {
        // A same-thread close is immediately visible here. Long fills also poll closeRequested between batches.
        boolean closed;
        // Volatile copy of closed written last in closeResource(), polled once per TOP_CLOSED_CHECK_INTERVAL pulls
        // so cross-thread closes stop tail fills and tail counts promptly.
        volatile boolean closeRequested;
        boolean selecting;
        boolean retained;

        @Override
        public void markRetained() {
            retained = true;
        }

        // A size or capability check can call the fallback supplier. While it runs, a nested
        // read would see a temporary empty input and could commit that as the entire tail.
        final boolean probe(final ObjIteratorEx<?> source, final java.util.function.Predicate<ObjIteratorEx<?>> capability) {
            checkSelection(selecting);
            selecting = true;
            try {
                return capability.test(source);
            } finally {
                selecting = false;
            }
        }

        // Walk a plain or transforming input while observing same-thread and concurrent close,
        // applying any deferred skip (including wideSkip > Long.MAX_VALUE) and cap.
        final long countTailInput(final Iterator<?> input, final long skipped, final BigInteger wideSkip, final long cap) {
            return countTailInput(input, skipped, wideSkip, cap, false);
        }

        final long countTailInput(final Iterator<?> input, long skipped, BigInteger wideSkip, final long cap, final boolean recheck) {
            long count = 0;
            int batch = recheck ? 1 : TOP_CLOSED_CHECK_INTERVAL;
            while (!closeRequested) {
                int remaining = batch;
                while (remaining > 0 && input.hasNext()) {
                    if (closed) {
                        return 0;
                    }
                    input.next();
                    if (closed) {
                        return 0;
                    }
                    if (wideSkip != null) {
                        wideSkip = wideSkip.subtract(BigInteger.ONE);
                        if (wideSkip.bitLength() < Long.SIZE) {
                            skipped = wideSkip.longValue();
                            wideSkip = null;
                        }
                    } else if (skipped > 0) {
                        skipped--;
                    } else if (count < cap) {
                        count++;
                    } else if (cap == Long.MAX_VALUE) {
                        count = Math.incrementExact(count);
                    }
                    remaining--;
                }
                if (remaining > 0) {
                    return closed ? 0 : count;
                }

                // A cycle can switch to arithmetic counting once the first round has been read.
                // Keep the cancellation checks until then, even through a step or a boundary mapper.
                if (recheck && !closeRequested && input instanceof ObjIteratorEx<?> source) {
                    if (source.traversalForSplit(true) == SplitTraversal.CYCLE || source instanceof BoundaryCursor<?> && source.preservesCallbacksOnCount()
                            || knownWindowCount(source)) {
                        return addCount(countWithTail(source, skipped, cap, this, wideSkip), count, cap);
                    }
                    if (source instanceof ConcatenatedIterator<?> && wideSkip == null) {
                        // A newly opened iterable may contain a run of identical values.
                        final long run = source.skipBufferedResults(Long.MAX_VALUE);
                        final long prefix = Math.min(skipped, run);
                        count = addCount(count, run - prefix, cap);
                        skipped -= prefix;
                    }
                    batch = Math.min(TOP_CLOSED_CHECK_INTERVAL, batch * 2);
                }
            }
            return 0;
        }
    }

    // Propagates the outermost LimitIterator's CycleWindow through nested limit/skip stages
    // so CycleWindow.needsReplay sees iteratorShared on intermediate streams as well.
    private interface WindowedCyclePrefix {
        long tryCountCyclePrefix(long skipped, long limit, CycleWindow window);
    }

    private static long tryCountPrefix(final ObjIteratorEx<?> input, final long skipped, final long limit, final CycleWindow window) {
        return input instanceof WindowedCyclePrefix prefix ? prefix.tryCountCyclePrefix(skipped, limit, window) : input.tryCountCyclePrefix(skipped, limit);
    }

    // Follow object and primitive cursor links without opening lazy suppliers.
    // A bounded prefix count must preserve the position of any exposed cycle or tail.
    static void markCycleRetained(Iterator<?> cursor) {
        Iterator<?> checkpoint = cursor;
        long steps = 0;
        boolean passedLimit = false;
        while (cursor != null) {
            if (cursor instanceof RetainedCycleCursor cycle && (!(cursor instanceof TailCountCursor<?>) || !passedLimit)) {
                // Only mark a TailCountCursor (skipLast) retained when exposed directly or behind
                // non-limiting stages (including skip), not behind a downstream limit view whose
                // full consumption may legitimately exhaust the tail; partial limit counts mark
                // upstream tails retained on demand when bound < remaining.
                cycle.markRetained();
            } else if (cursor instanceof ObjIteratorEx<?> objIter && objIter.supportsRetainedCursor()) {
                // Propagate retention across cross-package bridges such as Seq.StreamSource.
                objIter.markRetained();
            }
            if (cursor instanceof BoundCursor bound) {
                if (cursor instanceof LimitCursor) {
                    passedLimit = true;
                }
                if (bound.parent() instanceof IteratorStream<?> parentStream) {
                    parentStream.iteratorExposed = true;
                }
            }
            final Iterator<?> next;
            if (cursor instanceof SelectedInput link) {
                next = link.selectedInput();
            } else if (cursor instanceof ObjIteratorEx.IndexedIterator<?, ?> indexed) {
                next = indexed.input;
            } else {
                break;
            }
            if (next == cursor || next == checkpoint) {
                break;
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = next;
            }
            cursor = next;
        }
    }

    // Mark reachable upstream TailCountCursor (skipLast) stages retained when a retained LimitIterator
    // counts a strict prefix (bound < remaining), so SkipLastIterator advances only the logical count.
    private static void markTailRetained(Iterator<?> cursor) {
        Iterator<?> checkpoint = cursor;
        long steps = 0;
        while (cursor != null) {
            if (cursor instanceof TailCountCursor<?> tail) {
                tail.markRetained();
            }
            final Iterator<?> next;
            if (cursor instanceof SelectedInput link) {
                next = link.selectedInput();
            } else if (cursor instanceof ObjIteratorEx.IndexedIterator<?, ?> indexed) {
                next = indexed.input;
            } else {
                break;
            }
            if (next == cursor || next == checkpoint) {
                break;
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = next;
            }
            cursor = next;
        }
    }

    // Opening a supplier is internal traversal. Keep external sharing visible
    // on supplied cycles and hooks. Keep the ordinary sharing flag on the
    // skip-limit pattern that can be regrouped by a later limit.
    static <T> ObjIteratorEx<T> suppliedInput(final Stream<T> source) {
        if (source instanceof IteratorStream<T> stream && (stream.elements instanceof RetainedCycleCursor || stream.elements.supportsRetainedCursor()
                || stream.elements instanceof FirstCountCursor<?> && !(stream.elements instanceof SkipCursor skip && skip.input() instanceof LimitCursor))) {
            source.assertNotClosed();
            return stream.elements;
        }
        return source.iteratorEx();
    }

    // A terminal limit must stop at its boundary even if the period is larger than
    // an array. Resolve the chosen source before notifying a first-element hook.
    private static boolean largeWindow(ObjIteratorEx<?> input, final long limit) {
        long available = SCAN_CLOSED_CHECK_INTERVAL - limit;
        while (available >= 0 && input instanceof SkipCursor skip && skip.pending() > 0) {
            available -= skip.pending();
            input = (ObjIteratorEx<?>) skip.input();
        }
        return available < 0;
    }

    // A supplier may choose another lazy cursor, including an earlier one in
    // the same chain. Check identity while resolving without revisiting a factory.
    static ObjIteratorEx<?> selectedCountInput(final ObjIteratorEx<?> input) {
        return resolveCountInput(input, ObjIteratorEx::cycleCountInput);
    }

    static WidePosition widePosition(final ObjIteratorEx<?> input) {
        return beforeLastSource(input).wideSeekPosition();
    }

    // Only already applied prefixes are transparent to a seek. An onLast
    // callback still needs the final value and may not be bypassed here.
    static ObjIteratorEx<?> positionInput(final ObjIteratorEx<?> input) {
        return resolveCountInput(input, it -> it.seekSource(false));
    }

    // Probe through limits only to recognize a callback-free JDK list. All reads
    // and counts still go through the outer cursor so its bounds remain in force.
    static boolean hasPlainListSource(final ObjIteratorEx<?> input) {
        return resolveCountInput(input, it -> it instanceof LimitCursor limit ? (ObjIteratorEx<?>) limit.input() : it.seekSource(false)).isPlainListCursor();
    }

    /**
     * Tests whether a bounded operation can jump any finite distance through a selected cycle.
     * Walk only transparent or already prepared inputs. The ordinary first pass must still run
     * suppliers, build the period and deliver callbacks before replay becomes available.
     *
     * @param input the cursor serving a bounded operation
     * @return whether the current run can be replayed indefinitely without callbacks
     */
    static boolean canSeekUnbounded(final ObjIteratorEx<?> input) {
        final ObjIteratorEx<?> source = resolveCountInput(input, current -> {
            final ObjIteratorEx<?> next = current.seekSource(true);
            if (next != current) {
                return next;
            }
            if (current.wideSeekPosition() instanceof PrefixPosition prefix) {
                final ObjIteratorEx<?> nested = prefix.unboundedInput();
                if (nested != null) {
                    return nested;
                }
            }
            return current;
        });
        return source.wideSeekPosition() instanceof UnboundedCycle && source.supportsFailureAtomicAdvance() && source.remainingForCount() == UNBOUNDED_SIZE;
    }

    private static long skipPosition(final WidePosition position, final long limit, final boolean keepLast) {
        if (position == null || limit <= 0) {
            return 0;
        }

        BigInteger size = position.wideSize();
        PrefixPosition prefix = null;
        if (size == null && position instanceof PrefixPosition cursor) {
            // A last-value mapper allows an interior seek only. Leave the last
            // refill to next() so that the callback still sees its argument.
            prefix = cursor;
            size = cursor.wideSize(true);
        }
        if (size == null) {
            return 0;
        }

        final BigInteger available = keepLast || prefix != null ? size.subtract(BigInteger.ONE) : size;
        if (available.signum() <= 0) {
            return 0;
        }
        final BigInteger distance = available.min(BigInteger.valueOf(limit));
        if (prefix == null) {
            position.advanceWide(distance);
        } else {
            prefix.advanceKnown(distance, true);
        }
        return distance.longValue();
    }

    static ObjIteratorEx<?> beforeLastSource(final ObjIteratorEx<?> input) {
        return resolveCountInput(input, it -> it.seekSource(true));
    }

    // The lookahead is already outside the source. Its suffix may have fallen below
    // Long.MAX_VALUE, in which case the wide count returns null even for an exact size.
    private static BigInteger countWithBufferedValue(final ObjIteratorEx<?> source) {
        final BigInteger wide = selectedCountInput(source).wideRemainingForCount();
        final BigInteger rest = wide == null ? beforeLastSource(source).knownSizeForCount() : wide;
        return rest == null ? null : rest.add(BigInteger.ONE);
    }

    private static boolean knownWindowCount(final ObjIteratorEx<?> input) {
        // A skip or first-element hook may hide the window cursor until the first successful read.
        return beforeLastSource(input) instanceof WindowIterator<?> window && window.knownSizeForCount() != null;
    }

    private static boolean compactTailSource(final ObjIteratorEx<?> input) {
        final ObjIteratorEx<?> source = beforeLastSource(input);
        return source instanceof DirectSelection || source instanceof FiniteCycleIterator<?> && source.supportsFailureAtomicAdvance();
    }

    static boolean hasCycleForCount(final ObjIteratorEx<?> input) {
        final ObjIteratorEx<?> source = resolveCountInput(input, it -> it instanceof FirstCountCursor<?> first ? first.input() : it.cycleCountInput());
        return source instanceof FiniteCycleIterator<?> || source instanceof BoxedSeries<?> || source.canCountWideCycle();
    }

    private static ObjIteratorEx<?> resolveCountInput(ObjIteratorEx<?> input, final UnaryOperator<ObjIteratorEx<?>> next) {
        ObjIteratorEx<?> checkpoint = input;
        long steps = 0;
        ObjIteratorEx<?> current;
        while ((current = next.apply(input)) != input) {
            if (current == checkpoint) {
                throw new IllegalStateException("Recursive cycle input");
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = current;
            }
            input = current;
        }
        return input;
    }

    private static long countLargeWindow(final ObjIteratorEx<?> input, final BigInteger skipped, final long limit, final CycleWindow window,
            final TailCountCursor<?> tail) {
        if (tail != null && tail.closed) {
            return 0;
        }
        final ObjIteratorEx<?> selected = selectedCountInput(input);
        if (selected == ObjIteratorEx.empty() || (tail != null && tail.closed)) {
            return 0;
        }
        if (selected instanceof FirstCountCursor<?> first) {
            return first.countWindow(skipped, limit, window, tail);
        }
        return selected.tryCountCycleRemainder(0, limit, skipped, window);
    }

    // A first-element hook can hide a compact period. Never unwrap a general
    // transformation, which can run a user callback on every row. Distinguish
    // inspecting the shape from counting, which still has to deliver the first row.
    static ObjIteratorEx<?> directPeriod(ObjIteratorEx<?> input, final boolean allowFirst) {
        ObjIteratorEx<?> checkpoint = input;
        int span = 1;
        int distance = 0;
        while (input != null && !(input instanceof DirectSelection)) {
            if (input instanceof SeriesOrder<?> order) {
                if (!allowFirst) {
                    order.load();
                }
                return order;
            }
            if (input instanceof FirstCountCursor<?> first && !(first instanceof SkipCursor)) {
                if (!allowFirst && first.firstPending()) {
                    return null;
                }
                input = first.input();
            } else {
                final ObjIteratorEx<?> next = input.cycleCountInput();
                if (next == input) {
                    return null;
                }
                input = next;
            }
            if (input == checkpoint) {
                throw new IllegalStateException("Recursive cycle input");
            }
            if (++distance == span) {
                checkpoint = input;
                distance = 0;
                span <<= 1;
            }
        }
        return input;
    }

    // A source callback must not claim the first value twice or consume the value awaiting
    // a lookahead. Release the guard before invoking a mapper, once that read is committed.
    private abstract static class BoundaryCursor<R> extends ObjIteratorEx<R> {
        boolean reading;

        final boolean probeSource(final Iterator<?> source) {
            checkSelection(reading);
            reading = true;
            try {
                return source.hasNext();
            } finally {
                reading = false;
            }
        }

        final <V> V readSource(final Iterator<? extends V> source) {
            checkSelection(reading);
            reading = true;
            try {
                return source.next();
            } finally {
                reading = false;
            }
        }
    }

    private abstract static class FirstCountCursor<R> extends BoundaryCursor<R> implements SelectedInput {
        @Override
        public final ObjIteratorEx<?> selectedInput() {
            return this instanceof SkipCursor skip && skip.exhausted() ? null : input();
        }

        @Override
        final ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return selectedInput();
        }

        @Override
        final ObjIteratorEx<?> seekSource(final boolean reserveLast) {
            return firstPending() || this instanceof SkipCursor skip && skip.pending() != 0 ? this : input();
        }

        @Override
        protected final long countForTerminal(final long skipped, final long cap) {
            return countForTail(skipped, cap, null, null);
        }

        abstract ObjIteratorEx<?> input();

        boolean firstPending() {
            return false;
        }

        abstract long countWindow(BigInteger skipped, long limit, CycleWindow window, TailCountCursor<?> tail);

        abstract long countForTail(long skipped, long cap, TailCountCursor<?> tail, BigInteger wideSkip);
    }

    // Consecutive skips or skips on each side of skipLast can exclude more than Long.MAX_VALUE elements.
    // In that case wideSkip replaces skipped. Keep it pending until the first callback
    // has had a chance to close the view, without forcing an advance through the replay cache.
    private static long countWithTail(ObjIteratorEx<?> input, long skipped, final long cap, final TailCountCursor<?> tail, BigInteger wideSkip) {
        if (tail != null || wideSkip != null) {
            if (tail != null && tail.closed) {
                return 0;
            }
            final ObjIteratorEx<?> selected = selectedCountInput(input);
            // Also unwrap lazy cursors (defer / appendIfEmpty) for tail counts when the selected input
            // is a FirstCountCursor, stopped empty cursor, or exposes inputForTailCount(), so tail
            // cancellation is never dropped across lazy wrappers.
            if (selected != input && (selected.canCountWideCycle() || (tail != null
                    && (selected instanceof FirstCountCursor<?> || selected == ObjIteratorEx.empty() || selected.inputForTailCount() != null)))) {
                input = selected;
            }
            if (tail != null && tail.closed) {
                return 0;
            }
            if (wideSkip != null) {
                if (wideSkip.bitLength() < Long.SIZE) {
                    skipped = wideSkip.longValue();
                    wideSkip = null;
                } else if (input.countFitsInLong()) {
                    skipped = Long.MAX_VALUE;
                    wideSkip = null;
                }
            }
            if (input instanceof FirstCountCursor<?> first) {
                return first.countForTail(skipped, cap, tail, wideSkip);
            }
            if (tail != null) {
                // Observe same-thread and concurrent close on plain/transforming/range-join inputs
                // reached after skip, mapFirst, or defer instead of falling into uninterruptible count().
                final Iterator<?> raw = input.inputForTailCount();
                if (raw != null) {
                    return tail.countTailInput(raw, skipped, wideSkip, cap);
                }
                if (input.traversalForSplit(true) == ObjIteratorEx.SplitTraversal.WALK) {
                    // A boxed or widened cycle may still have an exact first-period count.
                    // Give it the same chance to avoid caching as an object cycle.
                    final long result = input.tryCountWithoutCaching(skipped, cap, wideSkip);
                    if (result >= 0) {
                        return result;
                    }
                    return tail.countTailInput(input, skipped, wideSkip, cap, true);
                }
            }
            if (wideSkip != null) {
                final long result = input.tryCountCycleRemainder(0, cap, wideSkip);
                if (result >= 0) {
                    return result;
                }

                // Keep a full long for the final count. Only the excess needs a separate advance.
                final BigInteger max = BigInteger.valueOf(Long.MAX_VALUE);
                while (wideSkip.bitLength() >= Long.SIZE) {
                    final BigInteger step = wideSkip.subtract(max).min(max);
                    input.advance(step.longValue());
                    if (tail != null && tail.closed) {
                        return 0;
                    }
                    wideSkip = wideSkip.subtract(step);
                }
                skipped = wideSkip.longValue();
            }
        }
        return input.countForTerminal(skipped, cap);
    }

    @Override
    public Stream<T> mapFirst(final Function<? super T, ? extends T> mapperForFirst) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);

        final class MapFirstIterator extends FirstCountCursor<T> {
            private Function<? super T, ? extends T> mapper;
            private Nullable<T> buffered;

            // A local constructor keeps the mapper out of a permanent synthetic capture.
            MapFirstIterator(final Function<? super T, ? extends T> mapper) {
                this.mapper = mapper;
            }

            @Override
            public boolean hasNext() {
                if (buffered != null) {
                    return buffered.isPresent();
                }
                return mapper == null ? elements.hasNext() : probeSource(elements);
            }

            @Override
            public T next() throws NoSuchElementException {
                if (mapper != null) {
                    final T first = readSource(elements);
                    final Function<? super T, ? extends T> action = mapper;
                    mapper = null;
                    return action.apply(first);
                }
                if (buffered != null) {
                    final T result = buffered.get();
                    buffered = null;
                    return result;
                }
                return elements.next();
            }

            @Override
            long remainingForCount() {
                return firstPending() ? -1 : elements.remainingForCount();
            }

            @Override
            long skipBufferedResults(final long limit) {
                return firstPending() ? 0 : elements.skipBufferedResults(limit);
            }

            @Override
            BigInteger wideRemainingForCount() {
                if (mapper != null) {
                    final long size = elements.remainingForCount();
                    if (size >= 0 && size < Long.MAX_VALUE) {
                        return null;
                    }
                    // The callback can move a retained input. Measure the suffix afterwards, keeping
                    // the mapped value (even null) for a retry if the number of groups overflows.
                    if (hasNext()) {
                        buffered = Nullable.of(next());
                    } else {
                        mapper = null;
                        buffered = Nullable.empty();
                    }
                }
                if (buffered == null) {
                    return selectedCountInput(elements).wideRemainingForCount();
                }
                return buffered.isPresent() ? countWithBufferedValue(elements) : BigInteger.ZERO;
            }

            // deep review 2026-11-30 G15: once the first element is done, advance(..) is the upstream's own, so it is
            // failure-atomic exactly when that is (as Seq.mapFirst): skip(..) re-checks periodically and then skips the
            // rest with one advance() instead of walking it element by element.
            @Override
            boolean supportsFailureAtomicAdvance() {
                return !firstPending() && elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (firstPending()) {
                    if (hasNext()) {
                        next();
                        elements.advance(n - 1);
                    }
                } else {
                    elements.advance(n);
                }
            }

            // A split can discard the first batch before reading any window. Forward an end
            // observed after the first callback so the drain does not probe the source twice.
            @Override
            protected boolean advanceReportingEnd(long n) {
                if (n <= 0) {
                    return false;
                }
                if (firstPending()) {
                    if (!hasNext()) {
                        return true;
                    }
                    next();
                    if (--n == 0) {
                        return false;
                    }
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                return ObjIteratorEx.skipReportingEnd(elements, n, upstreamKind);
            }

            // A positional split can skip before the first value. Commit that value separately so a failure
            // later in the skip does not repeat the mapper or count the first value twice.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(long n, final long[] left) {
                if (n <= 0) {
                    return;
                }
                if (firstPending()) {
                    left[0] = n;
                    if (!hasNext()) {
                        left[0] = ObjIteratorEx.END_OF_SOURCE;
                        return;
                    }
                    next();
                    if (--n == 0) {
                        return;
                    }
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(elements, n, left);
                } else {
                    elements.advanceResumably(n, left);
                }
            }

            @Override
            public long count() {
                if (firstPending()) {
                    if (hasNext()) {
                        next();
                        // deep review 2026-11-30 G15: addExact (as Seq.mapFirst): a remaining count of Long.MAX_VALUE
                        // (cycled(..)) wrapped to Long.MIN_VALUE here, and a following skip(n).count() then returned 0.
                        return Math.addExact(elements.count(), 1);
                    }

                    return 0;
                }

                return elements.count();
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                if (!firstPending()) {
                    return elements.preservesCallbacksOnCount();
                }

                // Asking a cycle to prove its size can read the whole first round before the mapper
                // sees the first element. Only trust a buffered iterator or an already known size here.
                return elements instanceof ObjIteratorEx.BufferedIterator || elements.remainingForCount() >= 0 || elements.canCountWideCycle();
            }

            // deep review 2026-11-30 G15: a terminal count is passed on as a terminal count (skipLast then keeps only a
            // counter), and a skipped prefix is passed on too, so that cycled(..).mapFirst(..).skip(n).count() returns
            // a count that fits in a long, as it does without mapFirst. The mapper still runs exactly once.
            @Override
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            boolean canCountWideCycle() {
                return elements.canCountWideCycle();
            }

            @Override
            long countWindow(final BigInteger skipped, final long limit, final CycleWindow window, final TailCountCursor<?> tail) {
                if (!firstPending()) {
                    return countLargeWindow(elements, skipped, limit, window, tail);
                }
                if (!hasNext() || (tail != null && tail.closed)) {
                    return 0;
                }
                next();
                if (tail != null && tail.closed) {
                    return 0;
                }

                final int included = skipped.signum() == 0 ? 1 : 0;
                if (limit == included) {
                    return included;
                }
                final BigInteger rest = included == 0 ? skipped.subtract(BigInteger.ONE) : skipped;
                final long count = countLargeWindow(elements, rest, limit - included, window, tail);
                if (count >= 0) {
                    return included + count;
                }

                // The callback may have closed a lazy wrapper and invalidated
                // a size hint. Never add the fallback sentinel to a committed row.
                BigInteger pending = rest;
                long total = included;
                while (total < limit && (tail == null || !tail.closed) && elements.hasNext()) {
                    elements.next();
                    if (pending.signum() == 0) {
                        total++;
                    } else {
                        pending = pending.subtract(BigInteger.ONE);
                    }
                }
                return total;
            }

            @Override
            ObjIteratorEx<?> input() {
                return elements;
            }

            @Override
            boolean firstPending() {
                return mapper != null || buffered != null;
            }

            @Override
            long countForTail(final long skipped, final long cap, final TailCountCursor<?> tail, final BigInteger wideSkip) {
                if (firstPending()) {
                    if (!hasNext() || (tail != null && tail.closed)) {
                        return 0;
                    }

                    next();
                    if (tail != null && tail.closed) {
                        return 0;
                    }

                    if (wideSkip != null) {
                        return countWithTail(elements, 0, cap, tail, wideSkip.subtract(BigInteger.ONE));
                    }
                    return skipped > 0 ? countWithTail(elements, skipped - 1, cap, tail, null) : addCount(countWithTail(elements, 0, cap, tail, null), 1, cap);
                }

                return countWithTail(elements, skipped, cap, tail, wideSkip);
            }
        }

        return newStream(new MapFirstIterator(mapperForFirst), false, null);
    }

    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        final class MapFirstOrElse extends BoundaryCursor<R> {
            private Function<? super T, ? extends R> firstMapper;

            MapFirstOrElse(final Function<? super T, ? extends R> firstMapper) {
                this.firstMapper = firstMapper;
            }

            @Override
            public boolean hasNext() {
                return firstMapper != null ? probeSource(elements) : elements.hasNext();
            }

            @Override
            public R next() throws NoSuchElementException {
                if (firstMapper != null) {
                    final T first = readSource(elements);
                    final Function<? super T, ? extends R> action = firstMapper;
                    firstMapper = null;
                    return action.apply(first);
                } else {
                    return mapperForElse.apply(elements.next());
                }
            }
        }

        return newStream(new MapFirstOrElse(mapperForFirst), false, null);
    }

    @Override
    public Stream<T> mapLast(final Function<? super T, ? extends T> mapperForLast) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);

        return mapLastOrPass(mapperForLast, null);
    }

    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return mapLastOrPass(mapperForLast, mapperForElse);
    }

    // Only mapLast passes a null preceding mapper. Its result type is T, so those values can pass through unchanged.
    private <R> Stream<R> mapLastOrPass(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse) {
        final class MapLastIterator extends BoundaryCursor<R> {
            private final boolean recheck = canRepeatProbe(elements);
            // The last mapper remains pending through a failed lookahead. Null marks the end.
            private Function<? super T, ? extends R> lastMapper;
            private Function<? super T, ? extends R> preceding;
            private T pending;
            private boolean pulled;
            private boolean ready;

            MapLastIterator(final Function<? super T, ? extends R> lastMapper, final Function<? super T, ? extends R> preceding) {
                this.lastMapper = lastMapper;
                this.preceding = preceding;
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return lastMapper == null ? null : preceding == null ? elements : this;
            }

            @Override
            public boolean hasNext() {
                checkSelection(reading);
                // A positive lookahead does not reserve the next value. Recheck a shared
                // in-memory cursor, but never repeat a custom probe that could run user code.
                if (!pulled && lastMapper != null && (!ready || recheck)) {
                    ready = probeSource(elements);
                    if (!ready) {
                        lastMapper = null;
                        preceding = null;
                    }
                }
                return pulled || ready;
            }

            @Override
            @SuppressWarnings("unchecked")
            public R next() {
                checkSelection(reading);
                if (!pulled) {
                    if (!ready && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    ready = false;
                    pending = readSource(elements);
                    pulled = true;
                }

                // Keep even a null candidate for retry if lookahead fails. A successful
                // probe lets next() read directly without running a custom probe twice.
                ready = probeSource(elements);
                final T value = pending;
                pending = null;
                pulled = false;
                if (ready) {
                    return preceding == null ? (R) value : preceding.apply(value);
                }
                final Function<? super T, ? extends R> action = lastMapper;
                lastMapper = null;
                preceding = null;
                return action.apply(value);
            }

            @Override
            long skipBufferedResults(final long limit) {
                if (preceding != null || !ready || limit <= 0) {
                    return 0;
                }

                checkSelection(reading);
                reading = true;
                try {
                    final long step = positionInput(elements).skipBeforeLast(limit);
                    if (step > 0) {
                        // next() would already have probed the following value. A step can consume its
                        // pending gap here, and dropWhile can pull that value into its own buffer.
                        ready = elements instanceof DirectSelection || elements.hasNext();
                    }
                    return step;
                } finally {
                    reading = false;
                }
            }

            @Override
            long skipBeforeLast(final long limit) {
                return skipBufferedResults(limit);
            }

            @Override
            ObjIteratorEx<?> seekSource(final boolean reserveLast) {
                return reserveLast && preceding == null && !pulled && lastMapper != null ? elements : this;
            }

            @Override
            BigInteger wideRemainingForCount() {
                if (preceding != null || pulled || lastMapper == null) {
                    return null;
                }
                checkSelection(reading);
                reading = true;
                try {
                    return selectedCountInput(elements).wideRemainingForCount();
                } finally {
                    reading = false;
                }
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                // For a finite range or repetition the only remaining callback belongs
                // to the last element. countForTerminal leaves that value for next().
                return preceding == null && (lastMapper == null || !pulled && compactTailSource(elements));
            }

            @Override
            public void advance(final long n) {
                advanceReportingEnd(n);
            }

            @Override
            protected boolean advanceReportingEnd(final long n) {
                return preceding == null ? advanceBuffered(n, null, false) > 0 : walkReportingEnd(n);
            }

            @Override
            void advanceResumably(final long n, final long[] left) {
                if (preceding != null) {
                    super.advanceResumably(n, left);
                } else if (advanceBuffered(n, left, false) > 0) {
                    left[0] = END_OF_SOURCE;
                }
            }

            @Override
            public long count() {
                return countForTerminal(0, Long.MAX_VALUE);
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                if (preceding != null) {
                    return Math.max(0, addCount(-skipped, super.count(), cap));
                }

                long total = -skipped;
                while (hasNext()) {
                    final long step = Long.MAX_VALUE - advanceBuffered(Long.MAX_VALUE, null, true);
                    total = addCount(total, step, cap);
                    if (step >= Long.MAX_VALUE - 1) {
                        // One long-sized seek per round can still take billions of iterations.
                        // Leave the final value for next() to deliver to all pending mappers.
                        final WidePosition position = widePosition(elements);
                        final BigInteger wide = position == null ? null : position.wideSize();
                        if (wide != null) {
                            final BigInteger prefix = wide.subtract(BigInteger.ONE).add(BigInteger.valueOf(total));
                            total = (cap == Long.MAX_VALUE ? prefix : prefix.min(BigInteger.valueOf(cap))).longValueExact();
                            position.advanceWide(wide.subtract(BigInteger.ONE));
                        }
                    }
                }
                return Math.max(0, total);
            }
        }

        return newStream(new MapLastIterator(mapperForLast, mapperForElse), false, null);
    }

    @Override
    public CharStream mapToChar(final ToCharFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return mapper.applyAsChar(elements.next());
            }

        }, false);
    }

    @Override
    public ByteStream mapToByte(final ToByteFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ByteIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                return mapper.applyAsByte(elements.next());
            }

        }, false);
    }

    @Override
    public ShortStream mapToShort(final ToShortFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ShortIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                return mapper.applyAsShort(elements.next());
            }

        }, false);
    }

    @Override
    public IntStream mapToInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.next());
            }

        }, false);
    }

    @Override
    public LongStream mapToLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.next());
            }

        }, false);
    }

    @Override
    public FloatStream mapToFloat(final ToFloatFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.next());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.next());
            }

        }, false);
    }

    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new FlatMappedObjIterator<>() {
            @Override
            Stream<? extends R> nextChild() {
                do {
                    if (!elements.hasNext() || isClosed()) {
                        return null;
                    }

                    final T element = elements.next();
                    if (isClosed()) {
                        return null;
                    }

                    final Stream<? extends R> s = mapper.apply(element);
                    if (s instanceof final IteratorStream<?> mapped && (mapped.elements == elements || mapped.elements == this)) {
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
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new CollectionMappedObjIterator<>() {
            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (!stopScan(++scanned) && elements.hasNext() && !closed) {
                    final T value = elements.next();
                    if (!closed && open(mapper.apply(value))) {
                        return true;
                    }
                }

                return false;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @SuppressFBWarnings
    @Override
    public <R> Stream<R> flatMapArray(final Function<? super T, R[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final class ArrayIterator extends ObjIteratorEx<R> {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, R[]>, R[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, R[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, R[]>, R[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
                        if (active == null) {
                            return false;
                        }

                        final R[] mapped = cursor.mapper.apply(value);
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
            public R next() throws NoSuchElementException {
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

        final ObjIteratorEx<R> iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new FlatMappedCharIterator() {
            @Override
            CharStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
                    if (closed) {
                        return null;
                    }

                    final CharStream s = mapper.apply(element);
                    if (s instanceof final IteratorCharStream mapped && mapped.elements == this) {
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
    public CharStream flatMapArrayToChar(final Function<? super T, char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToChar(mapper);
        }

        final class ArrayIterator extends CharIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, char[]>, char[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, char[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, char[]>, char[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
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

    @Override
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new FlatMappedByteIterator() {
            @Override
            ByteStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
                    if (closed) {
                        return null;
                    }

                    final ByteStream s = mapper.apply(element);
                    if (s instanceof final IteratorByteStream mapped && mapped.elements == this) {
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
    public ByteStream flatMapArrayToByte(final Function<? super T, byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToByte(mapper);
        }

        final class ArrayIterator extends ByteIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, byte[]>, byte[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, byte[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, byte[]>, byte[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
                        if (active == null) {
                            return false;
                        }

                        final byte[] mapped = cursor.mapper.apply(value);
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
            public byte nextByte() throws NoSuchElementException {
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

        final ByteIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new FlatMappedShortIterator() {
            @Override
            ShortStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
                    if (closed) {
                        return null;
                    }

                    final ShortStream s = mapper.apply(element);
                    if (s instanceof final IteratorShortStream mapped && mapped.elements == this) {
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
    public ShortStream flatMapArrayToShort(final Function<? super T, short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToShort(mapper);
        }

        final class ArrayIterator extends ShortIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, short[]>, short[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, short[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, short[]>, short[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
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
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            @Override
            IntStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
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
    public IntStream flatMapArrayToInt(final Function<? super T, int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToInt(mapper);
        }

        final class ArrayIterator extends IntIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, int[]>, int[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, int[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, int[]>, int[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
                        if (active == null) {
                            return false;
                        }

                        final int[] mapped = cursor.mapper.apply(value);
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
            public int nextInt() throws NoSuchElementException {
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

        final IntIteratorEx iter = new ArrayIterator(elements, mapper);

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new FlatMappedLongIterator() {
            @Override
            LongStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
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
    public LongStream flatMapArrayToLong(final Function<? super T, long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToLong(mapper);
        }

        final class ArrayIterator extends LongIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, long[]>, long[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, long[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, long[]>, long[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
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
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FlatMappedFloatIterator() {
            @Override
            FloatStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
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
    public FloatStream flatMapArrayToFloat(final Function<? super T, float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToFloat(mapper);
        }

        final class ArrayIterator extends FloatIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, float[]>, float[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, float[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, float[]>, float[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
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
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new FlatMappedDoubleIterator() {
            @Override
            DoubleStream nextChild() {
                do {
                    if (!elements.hasNext() || closed) {
                        return null;
                    }

                    final T element = elements.next();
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
    public DoubleStream flatMapArrayToDouble(final Function<? super T, double[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToDouble(mapper);
        }

        final class ArrayIterator extends DoubleIteratorEx {
            private MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, double[]>, double[]> active;

            ArrayIterator(final ObjIteratorEx<T> source, final Function<? super T, double[]> fn) {
                active = new MappedArrayCursor<>(source, fn);
            }

            @Override
            public boolean hasNext() {
                final var cursor = active;
                return cursor != null && (cursor.hasNext() || refill(cursor));
            }

            private boolean refill(final MappedArrayCursor<ObjIteratorEx<T>, Function<? super T, double[]>, double[]> cursor) {
                checkSelection(cursor.refilling);
                cursor.refilling = true;
                try {
                    int budget = SCAN_CLOSED_CHECK_INTERVAL;

                    while (cursor.input.hasNext() && active != null) {
                        final T value = cursor.input.next();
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

    @Override
    public <C extends Collection<T>> Stream<C> split(final int chunkSize, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        // Fixed-size chunks are windows without overlap or gaps. Keep their argument diagnostics distinct.
        return windows(chunkSize, chunkSize, collectionSupplier);
    }

    @Override
    public <R> Stream<R> split(final int chunkSize, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collector, cs.collector);

        return windows(chunkSize, chunkSize, collector);
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final Predicate<? super T> predicate, final Supplier<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        final ObjIteratorEx<C> groups = new PredicateSplitIterator<C, C>(predicate) { //NOSONAR
            @Override
            C newGroup() {
                return InternalUtil.checkCollectionDestination(N.requireNonNull(collectionSupplier.get(), "collectionSupplier returned null"));
            }

            @Override
            void add(final C group, final T element) {
                group.add(element);
            }

            @Override
            C finish(final C group) {
                return group;
            }
        };

        // deep review 2026-11-30 (round 3, after close): the close hook ends the iterator when the stream is closed; see
        // PredicateSplitIterator.
        final DetachableIterator<C> iter = new DetachableIterator<>(groups);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> split(final Predicate<? super T> predicate, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final PredicateSplitIterator<Object, R> groups = new PredicateSplitIterator<>(predicate) { //NOSONAR
            @Override
            Object newGroup() {
                return supplier.get();
            }

            @Override
            void add(final Object group, final T element) {
                accumulator.accept(group, element);
            }

            @Override
            R finish(final Object group) {
                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) group : finisher.apply(group);
            }
        };

        // Ends the iterator when the stream is closed: see split(Predicate, Supplier).
        final DetachableIterator<R> iter = new DetachableIterator<>(groups);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    /**
     * The grouping loop shared by {@code split(Predicate, Supplier)} and {@code split(Predicate, Collector)}
     * (deep review 2026-11-27 G14: the two copies were identical apart from how a group is created, filled and finished).
     * Each group is a maximal run of consecutive elements for which the predicate gives the same result. A subclass only
     * creates, fills and finishes a group.
     *
     * @param <W> the type of the container a group is read into
     * @param <R> the type of the emitted group
     */
    private abstract class PredicateSplitIterator<W, R> extends WindowIterator<R> {
        private final Predicate<? super T> predicate;
        // deep review 2026-11-30 G15: as Seq.split(Predicate, ..), the group being read is kept in fields and released
        // only when it is returned, so a failure of the source (hasNext()/next()), the predicate or the accumulation in
        // the middle of a group no longer loses the elements already read for it: the next call of next() continues
        // the same group. (The group used to be a local of next(), so a retry returned a truncated group.)
        //
        // The loop keeps the shape it had: a version that tracked every step in flags, as Seq does, measured 20-40%
        // slower, and one that cleared `next` before every read about 10%.
        //
        // `next` is an element already read from the source whose handling is not complete (NONE when there is none):
        // the element that ended the previous group, or one whose test/accumulation failed. `nextTested` is true when
        // preCondition holds the result for a group boundary or for a matching element whose accumulation
        // failed. A retry repeats only the failed callback. nextAdded is true for an untested element
        // that starts a group (the first element of the stream) is added before it is tested, so it must not be added
        // again when its test failed and next() is retried.
        private T next = (T) NONE;
        private boolean nextTested = false;
        private boolean nextAdded = false;
        private boolean preCondition = false;
        // The container of the group in progress; a collector may supply null, hence the separate flag.
        private W group = null;
        private boolean hasGroup = false;
        // True once the group in progress holds at least one element (preCondition is then that group's condition).
        private boolean groupOpen = false;
        // The reader owns the pending group and releases it in hasNext(). A group in progress can finish
        // after a close, with periodic cancellation checks so that an unbounded group also stops.
        private boolean closed = false;
        // deep review 2026-11-30 (round 11, E9): also set by closeResource(), last. Read by next() only, once per
        // TOP_CLOSED_CHECK_INTERVAL elements that it adds to the group it reads (a fill emits nothing, and on an endless
        // source a predicate that never changes its result never ends it), as Seq.split(Predicate, ..) does: a close() -
        // also one from another thread - ends a longer group within that many further source elements, and the elements
        // read for it so far are returned as the last group. A group of at most that many elements is completed.
        private volatile boolean closeRequested = false;

        PredicateSplitIterator(final Predicate<? super T> predicate) {
            this.predicate = predicate;
        }

        /** Returns the empty container that the next group is read into. */
        abstract W newGroup();

        /** Adds the next element of the group being read. */
        abstract void add(W group, T element);

        /** Returns the emitted value for a completely read group. */
        abstract R finish(W group);

        @Override
        public boolean hasNext() {
            if (closed) {
                next = (T) NONE;
                group = null;
                hasGroup = false;
                groupOpen = false;
                return false;
            }

            // closed is re-checked after elements.hasNext(): an upstream callback may close the stream there.
            if (next != NONE || groupOpen || (elements.hasNext() && !closed)) {
                return true;
            }

            closed = true;
            return false;
        }

        @Override
        public void closeResource() {
            closed = true;
            closeRequested = true;
        }

        @Override
        public R next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (!hasGroup) {
                group = newGroup();
                hasGroup = true;
            }

            final W g = group;

            // Normally the first call. After a failed call it is the retry of the read that failed: the element before
            // it has already been handled, and the group in progress ends here if the source has no more elements.
            if (next == NONE && (!groupOpen || elements.hasNext())) {
                next = elements.next();
            }

            boolean isFirst = !groupOpen;
            int added = 0;

            while (next != NONE) {
                if (isFirst) {
                    // The first element of a group is added first and tested afterwards - unless it was already tested
                    // as the element that ended the previous group.
                    if (!nextAdded) {
                        add(g, next);
                        nextAdded = true;
                    }

                    if (nextTested) {
                        nextTested = false;
                    } else {
                        preCondition = predicate.test(next);
                    }

                    nextAdded = false;
                    groupOpen = true;
                    isFirst = false;
                } else if (nextTested || predicate.test(next) == preCondition) {
                    nextTested = true;
                    add(g, next);
                    nextTested = false;
                } else {
                    preCondition = !preCondition;
                    nextTested = true;
                    break;
                }

                // round 11, E9: see closeRequested (TOP_CLOSED_CHECK_INTERVAL is a power of 2). Counted as in
                // Seq.split(Predicate, ..): every element added in this call, so both cut a long group at the same element.
                if ((++added & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                    next = (T) NONE; // the element in hand is done
                    closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                    break;
                }

                try {
                    next = elements.hasNext() ? elements.next() : (T) NONE;
                } catch (final Throwable e) {
                    // The element in hand is done and only the read of the following one failed: forget it, so that
                    // a retried next() does not handle it twice. (In the catch block, not as a second field write per
                    // element in the loop.)
                    next = (T) NONE;
                    throw e;
                }
            }

            // The last group has already probed the source to its end. A retry after a failed read
            // reaches this point only after the pending group is complete.
            if (next == NONE) {
                closed = true;
            }

            // Release the group before finishing it: if the finisher throws, a retried next() starts the following group
            // (with the pending boundary element, if any) instead of adding to the container of the failed one.
            group = null;
            hasGroup = false;
            groupOpen = false;

            reading = false;
            return finish(g);
        }
    }

    @Override
    public <C extends Collection<T>> Stream<C> sliding(final int windowSize, final int increment, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        return windows(windowSize, increment, collectionSupplier);
    }

    private <C extends Collection<T>> Stream<C> windows(final int windowSize, final int increment, final IntFunction<? extends C> collectionSupplier) {
        final boolean isDefaultFactory = collectionSupplier == IntFunctions.ofList();

        final ObjIteratorEx<C> iter = new SlidingIterator<ArrayList<T>, C>(windowSize, increment, isDefaultFactory) { //NOSONAR
            // Reused read buffer for a non-default collectionSupplier (see toChunkCollection).
            private volatile ArrayList<T> scratch;

            @Override
            ArrayList<T> newWindow() {
                // The collection supplier may read the next window while its caller still
                // needs this buffer. Only publish an empty scratch list after the copy.
                final ArrayList<T> reusable = isDefaultFactory ? null : scratch;
                if (reusable != null) {
                    scratch = null;
                    return reusable;
                }
                return new ArrayList<>(Math.min(windowSize, EXACT_PRESIZE_THRESHOLD));
            }

            @Override
            void add(final ArrayList<T> window, final T element) {
                window.add(element);
            }

            @Override
            C finish(final ArrayList<T> window) {
                final C result = toChunkCollection(window, collectionSupplier, isDefaultFactory);

                if (!isDefaultFactory && window.size() == windowSize) {
                    scratch = releaseChunkBuffer(window);

                    if (closed) {
                        scratch = null;
                    }
                }

                return result;
            }

            @Override
            void releaseBuffer() {
                scratch = null;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> sliding(final int windowSize, final int increment, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
        checkArgNotNull(collector, cs.collector);

        return windows(windowSize, increment, collector);
    }

    private <R> Stream<R> windows(final int windowSize, final int increment, final Collector<? super T, ?, R> collector) {
        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final SlidingIterator<Object, R> iter = new SlidingIterator<>(windowSize, increment, false) { //NOSONAR
            @Override
            Object newWindow() {
                return supplier.get();
            }

            @Override
            void add(final Object window, final T element) {
                accumulator.accept(window, element);
            }

            @Override
            R finish(final Object window) {
                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) window : finisher.apply(window);
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Shared traversal for fixed-size chunks and sliding windows. Only overlapping windows need a queue.
     * A subclass creates, fills and finishes each window.
     *
     * @param <W> the type of the container a window is read into
     * @param <R> the type of the emitted window
     */
    private abstract class SlidingIterator<W, R> extends WindowIterator<R> {
        private final int windowSize;
        private final int increment;
        private final boolean defaultList;
        /**
         * The elements shared with the next window. An ArrayDeque rather than a LinkedList, so no node is
         * allocated per element; ArrayDeque rejects null, so a null element is stored as the private NONE
         * sentinel and restored when it is copied into a window.
         */
        private volatile ArrayDeque<Object> overlap;
        private volatile PartialWindow<W> partial;
        private int remainingGap;
        private int sourceKind;
        private boolean refilling;
        private boolean selected;
        volatile boolean closed;

        // Allocate retry state only on a failed source read. An overlap alone is not a new window.
        private record PartialWindow<W>(W window, int size, boolean hasNewInput) {
        }

        SlidingIterator(final int windowSize, final int increment, final boolean defaultList) {
            this.windowSize = windowSize;
            this.increment = increment;
            this.defaultList = defaultList;
        }

        /** Returns the empty container that the next window is read into. */
        abstract W newWindow();

        /** Adds the next element of the window being read. */
        abstract void add(W window, T element);

        /** Returns the emitted value for a completely read window. */
        abstract R finish(W window);

        /** Detaches a reusable buffer without modifying a window still in use. */
        void releaseBuffer() {
            // No buffer by default.
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            reading = true;
            try {
                return canRead();
            } finally {
                reading = false;
            }
        }

        private boolean canRead() {
            if (!prepare()) {
                return false;
            }

            final PartialWindow<W> resume = partial;
            if (resume != null && resume.hasNewInput) {
                return true;
            }

            // A source can close the pipeline during hasNext(). Once it signals the end, never poll it again.
            if (!elements.hasNext() || closed) {
                return endTraversal();
            }

            selected = true;
            return true;
        }

        private boolean prepare() {
            if (closed) {
                return false;
            }

            // Keep the unfinished gap if the source throws. Check cancellation in batches during long gaps.
            if (remainingGap > GAP_CLOSED_CHECK_INTERVAL && seekWindowGap(remainingGap)) {
                remainingGap = 0;
            }
            while (remainingGap > 0) {
                final int stop = Math.max(0, remainingGap - GAP_CLOSED_CHECK_INTERVAL);

                while (remainingGap > stop && elements.hasNext()) {
                    elements.next();
                    remainingGap--;
                }

                if (remainingGap > stop || closed) {
                    return endTraversal();
                }
            }

            return !closed && (!refilling || refill(overlapQueue()));
        }

        @Override
        public void closeResource() {
            closed = true;
            // Detach each buffer even if the caller keeps the idle iterator. A reader already filling a
            // window holds local references, so a concurrent close must never mutate the buffers.
            overlap = null;
            partial = null;
            releaseBuffer();
        }

        private ArrayDeque<Object> overlapQueue() {
            ArrayDeque<Object> queue = overlap;

            if (queue == null) {
                queue = new ArrayDeque<>(Math.min(16, windowSize - increment));
                overlap = queue;

                // A close may have raced the first allocation.
                if (closed) {
                    overlap = null;
                }
            }

            return queue;
        }

        private boolean endTraversal() {
            closeResource();
            return false;
        }

        @Override
        public R next() {
            return nextWindow(false);
        }

        private R nextWindow(final boolean skipping) {
            checkSelection(reading);
            reading = true;
            try {
                // A retained upstream iterator cannot replay a default list that an
                // interrupted downstream skip discarded as it was being read.
                if (!skipping && defaultList && partial != null) {
                    partial = null;
                }

                if (!canRead()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return readWindow(skipping);
            } finally {
                reading = false;
            }
        }

        @SuppressWarnings("unchecked")
        private R readWindow(final boolean skipping) {
            final ArrayDeque<Object> queue = increment < windowSize ? overlapQueue() : null;

            if (closed) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // No caller observes a default list skipped directly by skip(n). Only
            // the overlap is needed, even when the window is billions of entries.
            final boolean discard = skipping && defaultList;
            final PartialWindow<W> resume = partial;
            final W window;
            int cnt = 0;
            boolean hasNewInput = false;

            if (resume != null) {
                partial = null;
                window = resume.window;
                cnt = resume.size;
                hasNewInput = resume.hasNewInput;
            } else {
                window = discard ? null : newWindow();
            }

            if (resume == null && queue != null && queue.size() == 1) {
                // A one-value overlap needs no queue iterator. Keep it until add succeeds
                // so a throwing accumulator can retry the same prefix.
                if (!discard) {
                    final Object value = queue.getFirst();
                    add(window, value == NONE ? null : (T) value);
                }
                queue.removeFirst();
                cnt = 1;
            } else if (resume == null && queue != null && !queue.isEmpty()) {
                if (discard) {
                    cnt = queue.size();
                } else {
                    for (final Object e : queue) {
                        add(window, e == NONE ? null : (T) e);

                        if ((++cnt & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closed) {
                            endTraversal();
                            reading = false;
                            return finish(window);
                        }
                    }
                }

                if (queue.size() <= increment) {
                    queue.clear();
                } else {
                    for (int i = 0; i < increment; i++) {
                        queue.removeFirst();
                    }
                }
            }

            while (cnt < windowSize) {
                final T next;
                try {
                    // Probe each element after any collection or accumulator callbacks,
                    // including a retry whose source may now be exhausted.
                    if (!elements.hasNext()) {
                        break;
                    }
                    next = elements.next();
                } catch (final Throwable failure) {
                    // A pending skip must finish the same window on retry. A direct read
                    // still discards a failed result, as does a failing accumulator.
                    if (skipping && (cnt > 0 || !discard)) {
                        partial = new PartialWindow<>(window, cnt, hasNewInput);
                        if (closed) {
                            partial = null;
                        }
                    }
                    throw failure;
                }
                if (!discard) {
                    add(window, next);
                }
                hasNewInput = true;

                if (++cnt > increment) {
                    queue.add(next == null ? NONE : next);
                }

                // A single window can be enormous. Finish the part already read if a consumer cancels the pipeline.
                if ((cnt & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closed) {
                    break;
                }
            }

            if (cnt < windowSize) {
                endTraversal();
            } else {
                remainingGap = Math.max(0, increment - windowSize);
            }

            reading = false;
            return discard ? null : finish(window);
        }

        private int bufferedPrefix() {
            final ArrayDeque<Object> queue = overlap;
            return queue == null ? 0 : queue.size();
        }

        private WidePosition groupPosition;

        @Override
        long skipBufferedResults(final long limit) {
            return skipPosition(wideSeekPosition(), limit, false);
        }

        @Override
        long skipBeforeLast(final long limit) {
            return skipPosition(wideSeekPosition(), limit, true);
        }

        @Override
        WidePosition wideSeekPosition() {
            if (!selected || !defaultList || closed || partial != null || refilling || (reading && increment != windowSize)) {
                return null;
            }
            if (groupPosition == null) {
                groupPosition = new PrefixPosition() {
                    @Override
                    public ObjIteratorEx<?> unboundedInput() {
                        return elements;
                    }

                    @Override
                    public BigInteger wideSize(final boolean reserveLast) {
                        // With gaps or overlap, a short final window must be read normally.
                        return reserveLast || increment == windowSize ? windowCount(positionSize(elements, reserveLast)) : null;
                    }

                    @Override
                    public void advanceKnown(final BigInteger count, final boolean reserveLast) {
                        if (increment != windowSize) {
                            advanceFullWindows(count);
                            return;
                        }

                        // A partial final group covers fewer than windowSize inputs.
                        final BigInteger available = positionSize(elements, reserveLast);
                        final BigInteger distance = count.multiply(BigInteger.valueOf(windowSize));
                        // An enclosing limit may have supplied the bound for an endless cycle.
                        advancePosition(elements, available == null ? distance : distance.min(available), reserveLast);
                        if (available != null && distance.compareTo(available) > 0) {
                            // A short group needs the final negative probe, which can consume an upstream step gap.
                            // A full group leaves that probe pending until the next request.
                            elements.hasNext();
                            endTraversal();
                        }
                    }
                };
            }
            return groupPosition;
        }

        /**
         * Skips complete windows within a known run while retaining the last window for normal reads.
         * A gap is consumed before the next window. For overlap, keep any surviving buffered suffix
         * and refill only the elements shared with the next window.
         *
         * @param count the positive number of complete windows to discard
         */
        private void advanceFullWindows(final BigInteger count) {
            if (closed) {
                return;
            }
            checkSelection(reading);
            reading = true;
            try {
                final BigInteger stride = count.multiply(BigInteger.valueOf(increment));
                if (increment > windowSize) {
                    final int gap = increment - windowSize;
                    advancePosition(elements, stride.add(BigInteger.valueOf(remainingGap - gap)), true);
                    remainingGap = gap;
                    return;
                }

                final ArrayDeque<Object> queue = overlapQueue();
                final BigInteger distance = stride.subtract(BigInteger.valueOf(queue.size()));
                if (distance.signum() >= 0) {
                    advancePosition(elements, distance, true);
                    queue.clear();
                } else {
                    for (int i = stride.intValue(); i > 0; i--) {
                        queue.removeFirst();
                    }
                }
                if (!closed) {
                    refilling = true;
                    refill(queue);
                }
            } finally {
                reading = false;
            }
        }

        // A known unbuffered input can jump straight to the first retained window.
        // Leave a final window in place when the size is saturated: the source
        // may have more than Long.MAX_VALUE elements.
        private long seekWindows(final long requested) {
            if (!defaultList || closed || partial != null || refilling || remainingGap > 0 || bufferedPrefix() > 0) {
                return 0;
            }

            checkSelection(reading);
            reading = true;
            try {
                final long available = elements.remainingForCount();
                if (available <= 0 || !elements.supportsFailureAtomicAdvance() || closed) {
                    return skipPosition(wideSeekPosition(), requested, false);
                }

                final long windows = countSlidingWindows(available, windowSize, increment);
                if (available < Long.MAX_VALUE && requested >= windows) {
                    elements.advance(available);
                    endTraversal();
                    return windows;
                }

                final long skipped = Math.min(requested, windows - 1);
                // At least one window remains, so this product fits even for a saturated size.
                elements.advance(skipped * increment);
                return skipped;
            } finally {
                reading = false;
            }
        }

        // Custom suppliers and collectors are observable when an outer flatMap counts.
        // Only the default list factory publishes a callback-free size to that traversal.
        @Override
        long remainingForCount() {
            if (!defaultList) {
                return -1;
            }
            if (closed) {
                return 0;
            }
            if (partial != null || refilling) {
                return -1;
            }

            final long available = elements.remainingForCount();
            return available < 0 || available == Long.MAX_VALUE ? -1 : countSlidingWindows(available - remainingGap, windowSize, increment, bufferedPrefix());
        }

        @Override
        BigInteger knownSizeForCount() {
            if (closed || !defaultList || partial != null || refilling) {
                return null;
            }
            // Custom window factories and collectors must still see the selected values.
            return windowCount(beforeLastSource(elements).knownSizeForCount());
        }

        private BigInteger windowCount(final BigInteger size) {
            return size == null || closed ? null
                    : InternalUtil.countSlidingWindows(size.subtract(BigInteger.valueOf(remainingGap)), Math.max(increment, windowSize - bufferedPrefix()),
                            increment);
        }

        @Override
        BigInteger wideRemainingForCount() {
            if (closed || partial != null || refilling) {
                return null;
            }
            checkSelection(reading);
            reading = true;
            try {
                return windowCount(selectedCountInput(elements).wideRemainingForCount());
            } finally {
                reading = false;
            }
        }

        @Override
        public long count() {
            return countForTerminal(0, Long.MAX_VALUE);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            checkSelection(reading);
            reading = true;
            try {
                return countWindows(skipped, cap);
            } finally {
                reading = false;
            }
        }

        private long countWindows(final long skipped, final long cap) {
            if (!prepare()) {
                return 0;
            }

            if (partial != null) {
                if (!canRead()) {
                    return 0;
                }

                // A count can follow an interrupted skip. Consume this window once and
                // count the remaining complete strides from their ordinary boundary.
                advanceWindows(1, new long[1]);
                return skipped > 0 ? countWindows(skipped - 1, cap) : addCount(countWindows(0, cap), 1, cap);
            }

            final int prefix = bufferedPrefix();
            if (cap == 0 && defaultList && beforeLastSource(elements).knownSizeForCount() != null) {
                elements.countForTerminal(0, 0);
                endTraversal();
                return 0;
            }
            final BigInteger wide = selectedCountInput(elements).wideRemainingForCount();
            if (closed) {
                return 0;
            }
            final long result;
            if (wide != null) {
                result = countWideWindows(elements, wide, Math.max(increment, windowSize - prefix), increment, skipped, cap);
            } else {
                final long windows = countSlidingWindows(countSource(), windowSize, increment, prefix);
                result = windows <= skipped ? 0 : Math.min(cap, windows - skipped);
            }

            endTraversal();
            return result;
        }

        private long countSource() {
            final Iterator<?> input = elements.inputForTailCount();
            if (input == null) {
                return elements.count();
            }

            // A plain walk can run indefinitely on a worker. Stop when a callback or a
            // consumer closes this stage, without replacing a dedicated source count.
            long count = 0;
            while (!closed && input.hasNext()) {
                if (closed) {
                    return 0;
                }
                input.next();
                count = Math.incrementExact(count);
            }
            return closed ? 0 : count;
        }

        @Override
        public void advance(final long n) {
            if (n > 0 && !closed) {
                skipWindows(n, null);
            }
        }

        @Override
        boolean advanceForSplit(final long n, final long[] left, final int kind) {
            left[0] = n;
            return skipWindows(n, left);
        }

        private boolean skipWindows(final long n, final long[] left) {
            checkSelection(reading);
            reading = true;
            try {
                advanceWindows(n, left);
                return closed;
            } finally {
                reading = false;
            }
        }

        private void advanceWindows(long n, final long[] left) {
            final PartialWindow<W> resume = partial;
            if (resume != null) {
                // The caller is discarding a window it previously tried to read. Its
                // successful additions already account for part or all of this stride.
                partial = null;
                remainingGap = Math.max(0, increment - resume.size);
                refilling = increment < windowSize;
                n--;
                if (left != null) {
                    left[0] = n;
                }
            }

            if (!prepare() || n == 0) {
                return;
            }

            // Skipping every remaining window needs no overlap queue or refill.
            if (increment < windowSize && n > 1 && elements.supportsFailureAtomicAdvance()) {
                final long available = elements.remainingForCount();
                if (available >= 0 && available < Long.MAX_VALUE && n >= countSlidingWindows(available, windowSize, increment, bufferedPrefix())) {
                    elements.advance(available);
                    endTraversal();
                    return;
                }
            }

            if (increment >= windowSize) {
                advanceSource(n, 0, left);
                return;
            }

            final ArrayDeque<Object> queue = overlapQueue();
            if (closed) {
                return;
            }

            final int prevSize = queue.size();
            if (n <= Long.MAX_VALUE / increment && n * increment < prevSize) {
                final long m = n * increment;
                for (int i = 0; i < m; i++) {
                    queue.removeFirst();
                }
            } else {
                queue.clear();
                if (!advanceSource(n, prevSize, left)) {
                    return;
                }
            }

            // A failed refill resumes before the next result: the skipped windows
            // are already committed, even if the queue still needs more input.
            if (left != null) {
                left[0] = 0;
                refilling = true;
            }
            refill(queue);
        }

        private boolean refill(final ArrayDeque<Object> queue) {
            // A prefix alone cannot start a window. Release it immediately if the source ends during refill.
            final int countToKeepInQueue = windowSize - increment;

            while (queue.size() < countToKeepInQueue) {
                if (!elements.hasNext() || closed) {
                    return endTraversal();
                }

                final T next = elements.next();
                queue.add(next == null ? NONE : next);
            }

            refilling = false;
            return !closed;
        }

        // A skip can exceed Long.MAX_VALUE source elements. Preserve optimized source advances and propagate
        // exhaustion when an iterator has already observed it during a partial skip.
        private boolean advanceSource(long groups, int buffered, final long[] left) {
            if (sourceKind == 0) {
                sourceKind = ObjIteratorEx.skipKind(elements);
            }

            final long groupsPerAdvance = Long.MAX_VALUE / increment;

            while (groups > 0) {
                final long batch = Math.min(groups, groupsPerAdvance);
                final long distance = batch * increment;
                final int bufferedInBatch = (int) Math.min(distance, buffered);

                try {
                    if (distance > bufferedInBatch && !skipSourceElements(distance - bufferedInBatch, left)) {
                        return endTraversal();
                    }
                } catch (final Throwable failure) {
                    // Once any part of a stride is discarded it cannot be replayed.
                    // Finish its gap before the next read. A positional split only
                    // needs to retry the whole strides that remain.
                    if (left != null) {
                        remainingGap = (int) (left[0] % increment);
                        refilling = increment < windowSize && (refilling || left[0] < distance);
                        left[0] = groups - batch + left[0] / increment;
                    }
                    throw failure;
                }

                buffered -= bufferedInBatch;
                groups -= batch;
                if (left != null) {
                    left[0] = groups;
                    refilling = increment < windowSize;
                }

                if (closed || (groups > 0 && !elements.hasNext())) {
                    return endTraversal();
                }
            }

            return true;
        }

        private boolean skipSourceElements(long distance, final long[] left) {
            // A single skipped chunk may cover billions of generator calls. Check for cancellation
            // between runs, but leave a custom bulk advance intact and avoid walking an array by hand.
            long batch = SCAN_CLOSED_CHECK_INTERVAL;
            int batches = 0;
            while (distance > 0 && !closed) {
                if (left != null) {
                    left[0] = distance;
                }
                final boolean chunk = sourceKind != ObjIteratorEx.SKIP_BY_OWN_ADVANCE && distance > batch && !elements.supportsFailureAtomicAdvance();
                // After the first batch a last-value hook may expose an interior run. A buffered
                // seek leaves the final value for the mapper and performs no user callbacks.
                long part = chunk && batches > 0 ? elements.skipBufferedResults(distance) : 0;
                if (part == 0) {
                    part = chunk ? batch : distance;
                    if (left == null) {
                        // step keeps the established non-resumable bulk skip for a grouped stream.
                        if (ObjIteratorEx.skipReportingEnd(elements, part, sourceKind)) {
                            return false;
                        }
                    } else {
                        try {
                            if (elements.advanceForSplit(part, left, sourceKind)) {
                                return false;
                            }
                        } catch (final Throwable failure) {
                            left[0] += distance - part;
                            throw failure;
                        }
                    }
                }

                distance -= part;
                if (left != null) {
                    left[0] = distance;
                }
                if (closed || (distance > 0 && !elements.hasNext())) {
                    return false;
                }

                // A forwarding iterator can hide a constant-time advance. Grow as in step()
                // to keep even a Long.MAX_VALUE skip practical for such sources.
                if (++batches == SCAN_CLOSED_CHECK_INTERVAL && batch <= Long.MAX_VALUE / 2) {
                    batch <<= 1;
                    batches = 0;
                }
            }

            return !closed;
        }
    }

    /**
     * Returns a stream consisting of the distinct elements of this stream, preserving encounter order.
     * Equality and hashing, rather than ordering equivalence, determine whether elements are duplicates.
     * Array elements are compared by identity.
     * This remains true for naturally sorted streams because a type's natural ordering is not required
     * to be consistent with {@link Object#equals(Object)}.
     *
     * <p>This stateful operation tracks previously seen keys. Integral ranges require no set, and repeated scalar values need only one lookup.
     *
     * @return a new stream containing only the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<T> distinct() throws IllegalStateException {
        assertNotClosed();

        // A split constructs distinct child objects, even when both are empty.
        if (hasSplitParts(elements)) {
            return this;
        }

        // Equal elements need not be adjacent, even in a naturally sorted stream.
        return distinctInOrder(null);
    }

    private static boolean isRange(final IteratorEx<?> input) {
        return input instanceof LongStream.RangeIterator || input instanceof IntStream.RangeIterator || input instanceof ShortStream.RangeIterator
                || input instanceof CharStream.RangeIterator || input instanceof ByteStream.RangeIterator;
    }

    private static boolean isPlainRepeat(final IteratorEx<?> input) {
        if (input instanceof RepeatIterator<?> repeat) {
            final Object value = repeat.boxedAt(0);
            // Custom equality and hashing can run user code on every visit.
            return value == null || value.getClass() == Object.class || value.getClass().isArray()
                    || InternalUtil.canSkipSelfComparisons(value, NATURAL_COMPARATOR);
        }
        return input instanceof RepeatedPrimitive<?>;
    }

    private interface RangeView<E> extends LastSelection {
        ObjIteratorEx<E> cycleCountInput();
    }

    // A pending value belongs to the distinct cursor. Only an unshared, unbuffered view
    // can hand its source directly to a tail operation for indexed reads.
    private ObjIteratorEx<T> rangeInput() {
        return !iteratorExposed && elements instanceof RangeView<?> view ? ((RangeView<T>) view).cycleCountInput() : elements;
    }

    // Loading an order can run a handler that closes the distinct stage we looked through.
    private boolean rangeReady(final ObjIteratorEx<T> input) {
        return input == elements || input.hasNext() && !isClosed();
    }

    @Override
    Stream<T> distinctInOrder(final Function<? super T, ?> keyMapper) {
        final IteratorEx<?> values = keyMapper == null ? seriesValues() : null;
        final boolean repeated = isPlainRepeat(values);

        class DistinctIterator extends ObjIteratorEx<T> {
            private Set<Object> seen;
            boolean selecting;
            // A null element is valid. Clearing the lookahead on close must never turn
            // a racing next() into a successful read of a null that was not present.
            Object pending = NONE;
            // Stop polling at EOF or after a callback closes this stage.
            boolean exhausted;
            // Publish cancellation to a reader thread at initial set creation and during
            // long runs of duplicates, without a volatile read on every match.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (pending != NONE) {
                    return true;
                }

                if (exhausted) {
                    return false;
                }

                checkSelection(selecting);
                selecting = true;
                try {
                    return select();
                } finally {
                    selecting = false;
                }
            }

            boolean select() {
                // exhausted is checked once after each call that can run user code: source.hasNext(), source.next() and
                // the keyMapper, and hashCode()/equals() of the key.
                final ObjIteratorEx<T> source = elements;
                if (source.hasNext() && !exhausted) {
                    if (repeated && seen != null) {
                        source.count();
                        seen = null;
                        exhausted = true;
                        return false;
                    }

                    Set<Object> keys = seen;
                    if (keys == null) {
                        seen = keys = N.newHashSet();
                        if (closeRequested) {
                            seen = null;
                            return false;
                        }
                    }

                    final Function<? super T, ?> mapper = keyMapper;
                    int skipped = 0;

                    // Check exhaustion on each side of the probe. A source callback can close this stage.
                    do {
                        final T candidate = source.next();
                        if (exhausted) {
                            break;
                        }

                        final Object key = mapper == null ? candidate : mapper.apply(candidate);
                        final boolean added = !exhausted && keys.add(key);
                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            pending = candidate;
                            return true;
                        }

                        if ((++skipped & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                            break;
                        }
                    } while (!exhausted && source.hasNext() && !exhausted);
                }

                exhausted = true;
                seen = null;
                pending = NONE;
                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                Object result = pending;
                if (result == NONE && (!hasNext() || (result = pending) == NONE)) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                pending = NONE;
                return (T) result;
            }

            @Override
            public void closeResource() {
                exhausted = true;
                pending = NONE;
                seen = null;
                closeRequested = true; // last: a reader that sees it also sees the writes above
            }
        }

        // Only integral ranges can skip by position. Keep the ordinary cursor's default advance
        // and count methods so split operations can track progress if a key callback throws.
        final class RangeDistinctIterator extends DistinctIterator implements RangeView<T> {
            @Override
            boolean select() {
                // Keep the one-element lookahead observable through a shared source.
                if (elements.hasNext() && !exhausted) {
                    pending = elements.next();
                    return true;
                }
                exhausted = true;
                return false;
            }

            @Override
            public ObjIteratorEx<T> cycleCountInput() {
                return !selecting && !exhausted && pending == NONE ? elements : this;
            }

            @Override
            int listCapacityAfterProbe() {
                return checkedSeriesSize(this, "list");
            }

            @Override
            public List<T> toList() {
                if (hasNext()) {
                    final List<T> result = new ArrayList<>(listCapacityAfterProbe());
                    do {
                        result.add(next());
                    } while (hasNext());
                    return result;
                }
                return super.toList();
            }

            @Override
            public <A> A[] toArray(final A[] array) {
                if (array != null && hasNext()) {
                    checkedSeriesSize(this, "array");
                }
                return super.toArray(array);
            }

            @Override
            public void retainLast() {
                if (hasNext() && elements.hasNext()) {
                    pending = NONE;
                    ((LastSelection) elements).retainLast();
                }
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n > 0 && hasNext()) {
                    pending = NONE;
                    elements.advance(n - 1);
                }
            }

            @Override
            long remainingForCount() {
                if (exhausted) {
                    return 0;
                }
                final long left = elements instanceof SeriesOrder<?> order ? order.loadedRemainingForCount() : elements.remainingForCount();
                return pending != NONE && left < Long.MAX_VALUE ? left + 1 : left;
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0;
                }
                if (elements.remainingForCount() == Long.MAX_VALUE) {
                    throw new ArithmeticException("The number of remaining elements exceeds Long.MAX_VALUE");
                }
                final long rest = elements.count();
                pending = NONE;
                exhausted = true;
                return rest + 1;
            }
        }

        final DistinctIterator iter = isRange(values) ? new RangeDistinctIterator() : new DistinctIterator();
        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns a stream consisting of at most {@code maxSize} elements from the start of this stream.
     *
     * <p>This is a short-circuit stateful intermediate operation. The sorted state and comparator
     * of this stream are preserved in the returned stream.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be
     *                non-negative
     * @return a stream containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public Stream<T> limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(ObjIteratorEx.empty(), isSorted(), comparator());
        }

        final class LimitIterator extends ObjIteratorEx<T> implements LimitCursor, WindowedCyclePrefix, PrefixPosition, LastSelection {
            private final IteratorStream<T> owner;
            private final ObjIteratorEx<T> elements;
            private long remaining;

            LimitIterator(final IteratorStream<T> owner, final long requested) {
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
            public IteratorStream<T> parent() {
                return owner;
            }

            @Override
            public ObjIteratorEx<T> input() {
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
            public T next() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Reserve before calling the source. Nested reads keep their positions if this read fails.
                remaining--;
                try {
                    return elements.next();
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
            public BigInteger wideSize(final boolean reserveLast) {
                if (remaining == 0) {
                    return BigInteger.ZERO;
                }
                final BigInteger size = positionSize(elements, reserveLast);
                if (size != null) {
                    return size.min(BigInteger.valueOf(remaining));
                }
                return reserveLast && canSeekUnbounded(elements) ? BigInteger.valueOf(remaining) : null;
            }

            @Override
            public void advanceKnown(final BigInteger count, final boolean reserveLast) {
                advancePosition(elements, count, reserveLast);
                remaining -= count.longValueExact();
            }

            @Override
            public void retainLast() {
                // An array cycle is ready to seek. A caching cycle may still need to open its source.
                if (remaining <= 1 || !(elements instanceof DirectSelection || elements instanceof SeriesOrder<?> || elements instanceof RangeView<?>
                        || elements instanceof UnboundedCycle && !(elements instanceof CycleIterator<?>))) {
                    return;
                }
                if (elements.supportsFailureAtomicAdvance() && hasNext()) {
                    advance(remainingForCount() - 1);
                }
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return remaining == 0 ? null : elements;
            }

            @Override
            long skipBufferedResults(final long limit) {
                final long consumed = remaining == 0 ? 0 : elements.skipBufferedResults(Math.min(remaining, limit));
                remaining -= consumed;
                return consumed;
            }

            @Override
            long skipBeforeLast(final long limit) {
                return supportsFailureAtomicAdvance() ? super.skipBeforeLast(limit) : skipPosition(this, limit, true);
            }

            @Override
            public List<T> toList() {
                if (remaining > Integer.MAX_VALUE - 8) {
                    // A large cap can still cover all of a compact source. Ignore unknown sizes.
                    checkedListSize(remainingForCount());
                }

                return super.toList();
            }

            @Override
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                return tryCountCyclePrefix(skipped, limit, null);
            }

            @Override
            public long tryCountCyclePrefix(final long skipped, final long limit, final CycleWindow outerWindow) {
                if (remaining == 0) {
                    return 0;
                }

                // Combine another limit without overflowing skipped + limit or reading past either boundary.
                final long bound = Math.min(remaining, skipped + Math.min(limit, Long.MAX_VALUE - skipped));
                if (bound < remaining && owner.iteratorExposed) {
                    // Partial consumption leaves this retained limit cursor live; mark upstream skipLast
                    // stages retained so they advance only the exact logical count instead of adding lookahead.
                    markTailRetained(elements);
                }
                // Keep the outermost caller's CycleWindow so iteratorShared on intermediate limits is visible.
                final CycleWindow window = outerWindow != null ? outerWindow : new CycleWindow(owner);
                long total = tryCountPrefix(elements, 0, bound, window);
                if (total < 0 && largeWindow(elements, bound) && !owner.isClosed() && elements.canCountWideCycle()) {
                    total = countLargeWindow(elements, BigInteger.ZERO, bound, window, null);
                }
                if (total < 0) {
                    return -1;
                }
                // Deduct only the consumed bound so a retained inner limit cursor keeps its unread suffix.
                remaining = total < bound ? 0 : remaining - total;
                return Math.max(0, total - skipped);
            }

            @Override
            protected boolean countFitsInLong() {
                return true;
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                return true;
            }

            @Override
            protected long countForTerminal() {
                final long total = tryCountCyclePrefix(0, Long.MAX_VALUE);
                return total < 0 ? count() : total;
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                final long total = countForTerminal();
                return total <= skipped ? 0 : Math.min(cap, total - skipped);
            }

            @Override
            public long count() {
                final long start = remaining;
                int batch = 1;

                while (remaining > 0) {
                    final long available = remainingForCount();

                    if (available >= 0) {
                        advance(available);
                        break;
                    }

                    final long consumed = elements.skipBufferedResults(remaining);
                    if (consumed > 0) {
                        remaining -= consumed;
                        batch = 1;
                        continue;
                    }

                    // A single read can expose a large run of delimiters or a cached cycle.
                    // Back off between probes when the input remains unseekable.
                    for (int i = 0; i < batch; i++) {
                        if (!hasNext()) {
                            return start - remaining;
                        }

                        next();
                    }
                    batch = Math.min(SCAN_CLOSED_CHECK_INTERVAL, batch * 2);
                }

                return start - remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return remaining == 0 || elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                advanceLimited(n, false);
            }

            @Override
            protected boolean advanceReportingEnd(final long n) {
                return advanceLimited(n, true);
            }

            private boolean advanceLimited(final long n, final boolean reportEnd) {
                if (n <= 0 || remaining == 0) {
                    return false;
                }

                if (!elements.supportsFailureAtomicAdvance()) {
                    return walkLimited(n, null);
                }

                final long reserved = Math.min(n, remaining);
                if (reserved == 0) {
                    return false;
                }

                remaining -= reserved;
                try {
                    if (reportEnd) {
                        return elements.advanceReportingEnd(reserved);
                    }
                    elements.advance(reserved);
                    return false;
                } catch (final Throwable failure) {
                    remaining += reserved;
                    throw failure;
                }
            }

            // deep review 2026-11-30 (round 7, step): exactly advance(n), counted: over a failure-atomic upstream its one
            // bulk advance (which consumes nothing if it throws); over any other this iterator read element by element, in
            // this class's own loop (hasNext()/next() are bound statically), as super.advance(n) reads it.
            // deep review 2026-11-30 (round 10, P18): deliberately not given the shape of ObjIteratorEx.advanceResumably's
            // (one try block per element): limit(n).step(64) then measured 7x slower in a JVM running about 60 stream
            // shapes (and no faster elsewhere).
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

                if (walkLimited(n, left)) {
                    left[0] = ObjIteratorEx.END_OF_SOURCE;
                }
            }

            private boolean walkLimited(final long n, final long[] left) {
                long rest = n;
                try {
                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
                        if ((rest & 1023) == 0 && rest > 0) {
                            rest -= skipBufferedResults(rest);
                        }
                    }
                    return rest > 0;
                } catch (final Throwable failure) {
                    if (left != null) {
                        left[0] = rest;
                    }
                    throw failure;
                }
            }
        }

        return newStream(new LimitIterator(this, maxSize), isSorted(), comparator());
    }

    /**
     * Returns a stream that skips the first {@code n} elements of this stream.
     *
     * <p>This is a stateful intermediate operation. If {@code n} is zero, {@code this}
     * is returned unchanged. The sorted state and comparator of this stream are preserved.
     *
     * @param n the number of leading elements to skip; must be non-negative
     * @return a stream consisting of the remaining elements after skipping {@code n}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public Stream<T> skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return this;
        }

        final class SkipIterator extends FirstCountCursor<T> implements SkipCursor, WindowedCyclePrefix {
            private ObjIteratorEx<T> elements;
            private SkipIterator previousPart;
            private long remainingToSkip;
            private boolean skipping;

            SkipIterator(final long requested) {
                final IteratorStream<T> owner = IteratorStream.this;
                // Leave overflowing prefixes separate so even a cycle larger than long can be skipped exactly.
                // Check pending() > 0 (not remainingToSkip > 0) to reject reentrant merges during an active skip,
                // and require previousPart == null so beforeLimit's prepended skip boundaries are preserved.
                if (owner.elements instanceof SkipIterator previous && previous.previousPart == null && previous.pending() > 0
                        && previous.remainingToSkip <= Long.MAX_VALUE - requested && owner.directlyFollows(previous.parent())) {
                    elements = previous.elements;
                    remainingToSkip = previous.remainingToSkip + requested;
                } else {
                    elements = owner.elements;
                    remainingToSkip = requested;
                }
            }

            @Override
            public IteratorStream<T> parent() {
                return IteratorStream.this;
            }

            @Override
            public ObjIteratorEx<T> input() {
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

            @SuppressWarnings("unchecked")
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

            // deep review 2026-11-30 (round 16): -1 once the walk over the skipped elements has run into the end of the
            // source: the stream has ended, and the source is not asked again (hasNext() asked it once more, so a source
            // that reports its end once and then delivers more went on after it). A bulk advance of a failure-atomic
            // source does not tell where it stopped: the source is asked as before after it.
            // Deep review 2026-11-30 (round 21): also -1 once this stream has been closed while the walk was under way,
            // checked at the re-check point below: a reader thread of a downstream buffered() or parallel stage runs
            // the walk, where nothing else stops it (skip(n) with a huge n over an endless source read on for ever
            // after close()).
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
                    final IteratorStream<?>.SlidingIterator<?, ?> windows = elements instanceof IteratorStream<?>.SlidingIterator<?, ?> it ? it : null;

                    if (windows != null) {
                        long skipped;
                        while (remainingToSkip > suffix && (skipped = windows.seekWindows(remainingToSkip - suffix)) > 0) {
                            remainingToSkip -= skipped;
                        }
                    }

                    while (remainingToSkip > suffix && elements.hasNext()) {
                        if (windows == null) {
                            elements.next();
                        } else {
                            windows.nextWindow(true);
                        }
                        remainingToSkip--;

                        // The first read can select a deferred input or discharge a first-value hook.
                        // That extra seek probe must not move the cancellation checkpoints of a
                        // combined skip. They are relative to each original prefix, as in primitive skips.
                        final long rest = remainingToSkip - suffix;
                        final boolean checkpoint = (rest & 1023) == 0;
                        if (rest > 0 && (checkpoint || rest >= 1024 && rest == length - 1)) {
                            if (elements.supportsFailureAtomicAdvance()) {
                                elements.advance(rest);
                                remainingToSkip = suffix;
                                break;
                            }

                            if (checkpoint && source.isClosed()) {
                                remainingToSkip = -1;
                                return false;
                            }
                            remainingToSkip -= windows == null ? positionInput(elements).skipBufferedResults(rest) : windows.seekWindows(rest);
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
            public T next() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.next();
            }

            @Override
            public long count() {
                skipElements();

                return remainingToSkip < 0 ? 0 : elements.count();
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                // Do not advance a pending prefix here. A preceding takeLast can count without
                // buffering its tail only while it is untouched.
                return remainingToSkip < 0
                        || (remainingToSkip > 0 ? probe(elements, ObjIteratorEx::preservesCallbacksOnCount) : elements.preservesCallbacksOnCount());
            }

            @Override
            protected boolean countFitsInLong() {
                return remainingToSkip < 0 || (remainingToSkip > 0 ? probe(elements, ObjIteratorEx::countFitsInLong) : elements.countFitsInLong());
            }

            // Pass the prefix to the upstream terminal count. skipLast can count without buffering its tail,
            // and a cycle can subtract the prefix before computing the size of the repeated sequence.
            @Override
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                return tryCountCyclePrefix(skipped, limit, null);
            }

            @Override
            public long tryCountCyclePrefix(final long skipped, final long limit, final CycleWindow window) {
                if (remainingToSkip < 0) {
                    return 0;
                }
                if (remainingToSkip > Long.MAX_VALUE - skipped) {
                    return -1;
                }
                // Counting the prefix can run source callbacks before the skip commits.
                checkSelection(skipping);
                skipping = remainingToSkip > 0;
                try {
                    final long result = tryCountPrefix(elements, remainingToSkip + skipped, limit, window);
                    if (result >= 0) {
                        // Upstream may retain unread elements (e.g. PermutationIterator or CycleReplay);
                        // clear only the pending skip instead of latching the -1 exhaustion sentinel.
                        remainingToSkip = 0;
                    }
                    return result;
                } finally {
                    skipping = false;
                }
            }

            @Override
            boolean canCountWideCycle() {
                return remainingToSkip > 0 ? probe(elements, ObjIteratorEx::canCountWideCycle) : elements.canCountWideCycle();
            }

            @Override
            long countForTail(final long skipped, final long cap, final TailCountCursor<?> tail, final BigInteger wideSkip) {
                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return 0;
                }

                checkSelection(skipping);
                skipping = remainingToSkip > 0;
                try {
                    if (wideSkip != null || remainingToSkip > Long.MAX_VALUE - skipped) {
                        if (tail == null && elements.countFitsInLong()) {
                            return countAfterPrefix(Long.MAX_VALUE, cap, null, null);
                        }

                        if (tail != null || wideSkip != null || elements.canCountWideCycle()) {
                            return countWideSkip(skipped, cap, tail, wideSkip);
                        }

                        // An unknown input still needs the resumable walk and its cancellation checks.
                        skipping = false;
                        skipElements();
                        if (remainingToSkip < 0) {
                            return 0;
                        }
                    }

                    return countAfterPrefix(remainingToSkip + skipped, cap, tail, null);
                } finally {
                    skipping = false;
                }
            }

            private long countAfterPrefix(final long skipped, final long cap, final TailCountCursor<?> tail, final BigInteger wideSkip) {
                // Upstream callbacks can still reach this iterator while counting the pending prefix.
                try {
                    return countWithTail(elements, skipped, cap, tail, wideSkip);
                } finally {
                    remainingToSkip = 0;
                }
            }

            @Override
            long countWindow(final BigInteger skipped, final long limit, final CycleWindow window, final TailCountCursor<?> tail) {
                if (remainingToSkip < 0) {
                    return 0;
                }
                checkSelection(skipping);
                skipping = true;
                try {
                    final boolean pending = remainingToSkip > 0;
                    if (!prepareFirst()) {
                        return 0;
                    }
                    if (pending && parent().isClosed()) {
                        // Let each remaining skip retain its original cancellation boundary.
                        return -1;
                    }
                    final long total = countLargeWindow(elements, skipped.add(BigInteger.valueOf(remainingToSkip)), limit, window, tail);
                    if (total >= 0) {
                        remainingToSkip = 0;
                    }
                    return total;
                } finally {
                    skipping = false;
                }
            }

            private SkipIterator earliestPendingPart() {
                SkipIterator active = this;
                for (SkipIterator part = previousPart; part != null && part.remainingToSkip > 0; part = part.previousPart) {
                    active = part;
                }
                return active;
            }

            private boolean prepareFirst() {
                // Keep this prefix pending while the first mapper runs, just as skipElements does.
                // A recursive read must still fail, and a close must retain the same source suffix.
                if (remainingToSkip > 0 && selectedCountInput(elements) instanceof FirstCountCursor<?> first && first.firstPending()) {
                    if (!elements.hasNext()) {
                        remainingToSkip = -1;
                        return false;
                    }
                    // The helper already returns this for a single skip. ECJ 3.44 emits an invalid stack map for the redundant conditional.
                    final SkipIterator active = earliestPendingPart();
                    final long before = remainingToSkip;
                    elements.next();
                    remainingToSkip--;
                    if (previousPart != null) {
                        // Keep prepended skip distances synchronized with remainingToSkip for retries and skipParts.
                        retryAfter(before);
                    }
                    if (remainingToSkip > 0 && (active.parent().isClosed() || parent().isClosed())) {
                        final long activeRemaining = active.remainingToSkip;
                        if (activeRemaining > 0 && (activeRemaining & 1023) == 0) {
                            if (elements.supportsFailureAtomicAdvance()) {
                                final long beforeBulk = remainingToSkip;
                                elements.advance(activeRemaining);
                                remainingToSkip -= activeRemaining;
                                if (previousPart != null) {
                                    retryAfter(beforeBulk);
                                }
                            } else if (active.parent().isClosed()) {
                                remainingToSkip = -1;
                                return false;
                            }
                        }
                        if (remainingToSkip > 0) {
                            if (previousPart != null) {
                                final long beforeParts = remainingToSkip;
                                skipParts(this, beforeParts, false);
                                if (remainingToSkip < 0) {
                                    return false;
                                }
                                retryAfter(beforeParts);
                            } else if (!skipPart(parent(), remainingToSkip, false)) {
                                remainingToSkip = -1;
                                return false;
                            }
                        }
                    }
                }

                return true;
            }

            private long countWideSkip(final long skipped, final long cap, final TailCountCursor<?> tail, final BigInteger wideSkip) {
                if (tail == null && !prepareFirst()) {
                    return 0;
                }

                final BigInteger prefix = wideSkip == null ? BigInteger.valueOf(skipped) : wideSkip;
                final BigInteger total = prefix.add(BigInteger.valueOf(remainingToSkip));
                return countAfterPrefix(0, cap, tail, total);
            }

            @Override
            long remainingForCount() {
                skipElements();
                return remainingToSkip < 0 ? 0 : elements.remainingForCount();
            }

            @Override
            BigInteger wideRemainingForCount() {
                skipElements();
                return remainingToSkip < 0 ? null : selectedCountInput(elements).wideRemainingForCount();
            }

            @Override
            long skipBufferedResults(final long limit) {
                return remainingToSkip == 0 ? elements.skipBufferedResults(limit) : 0;
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                skipElements();
                return remainingToSkip == 0 && elements.coversPrefixForCount(length);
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

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return;
                }

                elements.advance(n2);
            }

            // deep review 2026-11-30 (round 15): as advance(n2), telling whether the upstream reported its end inside the
            // skip (see mapFirst).
            @Override
            protected boolean advanceReportingEnd(final long n2) {
                if (n2 <= 0) {
                    return false;
                }

                skipElements();

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return true;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                return ObjIteratorEx.skipReportingEnd(elements, n2, upstreamKind);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n2): the rest of the prefix first, then the upstream's own
            // skip - its resumable skip, or its own advance(n) as before if it has one and no resumable one (see
            // ObjIteratorEx.skipKind). upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n2, final long[] left) {
                if (n2 <= 0) {
                    return;
                }

                if (remainingToSkip > 0) {
                    // a failure while the prefix is skipped skipped nothing of n2 (a try block here instead measured ~50%
                    // slower for skip(1).step(2) over an in-memory source in a JVM running only that)
                    left[0] = n2;
                    skipElements();
                }

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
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

            // round 16: an end latched by skipElements() (remainingToSkip == -1) leaves nothing, without asking the
            // source again.
            @Override
            public Object[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_OBJECT_ARRAY : elements.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                skipElements();

                return remainingToSkip < 0 ? ObjIteratorEx.<T> empty().toArray(a) : elements.toArray(a);
            }

            @SuppressWarnings("unchecked")
            @Override
            public List<T> toList() {
                skipElements();

                return remainingToSkip < 0 ? new ArrayList<>() : elements.toList();
            }
        }

        return newStream(new SkipIterator(n), isSorted(), comparator());
    }

    @Override
    public Stream<T> top(final int n, final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(ObjIteratorEx.empty(), isSorted(), comparator());
        }

        if (hasSplitParts(elements)) {
            if (isSorted() && isSameComparator(comparator, comparator())) {
                return takeLast(n);
            }
            return bufferParts(n, null, comparator, true);
        }

        if (isSorted() && isSameComparator(comparator, comparator())) {
            // In sorted encounter order the largest values are exactly the suffix.
            return tail(n, true, true);
        }

        final IteratorEx<?> values = seriesValues();
        if (values instanceof RepeatIterator<?> repeat && repeat.canSkipComparisons(comparator)
                || values instanceof RepeatedPrimitive<?> && isStandardOrder(comparator)) {
            return tail(n, true, false);
        }

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private boolean initialized = false;
            private boolean initializing;
            private T[] aar = null;
            private int cursor = 0;
            private int to;
            private InternalUtil.TopCandidates<T> heap;
            // Detach this cursor on close. A worker already inside next() can finish with its own snapshot.
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 (round 9): volatile copy of closed for the fill loops of init() only, read once per
            // TOP_CLOSED_CHECK_INTERVAL pulls (as closeRequested of Iterator<X>Stream.top and Seq.top): init() reads the
            // whole source without emitting, possibly on another thread than the one that closes (the consumer of a
            // downstream buffered() or parallel stage), and a JIT-compiled fill may never re-read the plain closed.
            // closeResource() writes it last, so a reader that sees it also sees closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return cursor < to;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                if (cursor >= to) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // This array belongs only to the cursor. A consumer can pause with a large prefix already read.
                final T ret = aar[cursor];
                aar[cursor++] = null;

                if (cursor == to) {
                    releaseTop();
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

                final long ret = to - cursor;
                releaseTop();
                return ret;
            }

            private void releaseTop() {
                cursor = 0;
                to = 0;
                aar = (T[]) N.EMPTY_OBJECT_ARRAY;
            }

            @Override
            long remainingForCount() {
                return closed ? 0 : initialized ? to - cursor : -1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return closed || initialized;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                if (n >= to - cursor) {
                    releaseTop();
                } else {
                    final int end = cursor + (int) n;
                    Arrays.fill(aar, cursor, end, null);
                    cursor = end;
                }
            }

            @Override
            public List<T> toList() {
                if (!hasNext()) {
                    return new ArrayList<>(0);
                }

                final List<T> result = N.toList(aar, cursor, to);
                releaseTop();
                return result;
            }

            @Override
            public Object[] toArray() {
                return toArray(N.EMPTY_OBJECT_ARRAY);
            }

            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                if (closed) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                if (!initialized) {
                    init();
                }

                final int len = to - cursor;
                if (cursor == 0 && a.length < len && a.getClass() == Object[].class) {
                    // takeArray() detaches the exact Object[] from the heap. It has no other owner.
                    a = (A[]) aar;
                } else {
                    a = arrayTarget(a, len);
                    if (len > 0) {
                        N.copy(aar, cursor, a, 0, len);
                    }
                }

                releaseTop();
                return nullTerminate(a, len);
            }

            @Override
            public void closeResource() {
                closed = true;
                final InternalUtil.TopCandidates<T> candidates = heap;
                if (candidates != null) {
                    candidates.stop();
                    heap = null;
                }
                closeRequested = true; // written last, see closeRequested
            }

            // The source and comparator can both close this view. Keep the input read separate from
            // the heap update so neither a failed read nor a failed comparison changes earlier candidates.
            private boolean offerTop(final InternalUtil.TopCandidates<T> candidates, final int maxPulls) {
                for (int k = 0; k < maxPulls && !closed; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    final T value = elements.next();
                    if (closed) {
                        return false;
                    }
                    if (candidates.size() < n || (comparator.compare(value, candidates.get(0)) > 0 && !closed)) {
                        candidates.addSelected(value);
                    }
                }

                return !closed;
            }

            private T[] selectRange() {
                if (!isStandardOrder(comparator) || !isRange(seriesValues()) || closeRequested || !elements.hasNext() || closed
                        || elements.remainingForCount() < Math.max(SCAN_CLOSED_CHECK_INTERVAL, 8L * n)) {
                    return null;
                }

                // Preserve the heap's encounter order. Sorting the winners would change toList() and first().
                final SeriesOrder<T> order = rangeOrder();
                final boolean reverse = comparator == Comparator.reverseOrder() || comparator == REVERSED_COMPARATOR;
                final int[] ranks = n == 1 ? new int[1] : order.topRanks(n, reverse, () -> closeRequested);
                if (ranks == null) {
                    return null;
                }

                final T[] winners = (T[]) new Object[n];
                final SeriesInput<? extends T> source = order.values();
                for (int i = 0; i < n; i++) {
                    if ((i & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested) {
                        return null;
                    }
                    winners[i] = source.boxedAt(order.topIndex(ranks[i], n, reverse));
                }
                skipToTail(elements, 0);
                return winners;
            }

            private T[] selectTop() {
                // Keep accepted candidates across retries. A source or comparator can close
                // the result while we are reading, so offerTop also checks between callbacks.
                InternalUtil.TopCandidates<T> candidates = heap;
                if (candidates == null) {
                    final T[] selected = selectRange();
                    if (selected != null) {
                        return selected;
                    }
                    candidates = new InternalUtil.TopCandidates<>(n, comparator);
                    heap = candidates;
                }

                while (!closeRequested && !closed) {
                    if (!offerTop(candidates, TOP_CLOSED_CHECK_INTERVAL)) {
                        break;
                    }
                }

                return closed ? (T[]) N.EMPTY_OBJECT_ARRAY : (T[]) candidates.takeArray();
            }

            private void init() {
                // A source or comparison callback can probe this cursor before its candidate buffer is ready.
                checkSelection(initializing);
                initializing = true;
                try {
                    aar = selectTop();
                    to = aar.length;
                    heap = null;
                    initialized = true;

                    if (!closed) {
                        closeSource();
                    }
                } finally {
                    initializing = false;
                }
            }

            // deep review 2026-11-30 (round 9, B3): this stream has been read completely, so it is closed now, before the
            // first element is returned, as sorted()/reversed() close it once they have loaded it and as Seq.top does - not
            // only when the returned stream is closed. Only after a complete read: after a failed read it stays open, so that
            // a retried traversal resumes, and the close handlers of the returned stream close it. Each handler still runs
            // once: the handlers are run-once and a second close() of this stream does nothing. Not called once closed is
            // set: the close of the returned stream closes this stream itself.
            private void closeSource() {
                try {
                    IteratorStream.this.close();
                } finally {
                    if (closed) {
                        // An upstream close handler closed the result before its first read.
                        releaseTop();
                    }
                }
            }
        };

        final MaterializedIterator<T> result = new MaterializedIterator<>(iter);
        return newStream(result, false, null, mergeCloseHandlers(result, closeHandlers(), true));
    }

    // Detach the entire heap or tail in one step while preserving bulk operations.
    private static class MaterializedIterator<R> extends DetachableIterator<R> implements LastSelection {
        MaterializedIterator(final ObjIteratorEx<R> cursor) {
            super(cursor);
        }

        @Override
        public void retainLast() {
            if (hasNext()) {
                final ObjIteratorEx<R> result = active();
                result.advance(result.remainingForCount() - 1);
            }
        }

        @Override
        long remainingForCount() {
            return active().remainingForCount();
        }

        @Override
        int listCapacityAfterProbe() {
            // A selected tail may be larger than an array even though it has no backing buffer.
            return checkedSeriesSize(this, "list");
        }

        @Override
        protected final boolean countFitsInLong() {
            return true;
        }

        @Override
        public List<R> toList() {
            return active().toList();
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return active().supportsFailureAtomicAdvance();
        }

        @Override
        public void advance(final long n) {
            active().advance(n);
        }

        @Override
        public long count() {
            return active().count();
        }

        @Override
        public Object[] toArray() {
            return active().toArray();
        }

        @Override
        public <A> A[] toArray(final A[] array) {
            return active().toArray(array);
        }
    }

    /**
     * Returns a stream that performs the given action on each element as elements are consumed.
     *
     * <p>This is a stateless intermediate operation. The sorted state and comparator are
     * preserved in the returned stream.
     *
     * @param action the action to perform on each element
     * @return a new stream that passes each element through {@code action} before yielding it
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public Stream<T> onEach(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new Transform<T, T>(elements) {
            @Override
            T apply(final T value) {
                action.accept(value);
                return value;
            }
        }, isSorted(), comparator());
    }

    @Override
    public <E extends Exception, E2 extends Exception> void forEach(final Throwables.Consumer<? super T, E> action, final Throwables.Runnable<E2> onComplete)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(action, cs.action);
        checkArgNotNull(onComplete, cs.onComplete);

        try {
            // A typed loop lets the JVM inline flatMap reads even when the general loop sees many iterator types.
            if (elements instanceof final FlatMappedObjIterator<T> mapped) {
                while (mapped.hasNext()) {
                    action.accept(mapped.next());
                }
            } else if (elements instanceof final CollectionMappedObjIterator<T> grouped) {
                while (grouped.hasNext()) {
                    action.accept(grouped.next());
                }
            } else {
                while (elements.hasNext()) {
                    action.accept(elements.next());
                }
            }

            onComplete.run();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <U, E extends Exception, E2 extends Exception> void forEach(final Throwables.Function<? super T, ? extends Iterable<? extends U>, E> flatMapper,
            final Throwables.BiConsumer<? super T, ? super U, E2> action) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(action, cs.action);

        Iterable<? extends U> c = null;
        T next = null;

        try {
            while (elements.hasNext()) {
                next = elements.next();
                c = flatMapper.apply(next);

                if (c != null) {
                    for (final U u : c) {
                        action.accept(next, u);
                    }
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
    public <T2, T3, E extends Exception, E2 extends Exception, E3 extends Exception> void forEach(
            final Throwables.Function<? super T, ? extends Iterable<T2>, E> flatMapper,
            final Throwables.Function<? super T2, ? extends Iterable<T3>, E2> flatMapper2,
            final Throwables.TriConsumer<? super T, ? super T2, ? super T3, E3> action) throws IllegalStateException, IllegalArgumentException, E, E2, E3 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(flatMapper2, cs.flatMapper2);
        checkArgNotNull(action, cs.action);

        Iterable<T2> c2 = null;
        Iterable<T3> c3 = null;
        T next = null;

        try {
            while (elements.hasNext()) {
                next = elements.next();
                c2 = flatMapper.apply(next);

                if (c2 != null) {
                    for (final T2 t2 : c2) {
                        c3 = flatMapper2.apply(t2);

                        if (c3 != null) {
                            for (final T3 t3 : c3) {
                                action.accept(next, t2, t3);
                            }
                        }
                    }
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
    public <E extends Exception> void forEachPair(final int increment, final Throwables.BiConsumer<? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 2;

        try {
            // deep review 2026-11-30 (round 14, H5): a gap skip that runs into the end of the source ends the loop: the
            // source is not asked again (it was asked once more, so a source that reports its end once and then delivers
            // more went on after the gap: [0..4] with the end reported at 3 gave (0,1)(3,4) for increment 4). The skip has
            // to tell that it stopped short: an upstream whose advance(n) is the inherited next() loop (map, filter ...;
            // looked up once) is walked by the same hasNext()/next() calls, counted, in a loop of its own
            // (forEachPairWalkingGaps); any other upstream by advanceReportingEnd(n), its own advance(n), which
            // tells it for the wrapper of a plain iterator (Stream.of(Iterator)) and is asked hasNext() as before
            // otherwise (an array, a sorted or a skip stage, ...). Two loops, not a branch between the two skips inside
            // one: with that branch forEachPair(4, ..) over Stream.of(iterator) measured 11-17% slower than r169.
            if (increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT) {
                forEachPairWalkingGaps(increment - windowSize, action);
                return;
            }

            boolean isFirst = true;
            T prev = null;

            // deep review 2026-11-30 (round 5, S-9): as Seq.forEachPair. A window that could not be filled is the last one:
            // the loop ends there instead of asking a source again that has already reported its end (a source that
            // reports the end once and then delivers more made this emit (a,null)(null,b)(b,c).., which are not windows
            // of sliding(2, increment)), and the gap between two windows is skipped by one advance(), so an upstream
            // with a bulk advance (array-backed, sorted, skip ...) does not read the skipped elements.
            while (elements.hasNext()) {
                if (increment > windowSize && !isFirst) {
                    if (elements.advanceReportingEnd(increment - windowSize) || !elements.hasNext()) {
                        break;
                    }
                }

                if (increment == 1) {
                    final T a = isFirst ? elements.next() : prev;
                    final boolean hasB = elements.hasNext();
                    prev = hasB ? elements.next() : null;
                    action.accept(a, prev);

                    if (!hasB) {
                        break;
                    }
                } else {
                    final T a = elements.next();
                    final boolean hasB = elements.hasNext();
                    action.accept(a, hasB ? elements.next() : null);

                    if (!hasB) {
                        break;
                    }
                }

                isFirst = false;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * {@code forEachPair(increment, action)} with a gap ({@code increment > 2}) over an upstream whose
     * {@code advance(n)} is the inherited {@code next()} loop: each gap is walked by the same {@code hasNext()}/{@code next()}
     * calls, counted, and a walk that runs into the end ends the loop without asking the upstream again. The caller
     * closes the stream.
     */
    // deep review 2026-11-30 (round 14, H5): see forEachPair(int, BiConsumer). The walk is written out here rather than
    // called as elements.walkReportingEnd(gap): Stream.of(iterator).map(..).forEachPair(4, ..) measured 1.10x of r169
    // instead of 1.18x, forEachPair(64, ..) 0.45x instead of 1.0x.
    private <E extends Exception> void forEachPairWalkingGaps(final int gap, final Throwables.BiConsumer<? super T, ? super T, E> action) throws E {
        boolean isFirst = true;

        while (elements.hasNext()) {
            if (!isFirst) {
                int rest = gap;

                while (rest > 0 && elements.hasNext()) {
                    elements.next();
                    rest--;
                }

                if (rest > 0 || !elements.hasNext()) {
                    break;
                }
            }

            final T a = elements.next();
            final boolean hasB = elements.hasNext();
            action.accept(a, hasB ? elements.next() : null);

            if (!hasB) {
                break;
            }

            isFirst = false;
        }
    }

    /**
     * {@code forEachTriple(increment, action)} with a gap ({@code increment > 3}) over an upstream whose
     * {@code advance(n)} is the inherited {@code next()} loop: see {@link #forEachPairWalkingGaps(int, Throwables.BiConsumer)}.
     */
    // deep review 2026-11-30 (round 14, H5): see forEachPair(int, BiConsumer).
    private <E extends Exception> void forEachTripleWalkingGaps(final int gap, final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws E {
        boolean isFirst = true;

        while (elements.hasNext()) {
            if (!isFirst) {
                int rest = gap;

                while (rest > 0 && elements.hasNext()) {
                    elements.next();
                    rest--;
                }

                if (rest > 0 || !elements.hasNext()) {
                    break;
                }
            }

            final T a = elements.next();
            final boolean hasB = elements.hasNext();
            final T b = hasB ? elements.next() : null;
            final boolean hasC = hasB && elements.hasNext();
            final T c = hasC ? elements.next() : null;
            action.accept(a, b, c);

            if (!hasC) {
                break;
            }

            isFirst = false;
        }
    }

    @Override
    public <E extends Exception> void forEachTriple(final int increment, final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 3;

        try {
            // deep review 2026-11-30 (round 14, H5): a gap skip that runs into the end of the source ends the loop; see
            // forEachPair above.
            if (increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT) {
                forEachTripleWalkingGaps(increment - windowSize, action);
                return;
            }

            boolean isFirst = true;
            T prev = null;
            T prev2 = null;

            // deep review 2026-11-30 (round 5, S-9): as Seq.forEachTriple. A window that could not be filled is the last
            // one (a missing second element is never followed by a read for the third), and the gap between two windows
            // is skipped by one advance(): see forEachPair above.
            while (elements.hasNext()) {
                if (increment > windowSize && !isFirst) {
                    if (elements.advanceReportingEnd(increment - windowSize) || !elements.hasNext()) {
                        break;
                    }
                }

                if (increment == 1) {
                    final T a = isFirst ? elements.next() : prev2;
                    final boolean hasB = !isFirst || elements.hasNext();
                    prev2 = isFirst ? (hasB ? elements.next() : null) : prev;
                    final boolean hasC = hasB && elements.hasNext();
                    prev = hasC ? elements.next() : null;
                    action.accept(a, prev2, prev);

                    if (!hasC) {
                        break;
                    }
                } else if (increment == 2) {
                    final T a = isFirst ? elements.next() : prev;
                    final boolean hasB = elements.hasNext();
                    final T b = hasB ? elements.next() : null;
                    final boolean hasC = hasB && elements.hasNext();
                    prev = hasC ? elements.next() : null;
                    action.accept(a, b, prev);

                    if (!hasC) {
                        break;
                    }
                } else {
                    final T a = elements.next();
                    final boolean hasB = elements.hasNext();
                    final T b = hasB ? elements.next() : null;
                    final boolean hasC = hasB && elements.hasNext();
                    final T c = hasC ? elements.next() : null;
                    action.accept(a, b, c);

                    if (!hasC) {
                        break;
                    }
                }

                isFirst = false;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    // A split has at most two children. Hold both until the destination is built and
    // the outer stream has closed. A failing generator, copy or close cannot hand
    // the tail to the caller, so release it and suppress cleanup failures on the cause.
    final <R> R materializeParts(final Function<List<T>, R> finish) {
        final List<T> parts = new ArrayList<>(2);
        try {
            while (elements.hasNext()) {
                parts.add(elements.next());
            }
            final R result = finish.apply(parts);
            close();
            return result;
        } catch (final Throwable failure) {
            if (ownsSplitParts(elements)) {
                for (final T part : parts) {
                    ((Stream<?>) part).closeAfterFailure(failure);
                }
            }
            closeAfterFailure(failure);
            throw failure;
        }
    }

    @Override
    protected Object[] toArray(final boolean closeStream) throws IllegalStateException {
        assertNotClosed();

        if (closeStream && hasSplitParts(elements)) {
            return materializeParts(List::toArray);
        }

        try {
            return elements.toArray(N.EMPTY_OBJECT_ARRAY);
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
     * Collects all elements of this stream into a {@link List}, in encounter order.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return a mutable {@link List} containing all stream elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SuppressWarnings("unchecked")
    @Override
    public List<T> toList() throws IllegalStateException {
        assertNotClosed();

        if (hasSplitParts(elements)) {
            return materializeParts(Function.identity());
        }

        try {
            return elements.toList();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    private SeriesOrder<T> rangeOrder() {
        return elements instanceof SeriesOrder<T> order ? order : SeriesOrder.linearOrder(((BoxedSeries<T>) elements).source);
    }

    final boolean useSeriesMembership() {
        if (!(elements instanceof SeriesOrder<?>) && (!(elements instanceof BoxedSeries<?> || elements instanceof RepeatIterator<?>)
                || elements.remainingForCount() < SCAN_CLOSED_CHECK_INTERVAL)) {
            return false;
        }
        final IteratorEx<?> values = seriesValues();
        return (isRange(values) || isPlainRepeat(values)) && !isParallel() && !isClosed();
    }

    final boolean matchesSeries(final Collection<T> targets, final boolean all) {
        if (!elements.hasNext()) {
            return false;
        }
        final boolean repeated = isPlainRepeat(seriesValues());
        // Preserve short circuits at the head without building the range index.
        final T first = elements.next();
        if (all ? targets.remove(first) && targets.isEmpty() : targets.contains(first)) {
            return true;
        }
        if (repeated) {
            elements.count();
            return false;
        }

        if (elements.remainingForCount() < Math.max(SCAN_CLOSED_CHECK_INTERVAL, 16L * targets.size())) {
            // A small range or a large query is cheaper to scan once than to search for every key.
            while (elements.hasNext()) {
                final T value = elements.next();
                if (all ? targets.remove(value) && targets.isEmpty() : targets.contains(value)) {
                    return true;
                }
            }
            return false;
        }

        // Other views share this position. Stop after the first hit for any, or the last required hit for all.
        final BigInteger distance = rangeOrder().matchDistance(targets, all);
        if (distance == null) {
            skipToTail(elements, 0);
            return false;
        }
        advancePosition(elements, distance, false);
        return true;
    }

    private IteratorEx<?> seriesValues() {
        if (elements instanceof BoxedSeries<?> boxed) {
            return boxed.source;
        }

        return elements instanceof SeriesOrder<?> order ? order.pendingValues() : elements;
    }

    @Override
    public ImmutableList<T> toImmutableList() throws IllegalStateException {
        assertNotClosed();

        if (!(seriesValues() instanceof RepeatIterator<?>)) {
            return super.toImmutableList();
        }

        try {
            final int size = checkedSeriesSize(elements, "list");
            if (size == 0) {
                return ImmutableList.empty();
            }

            final T value = elements.next();
            elements.count();
            return ImmutableList.wrap(Collections.nCopies(size, value));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects all elements of this stream into a {@link Set}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     * Duplicate elements are silently discarded; iteration order of the returned
     * set is unspecified.
     *
     * @return a mutable {@link Set} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<T> toSet() throws IllegalStateException {
        assertNotClosed();

        if (hasSplitParts(elements)) {
            return materializeParts(N::newHashSet);
        }

        return toCollection(N::newHashSet);
    }

    @Override
    public <C extends Collection<T>> C toCollection(final Supplier<? extends C> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = prepareCollection(supplier.get(), elements);

            if (!elements.hasNext()) {
                return result;
            }

            final IteratorEx<?> source = seriesValues();
            final boolean sameReference = source instanceof RepeatIterator<?>;
            if (result.getClass() == CopyOnWriteArrayList.class
                    && (sameReference || source instanceof PrimitiveSeries<?> || source instanceof MaterializedIterator<?>)) {
                // One array publication instead of a full copy after every element.
                result.addAll(elements.toList());
                return result;
            }

            if (result.getClass() == ArrayList.class) {
                if (elements instanceof RepeatIterator<?>) {
                    elements.appendNextBatch((ArrayList<T>) result);
                    return result;
                }

                final int size = elements.listCapacityAfterProbe();
                if (size > 0) {
                    ((ArrayList<?>) result).ensureCapacity(size);
                }
            }

            if (sameReference || source instanceof RepeatedPrimitive<?>) {
                final long size = elements.remainingForCount();
                final long added = InternalUtil.addRepeated(result, elements.next(), size, sameReference);
                if (added > 1) {
                    elements.advance(added - 1);
                }
            } else {
                result.add(elements.next());
            }

            while (elements.hasNext()) {
                result.add(elements.next());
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
    public Multiset<T> toMultiset() throws IllegalStateException {
        assertNotClosed();

        if (hasSplitParts(elements)) {
            return materializeParts(Multiset::create);
        }

        return toCollection(Multiset::new);
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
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
    public <K, V, C extends Collection<V>, M extends Multimap<K, V, C>, E extends Exception, E2 extends Exception> M toMultimap(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Throwables.Function<? super T, ? extends V, E2> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = InternalUtil.checkMultimapDestination(mapFactory.get());
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                result.put(keyMapper.apply(next), valueMapper.apply(next));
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
     * Performs a left fold on the elements of this stream using the given binary operator,
     * returning an Optional containing the result or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator a function that combines the running result with the next element
     * @return an Optional containing the result of folding all elements left-to-right,
     *         or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> foldLeft(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (hasSplitParts(elements) && elements.remainingForCount() == 1) {
                return selectedValue(elements, elements.next());
            }

            T result = elements.next();

            while (elements.hasNext()) {
                result = accumulator.apply(result, elements.next());
            }

            return Optional.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a left fold on the elements of this stream using the given accumulator function
     * and an initial identity value.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the initial accumulation value
     * @param accumulator a function combining the running result with the next element
     * @return the result of folding all elements left-to-right, starting from {@code identity}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public <U> U foldLeft(final U identity, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            U result = identity;

            while (elements.hasNext()) {
                result = accumulator.apply(result, elements.next());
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
     * Performs a right fold on the elements of this stream using the given binary operator.
     * The elements are consumed in reverse order by first reversing the stream.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator the function to combine elements right-to-left
     * @return an Optional containing the result of folding all elements right-to-left,
     *         or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the final reduction result is {@code null}
     */
    @Override
    public Optional<T> foldRight(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        //noinspection resource
        return reversed().foldLeft(accumulator);
    }

    /**
     * Performs a right fold on the elements of this stream using the given accumulator function
     * and an initial identity value.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the initial accumulation value
     * @param accumulator a function combining the running result with the next element right-to-left
     * @return the result of folding all elements right-to-left, starting from {@code identity}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public <U> U foldRight(final U identity, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        //noinspection resource
        return reversed().foldLeft(identity, accumulator);
    }

    /**
     * Performs a reduction on the elements of this stream using the given binary operator,
     * returning an Optional with the result or an empty Optional if the stream is empty.
     * This method delegates to {@link #foldLeft(BinaryOperator)}.
     *
     * <p>This is a terminal operation.
     *
     * @param accumulator the associative, non-interfering, stateless function used to reduce
     *                    elements
     * @return an Optional describing the reduction result, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> reduce(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return foldLeft(accumulator);
    }

    /**
     * Performs a reduction on the elements of this stream using the given identity value,
     * accumulator function, and combiner. In sequential mode the combiner is not used.
     * This method delegates to {@link #foldLeft(Object, BiFunction)}.
     *
     * <p>This is a terminal operation.
     *
     * @param <U> the type of the accumulated result
     * @param identity the identity value for the accumulation function
     * @param accumulator a function to integrate a stream element into the running result
     * @param combiner a function to combine two partial results (unused in sequential mode)
     * @return the result of accumulating all elements with {@code accumulator}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} or {@code combiner} is {@code null}.
     */
    @Override
    public <U> U reduce(final U identity, final BiFunction<? super U, ? super T, U> accumulator, final BinaryOperator<U> combiner)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        return foldLeft(identity, accumulator);
    }

    /**
     * Performs a mutable reduction on the elements of this stream using the given supplier,
     * accumulator, and combiner functions.
     *
     * <p>This is a terminal operation. The stream is closed after this call. In sequential
     * mode the combiner is not invoked.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the result container
     * @param combiner a function that merges two result containers (unused in sequential mode)
     * @return the populated result container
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

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                accumulator.accept(result, elements.next());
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
     * Performs a mutable reduction on the elements of this stream using a {@link Collector}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <R> the type of the result
     * @param collector the {@link Collector} describing the reduction; must not be {@code null}
     * @return the result of the collection
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collector} is {@code null}
     */
    @Override
    public <R> R collect(final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collector, cs.collector);

        // Accessors may execute user code and must share the traversal's cleanup path.
        try {
            final Supplier<?> supplier = collector.supplier();
            final BiConsumer<Object, ? super T> accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            final boolean identityFinish = isIdentityFinish(collector);
            final Function<Object, R> finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
            final Object container = supplier.get();

            while (elements.hasNext()) {
                accumulator.accept(container, elements.next());
            }

            // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
            // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
            return identityFinish ? (R) container : finisher.apply(container);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a stream consisting of the last {@code n} elements of this stream.
     * If this stream contains fewer than {@code n} elements, all elements are returned.
     *
     * <p>This is a stateful intermediate operation that buffers up to {@code n} elements
     * from the tail of the underlying iterator. A direct {@code count()} on an untouched tail
     * can count the source without buffering the tail. An upstream {@code mapFirst} or {@code onFirst}
     * callback still runs on the first input. Placing either operation after {@code takeLast}
     * requires finding the first element of the tail and can require buffering.</p>
     *
     * @param n the maximum number of trailing elements to include; must be non-negative
     * @return a new stream containing at most the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #skipLast(int)
     */
    @Override
    public Stream<T> takeLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n > 0 && hasSplitParts(elements)) {
            return bufferParts(n, null);
        }
        return n == 0 ? limit(0) : tail(n, false, isSorted());
    }

    // A split has at most two children. A permutation or tail selection closes
    // the outer split after loading, before returning either child.
    final Stream<T> bufferParts(final int n, final BooleanSupplier swap) {
        return bufferParts(n, swap, null, false);
    }

    final Stream<T> bufferParts(final int n, final BooleanSupplier swap, final Comparator<? super T> order, final boolean top) {
        final PartBuffer<T> buffer = new PartBuffer<>(this, n, swap, order, top);
        final Deque<LocalRunnable> handlers = mergeCloseHandlers(buffer, closeHandlers(), true);
        if (order != null) {
            return newStream(buffer, !top, top ? null : order, handlers);
        }
        return newStream(buffer, swap == null && isSorted(), swap == null ? comparator() : null, handlers);
    }

    /**
     * Holds at most two child streams for an operation that must select or reorder split results.
     * A child still owned by this buffer needs closing if it is discarded or the operation fails.
     * Once a callback can retain a child, ownership has escaped even if the callback throws.
     *
     * <p>A comparator sees both children together. A key mapper sees one at a time, so failure on
     * the first key must leave the other child available for cleanup. Gathered children survive
     * a retryable failure while probing their parent.
     *
     * @param <E> the split result type
     */
    static final class PartBuffer<E> extends HeldParts<E> {
        private final Stream<?>[] parts = new Stream<?>[2];
        private final int limit;
        private final boolean top;
        private IteratorStream<E> source;
        private BooleanSupplier swap;
        private Comparator<? super E> order;
        private int size;
        private int index;
        private boolean byKey;
        private boolean reading;

        PartBuffer() {
            this(null, 2, null, null, false);
        }

        PartBuffer(final IteratorStream<E> source, final int limit, final BooleanSupplier swap, final Comparator<? super E> order, final boolean top) {
            this.source = source;
            this.limit = limit;
            this.swap = swap;
            this.order = order;
            this.top = top;
        }

        // Only the private comparator tracks ownership. The stream's comparator can be
        // reused by downstream stages and must not capture the buffer or its source.
        Stream<E> sortBy(final Comparator<? super E> comparator, final Comparator<? super E> keyOrder) {
            order = keyOrder;
            byKey = true;
            return source.newStream(this, true, comparator, mergeCloseHandlers(this, source.closeHandlers(), true));
        }

        // A key mapper can fail after seeing just one of the two children. Keep its
        // sibling until the next invocation so close() can still reclaim it on failure.
        // If the first lookup closed this stage, the second returns a neutral key and
        // skips the callback. The comparison result is discarded in that case.
        synchronized boolean expose(final E part) {
            if (closed) {
                return false;
            }
            deliver(part);
            return true;
        }

        // Keep a partly read prefix available for retry. The next hasNext() can close
        // a buffered upstream and throw, even when all its values have already arrived.
        int gather(final ObjIteratorEx<E> elements, final int max) {
            while (!closed && size < max && elements.hasNext()) {
                final Stream<?> part = (Stream<?>) elements.next();
                final boolean owned = ownsSplitParts(elements);
                synchronized (this) {
                    if (!closed) {
                        parts[size++] = part;
                        if (owned) {
                            hold(part);
                        } else {
                            markObserved();
                        }
                        continue;
                    }
                }
                if (owned) {
                    part.close();
                }
            }
            return size;
        }

        private void load() {
            final IteratorStream<E> input = source;
            if (input == null || closed) {
                return;
            }
            checkSelection(reading);
            reading = true;
            try {
                final ObjIteratorEx<E> elements = input.elements;
                if (limit == 1 && !top && elements.remainingForCount() == 2) {
                    elements.advance(1);
                }
                gather(elements, Integer.MAX_VALUE);

                // top compares during selection, whereas sorted and shuffled first close
                // their materialized input. Preserve that order for source close callbacks.
                if (top) {
                    reorder();
                }
                input.close();
                if (!top) {
                    reorder();
                }
                forgetSource();
            } finally {
                reading = false;
            }
        }

        @SuppressWarnings("unchecked")
        private void reorder() {
            final Comparator<? super E> comparator;
            final BooleanSupplier reverse;
            final boolean standardOrder;
            final E first;
            final E second;
            synchronized (this) {
                if (closed || size != 2) {
                    return;
                }
                comparator = order;
                reverse = swap;
                first = (E) parts[0];
                second = (E) parts[1];
                standardOrder = comparator != null && isStandardOrder(comparator);
                if (comparator != null && !standardOrder && !byKey) {
                    markObserved(); // either argument can escape, even when the comparison fails
                }
            }

            final boolean exchange;
            try {
                if (comparator == null) {
                    exchange = reverse != null && reverse.getAsBoolean();
                } else if (standardOrder) {
                    // Neither split child implements Comparable. A repeatedly failing JVM cast
                    // can reuse an exception with suppression disabled and lose a cleanup failure.
                    throw new ClassCastException("Split streams have no natural ordering");
                } else {
                    final int result = comparator.compare(second, first);
                    exchange = top && limit == 1 ? result > 0 : result < 0;
                }
            } catch (final Throwable failure) {
                // As in the general top heap, a failed insertion keeps the first candidate.
                if (top) {
                    synchronized (this) {
                        parts[1] = null;
                        size = 1;
                    }
                }
                throw failure;
            }
            synchronized (this) {
                if (closed) {
                    return;
                }
                if (byKey) {
                    markObserved();
                }
                if (exchange) {
                    N.swap(parts, 0, 1);
                }
                if (top && limit == 1) {
                    parts[1] = null;
                    size = 1;
                }
            }
        }

        @Override
        long remainingForCount() {
            load();
            return closed ? 0 : size - index;
        }

        @Override
        public boolean hasNext() {
            return remainingForCount() > 0;
        }

        @Override
        @SuppressWarnings("unchecked")
        public E next() {
            load();
            synchronized (this) {
                if (closed || index == size) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final E part = (E) parts[index];
                parts[index++] = null;
                deliver(part);
                return part;
            }
        }

        @Override
        public void advance(final long distance) {
            if (distance > 0) {
                discard(distance);
            }
        }

        private long discard(final long distance) {
            load();
            synchronized (this) {
                if (closed) {
                    return 0;
                }
                final int skipped = (int) Math.min(size - index, distance);
                // Release an unneeded prefix and its potentially large array at once.
                Arrays.fill(parts, index, index + skipped, null);
                index += skipped;
                return skipped;
            }
        }

        @Override
        public long count() {
            return discard(2);
        }

        @Override
        protected long countForTerminal() {
            final IteratorStream<E> input = source;
            if (input == null || closed || swap != null || order != null || size > 0) {
                return count();
            }
            checkSelection(reading);
            reading = true;
            try {
                return input.elements.countForTerminal(0, limit);
            } finally {
                reading = false;
                forgetSource();
            }
        }

        private void forgetSource() {
            source = null;
            swap = null;
            order = null;
        }

        @Override
        void detach() {
            forgetSource();
            parts[0] = null;
            parts[1] = null;
        }
    }

    private Stream<T> tail(final int n, final boolean top, final boolean sorted) {
        final ObjIteratorEx<T> elements = rangeInput();
        final ObjIteratorEx<T> resultIter = new TailCountCursor<>() { //NOSONAR
            @Override
            public Iterator<?> selectedInput() {
                return initialized || closed ? null : elements;
            }

            private ObjIteratorEx<T> compact;
            private int cursor;
            private boolean initialized;

            @Override
            public boolean hasNext() {
                if (!closed && !initialized) {
                    init();
                }
                return !closed && (compact == null ? window != null : compact.hasNext());
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (compact != null) {
                    return compact.next();
                }

                // Read and clear the owned slot together. A partially drained ring can outlive the source.
                final T result = window.set(slot(cursor++), null);
                if (cursor == window.size()) {
                    window = null;
                }
                return result;
            }

            // Split the index before adding head so a large wrapped ring cannot overflow an int.
            private int slot(final int index) {
                final int suffix = window.size() - head;
                return index < suffix ? head + index : index - suffix;
            }

            @Override
            long remainingForCount() {
                if (closed) {
                    return 0;
                }
                if (compact != null) {
                    return compact.remainingForCount();
                }
                return !initialized ? -1 : window == null ? 0 : window.size() - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return closed || initialized;
            }

            @Override
            public void advance(final long distance) {
                if (distance > 0 && hasNext()) {
                    if (compact != null) {
                        compact.advance(distance);
                    } else if (distance >= window.size() - cursor) {
                        window = null;
                    } else {
                        final int end = cursor + (int) distance;
                        while (cursor < end) {
                            window.set(slot(cursor++), null);
                        }
                    }
                }
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0;
                }
                if (compact != null) {
                    return compact.count();
                }
                final long remaining = window.size() - cursor;
                window = null;
                return remaining;
            }

            @Override
            public List<T> toList() {
                if (!hasNext()) {
                    return new ArrayList<>(0);
                }

                if (compact != null) {
                    return compact.toList();
                }
                final List<T> result;
                if (cursor == 0) {
                    // The private ring is already a mutable list. Rotate only when transferring it.
                    Collections.rotate(window, -head);
                    result = window;
                } else {
                    result = new ArrayList<>(window.size() - cursor);
                    for (int i = cursor; i < window.size(); i++) {
                        result.add(window.get(slot(i)));
                    }
                }

                window = null;
                return result;
            }

            @Override
            public Object[] toArray() {
                return toArray(N.EMPTY_OBJECT_ARRAY);
            }

            @Override
            public <A> A[] toArray(final A[] target) {
                N.requireNonNull(target, cs.a);
                if (!hasNext()) {
                    return ObjIteratorEx.empty().toArray(target);
                }

                if (compact != null) {
                    return compact.toArray(target);
                }
                final int size = window.size() - cursor;
                final A[] result;
                if (head == 0 && cursor == 0) {
                    result = window.toArray(target);
                } else {
                    result = arrayTarget(target, size);
                    final Object[] out = result;
                    for (int i = 0; i < size; i++) {
                        out[i] = window.get(slot(cursor + i));
                    }
                    nullTerminate(result, size);
                }

                // Leave the cursor intact if a typed target rejected a value.
                window = null;
                return result;
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                return closed || initialized || (window == null && probe(elements, ObjIteratorEx::preservesCallbacksOnCount));
            }

            @Override
            protected boolean countFitsInLong() {
                return true; // at most n elements, regardless of the size of the source
            }

            // Only a terminal count can discard the window on a failed read. The iterator's
            // ordinary count() keeps the partial tail available for a retry through init().
            @Override
            protected long countForTerminal() {
                if (closed) {
                    return 0;
                }

                // The heap path publishes candidates before closing the source, even on count().
                // A close handler can read those values. Only the original sorted shortcut can count directly.
                if (initialized || window != null || (top && (!sorted || !(elements instanceof DirectSelection)))) {
                    return count();
                }

                checkSelection(selecting);
                selecting = true;
                final long total;
                try {
                    if (rangeReady(elements)) {
                        final Iterator<?> input = elements.inputForTailCount();
                        total = input == null ? countWithTail(elements, 0, n, this, null) : countTailInput(input, 0, null, n);
                    } else {
                        total = 0;
                    }
                } finally {
                    selecting = false;
                    initialized = true;
                }

                if (!closed) {
                    // deep review 2026-11-30 (round 9, B3): this stream has been read completely: close it now, as init() does.
                    IteratorStream.this.close();
                }

                return closed ? 0 : total;
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true; // written last, see closeRequested
            }

            // For callback-bearing sources, overwrite the oldest slot in a ring once it holds n elements.
            private ArrayList<T> window;
            private int head;

            private void init() {
                checkSelection(selecting);
                selecting = true;
                try {
                    loadTail();
                } finally {
                    selecting = false;
                }
            }

            private void loadTail() {
                if (elements instanceof RepeatIterator<?> || elements instanceof BoxedSeries<?> || elements instanceof SeriesOrder<?>) {
                    if (rangeReady(elements) && elements.hasNext() && !closed) {
                        long size = elements.remainingForCount();
                        while (size > n) {
                            // A full long range spans more than two signed long distances.
                            elements.advance(size - n);
                            size = elements.remainingForCount();
                        }

                        if (elements instanceof BoxedSeries<?> && size <= 8) {
                            // A tiny tail can use the existing ring without building a separate position map.
                            window = new ArrayList<>((int) size);
                            fillTail((int) size);
                        } else {
                            compact = SeriesOrder.detachTail(elements);
                        }
                    }
                } else {
                    readWindow();
                }

                // Publish before closing. A close handler may read or close this result.
                initialized = true;
                if (!closed) {
                    IteratorStream.this.close();
                }
            }

            private void readWindow() {
                // Keep a partial tail across retries after a failed source read.
                if (window == null) {
                    window = new ArrayList<>(Math.min(n, 16));
                }

                // The first pulls select a lazy source and may discharge a first-value hook.
                // Once an exact seek is possible, leave the whole tail for normal reads, including
                // any final callback. Retain a partial ring until each replacement has succeeded.
                int batch = 1;
                while (!closeRequested && fillTail(batch)) {
                    if (!closeRequested) {
                        final BigInteger size = positionSize(elements, true);
                        if (size != null) {
                            final BigInteger keep = BigInteger.valueOf(n);
                            if (size.compareTo(keep) > 0) {
                                advancePosition(elements, size.subtract(keep), true);
                            }
                        }
                        // A concatenation can make another run available after the next read.
                        batch = Math.min(TOP_CLOSED_CHECK_INTERVAL, batch * 2);
                    }
                }

                if (closed || window.isEmpty()) {
                    window = null;
                }
            }

            // deep review 2026-11-30 (round 9): pulls at most maxPulls elements into the tail. Returns false once the source
            // is exhausted or this iterator is closed, so that init() reads the volatile closeRequested between calls only.
            private boolean fillTail(final int maxPulls) {
                for (int k = 0; k < maxPulls; k++) {
                    if (!elements.hasNext() || closed) {
                        return false;
                    }

                    // A failed pull can be the last one. Evict only after accepting its replacement.
                    final T next = elements.next();

                    if (closed) {
                        return false;
                    }

                    if (window.size() >= n) {
                        window.set(head, next);

                        if (++head == n) {
                            head = 0;
                        }
                    } else {
                        window.add(next);
                    }
                }

                return true;
            }
        };

        final TailIterator<T> result = new TailIterator<>(resultIter);
        return newStream(result, sorted, sorted ? comparator() : null, mergeCloseHandlers(result, closeHandlers(), true));
    }

    // Only terminal counting may discard the window on failure. Ordinary iteration stays retryable.
    private static final class TailIterator<R> extends MaterializedIterator<R> implements SelectedInput {
        TailIterator(final ObjIteratorEx<R> cursor) {
            super(cursor);
        }

        @Override
        public Iterator<?> selectedInput() {
            return active();
        }

        @Override
        protected boolean preservesCallbacksOnCount() {
            return active().preservesCallbacksOnCount();
        }

        @Override
        protected long countForTerminal() {
            return active().countForTerminal();
        }
    }

    // Represent the lookahead by positions. A separate reader of the same cursor can remove
    // elements between calls, so the pending values are not necessarily contiguous.
    private static final class SeriesLookahead<E> implements WidePosition {
        private record Gap(long start, long length) {
        }

        private final ObjIteratorEx<E> source;
        private final boolean repeated;
        private long oldest;
        private long boundary;
        private ArrayDeque<Gap> gaps;

        static boolean supports(final ObjIteratorEx<?> input) {
            if (input instanceof RepeatIterator<?> || input instanceof SeriesOrder<?>) {
                return true;
            }

            if (input instanceof BoxedSeries<?> boxed) {
                // Only these arithmetic ranges can reconstruct earlier positions from the current one.
                final PrimitiveSeries<?> series = boxed.source;
                return series instanceof RepeatedPrimitive<?> || isRange(series);
            }

            return false;
        }

        SeriesLookahead(final ObjIteratorEx<E> input, final int width) {
            source = input;
            final IteratorEx<?> values = input instanceof SeriesOrder<E> order ? order.values() : input instanceof BoxedSeries<E> boxed ? boxed.source : input;
            repeated = values instanceof RepeatIterator<?> || values instanceof RepeatedPrimitive<?>;
            oldest = position();
            source.advance(width);
            boundary = position();
        }

        // Negating the unsigned remainder gives increasing positions, even over the full
        // 2^64 long domain. Every live buffered element precedes the final wrap to zero.
        private long position() {
            if (source instanceof SeriesOrder<E> order) {
                return -order.remainingBits();
            }
            return source instanceof BoxedSeries<E> boxed && boxed.source instanceof LongStream.RangeIterator range ? -range.remainingBits()
                    : -source.remainingForCount();
        }

        E next() {
            if (repeated) {
                return source.next();
            }

            final long cursor = position();
            final long offset = oldest - cursor;
            final E first = source instanceof SeriesOrder<E> order ? order.values().boxedAt(order.remainingIndex(offset))
                    : ((BoxedSeries<E>) source).source.boxedAt(offset);

            source.advance(1);
            move(cursor, 1);
            return first;
        }

        @Override
        public BigInteger wideSize() {
            return directSize(source);
        }

        @Override
        public void advanceWide(final BigInteger count) {
            if (count.signum() <= 0) {
                return;
            }
            final long cursor = position();
            advancePosition(source, count, false);
            if (!repeated) {
                move(cursor, count.longValue());
            }
        }

        private void move(final long cursor, final long count) {
            if (boundary != cursor) {
                if (gaps == null) {
                    gaps = new ArrayDeque<>();
                }
                gaps.addLast(new Gap(boundary, cursor - boundary));
            }

            boundary = cursor + count;
            oldest += count;
            if (gaps != null) {
                while (!gaps.isEmpty() && Long.compareUnsigned(oldest, gaps.getFirst().start()) >= 0) {
                    oldest += gaps.removeFirst().length();
                }
                if (gaps.isEmpty()) {
                    gaps = null;
                }
            }
        }
    }

    /**
     * Returns a stream that excludes the last {@code n} elements of this stream.
     * If {@code n == 0}, all elements are included. Direct ranges and repetitions
     * track unread positions. Other sources use a sliding buffer of size {@code n}.
     *
     * <p>This is a stateful intermediate operation. It holds up to {@code n} elements, releasing each
     * as soon as another {@code n} elements have arrived. A direct {@code count()} can use the
     * source count without buffering the lookahead. An upstream {@code mapFirst} or {@code onFirst}
     * callback still runs on the first input.</p>
     *
     * @param n the number of trailing elements to skip; must be non-negative
     * @return a new stream without the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #takeLast(int)
     */
    @Override
    public Stream<T> skipLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return newStream(elements, isSorted(), comparator());
        }

        if (hasSplitParts(elements)) {
            return n == 1 ? firstPart(elements, true) : limit(0);
        }

        final ObjIteratorEx<T> elements = rangeInput();
        final class SkipLastCursor extends TailCountCursor<T> implements LastSelection {
            @Override
            public void retainLast() {
                if (SeriesLookahead.supports(elements) && hasNext()) {
                    final SeriesLookahead<T> pending = lookahead;
                    if (pending != null) {
                        pending.advanceWide(pending.wideSize().subtract(BigInteger.ONE));
                    }
                }
            }

            @Override
            public Iterator<?> selectedInput() {
                return closed ? null : elements;
            }

            @Override
            boolean tryDrainSplitTail() {
                if (closed || !probe(elements, IteratorStream::compactTailSource)) {
                    return false;
                }
                countForTerminal(0, 0);
                return true;
            }

            // ArrayDeque rejects null, so keep the private NONE sentinel until delivery.
            private Deque<Object> deque;
            private SeriesLookahead<T> lookahead;
            private WidePosition tailPosition;

            private int buffered() {
                return lookahead != null ? n : deque == null ? 0 : deque.size();
            }

            @Override
            WidePosition wideSeekPosition() {
                if (closed || selecting) {
                    return null;
                }
                if (lookahead != null) {
                    return lookahead;
                }
                if (deque == null || deque.size() != n) {
                    return null;
                }
                if (tailPosition == null) {
                    tailPosition = new PrefixPosition() {
                        @Override
                        public ObjIteratorEx<?> unboundedInput() {
                            return elements;
                        }

                        @Override
                        public BigInteger wideSize(final boolean reserveLast) {
                            return positionSize(elements, reserveLast);
                        }

                        @Override
                        public void advanceKnown(final BigInteger count, final boolean reserveLast) {
                            final Deque<Object> q = deque;
                            if (closed || q == null) {
                                return;
                            }
                            checkSelection(selecting);
                            selecting = true;
                            try {
                                // Preserve the lookahead seen by an alias of the source. Keep
                                // the old queue intact until the long seek has succeeded.
                                final BigInteger width = BigInteger.valueOf(n);
                                if (count.compareTo(width) > 0) {
                                    advancePosition(elements, count.subtract(width), reserveLast);
                                }
                                final int refill = count.min(width).intValue();
                                for (int i = 0; i < refill && !closed; i++) {
                                    final T next = elements.next();
                                    q.removeFirst();
                                    q.offerLast(next == null ? NONE : next);
                                }
                            } finally {
                                selecting = false;
                            }
                        }
                    };
                }
                return tailPosition;
            }

            @Override
            long skipBufferedResults(final long limit) {
                return skipPosition(wideSeekPosition(), limit, false);
            }

            @Override
            long skipBeforeLast(final long limit) {
                return skipPosition(wideSeekPosition(), limit, true);
            }

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return counting || SeriesLookahead.supports(elements) ? null : this;
            }

            @Override
            public void advance(final long distance) {
                // A deque seek still refills up to n values. Keep short skips on the simple loop.
                if (distance <= Math.max(n, 16) && !SeriesLookahead.supports(elements)) {
                    super.advance(distance);
                } else {
                    advanceBuffered(distance, null, false);
                }
            }

            @Override
            protected boolean advanceReportingEnd(final long distance) {
                return advanceBuffered(distance, null, false) > 0;
            }

            // The buffered tail belongs to the input. Count only values the caller
            // actually skipped so a failed refill can resume at the same boundary.
            @Override
            void advanceResumably(final long distance, final long[] left) {
                if (advanceBuffered(distance, left, false) > 0) {
                    left[0] = END_OF_SOURCE;
                }
            }

            @Override
            public long count() {
                if (!SeriesLookahead.supports(elements)) {
                    return super.count();
                }
                if (!hasNext()) {
                    return 0;
                }
                final long count = elements.count();
                lookahead = null;
                return count;
            }

            @Override
            int listCapacityAfterProbe() {
                return lookahead == null ? -1 : checkedSeriesSize(elements, "list");
            }

            @Override
            public List<T> toList() {
                if (!SeriesLookahead.supports(elements)) {
                    return super.toList();
                }
                if (!hasNext()) {
                    return new ArrayList<>();
                }
                final List<T> result = new ArrayList<>(listCapacityAfterProbe());
                do {
                    result.add(next());
                } while (hasNext());
                return result;
            }

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                checkSelection(selecting);
                selecting = true;
                try {
                    return poll();
                } finally {
                    selecting = false;
                }
            }

            private boolean poll() {
                Deque<Object> q = deque;
                if (q == null) {
                    if (lookahead != null || SeriesLookahead.supports(elements)) {
                        if (lookahead == null) {
                            if (!rangeReady(elements) || !elements.hasNext() || closed) {
                                return false;
                            }
                            lookahead = new SeriesLookahead<>(elements, n);
                        }

                        if (!closed && elements.hasNext()) {
                            return true;
                        }
                        lookahead = null;
                        return false;
                    }
                    deque = q = new ArrayDeque<>();
                }

                int pulled = 0;

                while (!closed && q.size() < n) {
                    // A short source leaves a partial tail. Each later hasNext() still polls it once.
                    // round 9: the volatile closeRequested is read once per TOP_CLOSED_CHECK_INTERVAL (a power of 2) pulls.
                    if (((++pulled & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }
                    final T next = elements.next();
                    if (closed) {
                        q.clear();
                        deque = null;
                        return false;
                    }
                    q.offerLast(next == null ? NONE : next);
                }

                if (closed) {
                    q.clear();
                    deque = null;
                    return false;
                }

                final boolean more = elements.hasNext();
                if (closed) {
                    q.clear();
                    deque = null;
                    return false;
                }

                // At the end of the source the buffered tail is kept (it is never emitted): dropping it made every later
                // hasNext() allocate a new deque and poll the source twice. A later call still asks the source once.
                return more;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                checkSelection(selecting);
                selecting = true;
                try {
                    return readNext();
                } finally {
                    selecting = false;
                }
            }

            @SuppressWarnings("unchecked")
            private T readNext() {
                if (!poll()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final SeriesLookahead<T> series = lookahead;
                if (series != null) {
                    return series.next();
                }

                // deep review 2026-11-30 (round 9): the deque is read before elements.next(), because closeResource() clears
                // the field when an upstream callback closes this stream inside that call. The call then completes with the
                // element hasNext() promised (standing ruling 17, as Seq.skipLast) instead of failing with
                // NoSuchElementException; the element just read is dropped, and the next hasNext() reports no more.
                final Deque<Object> q = deque;

                if (q == null) { // closed by another thread since hasNext() (best effort)
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = elements.next();
                final Object first = q.pollFirst();

                if (closed) {
                    q.clear();
                    deque = null;
                } else {
                    q.offerLast(next == null ? NONE : next);
                }

                return first == NONE ? null : (T) first;
            }

            // Only a terminal count may discard the lookahead. The ordinary iterator count()
            // retains it so a manual traversal can resume after a failed read.
            @Override
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                final long need = (long) n - buffered();
                return !closed && length <= Long.MAX_VALUE - need && probe(elements, input -> input.coversPrefixForCount(length + need));
            }

            @Override
            BigInteger knownSizeForCount() {
                if (closed) {
                    return BigInteger.ZERO;
                }
                final BigInteger size = beforeLastSource(elements).knownSizeForCount();
                final int need = n - buffered();
                return size == null ? null : size.subtract(BigInteger.valueOf(need)).max(BigInteger.ZERO);
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                return true; // countForTerminal itself walks any input that could bypass callbacks
            }

            @Override
            protected boolean countFitsInLong() {
                return closed || probe(elements, ObjIteratorEx::countFitsInLong);
            }

            @Override
            boolean canCountWideCycle() {
                return !closed && probe(elements, ObjIteratorEx::canCountWideCycle);
            }

            @Override
            long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final CycleWindow window) {
                if (closed) {
                    return 0;
                }
                if (wideSkip == null || !canCountWideCycle()) {
                    return -1;
                }
                if (window != null) {
                    checkSelection(selecting);
                    selecting = true;
                    try {
                        final int buffered = deque == null ? 0 : deque.size();
                        final long need = (long) n - buffered;
                        if (retained) {
                            // Keep deque and upstream synchronized when this skipLast cursor is retained:
                            // advance only the exact logical consumption rather than skipping n extra elements.
                            final long known = elements.remainingForCount();
                            if (closed) {
                                return 0;
                            }
                            if (known < 0) {
                                return -1;
                            }
                            final long result;
                            final long consumed;
                            if (known < Long.MAX_VALUE) {
                                final long available = Math.max(0L, known - need);
                                final BigInteger afterSkip = BigInteger.valueOf(available).subtract(wideSkip);
                                if (afterSkip.signum() <= 0) {
                                    result = 0;
                                    consumed = available;
                                } else {
                                    result = afterSkip.min(BigInteger.valueOf(cap)).longValue();
                                    consumed = wideSkip.longValue() + result;
                                }
                            } else {
                                final BigInteger totalNeeded = wideSkip.add(BigInteger.valueOf(cap)).add(BigInteger.valueOf(need));
                                if (totalNeeded.bitLength() >= Long.SIZE) {
                                    return -1;
                                }
                                result = cap;
                                consumed = wideSkip.longValue() + cap;
                            }
                            if (consumed <= buffered) {
                                for (long i = 0; i < consumed; i++) {
                                    deque.pollFirst();
                                }
                            } else {
                                if (deque != null) {
                                    deque.clear();
                                    deque = null;
                                }
                                elements.advance(consumed - buffered);
                            }
                            return closed ? 0 : result;
                        }
                        final long result = countLargeWindow(elements, wideSkip.add(BigInteger.valueOf(need)), cap, window, this);
                        return closed ? 0 : result;
                    } finally {
                        selecting = false;
                    }
                }
                return countForTail(skipped, cap, wideSkip);
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                return countForTail(skipped, cap, null);
            }

            private long countForTail(final long skipped, final long cap, final BigInteger wideSkip) {
                checkSelection(selecting);
                selecting = true;
                try {
                    return countTail(skipped, cap, wideSkip);
                } finally {
                    selecting = false;
                }
            }

            private long countTail(final long skipped, final long cap, final BigInteger wideSkip) {
                if (closed || !rangeReady(elements)) {
                    deque = null;
                    return 0;
                }

                final int buffered = buffered();
                lookahead = null;
                final Deque<Object> q = deque;
                if (q != null) {
                    q.clear();
                    deque = null;
                }

                // Subtract both prefixes before checking for overflow. An unknown iterator must
                // still be walked so its custom count() cannot bypass callbacks or cancellation.
                final long needToSkip = (long) n - buffered;
                final boolean delegate = wideSkip != null || elements.preservesCallbacksOnCount() || buffered > 0 && knownWindowCount(elements);
                final BigInteger prefix = wideSkip != null ? wideSkip : skipped > Long.MAX_VALUE - needToSkip ? BigInteger.valueOf(skipped) : null;
                final long offset = prefix == null ? skipped + needToSkip : 0;
                final BigInteger wideOffset = prefix == null ? null : prefix.add(BigInteger.valueOf(needToSkip));
                final long total = delegate ? countWithTail(elements, offset, cap, this, wideOffset) : countTailInput(elements, offset, wideOffset, cap, true);
                return closed ? 0 : total;
            }

            @Override
            public void closeResource() {
                closed = true;
                deque = null;
                lookahead = null;
                closeRequested = true; // written last, see closeRequested
            }
        }

        final SkipLastCursor iter = new SkipLastCursor();
        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns an Optional containing the minimum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. When the stream is sorted according to the given comparator,
     * the first element is returned in O(1) time. The stream is closed after this call.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the minimum element, or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (hasSplitParts(elements) && isStandardOrder(comparator)) {
            return sorted(comparator).first();
        }

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (hasSplitParts(elements) && elements.remainingForCount() == 1) {
                return selectedValue(elements, elements.next());
            } else if ((isSorted() && isSameComparator(comparator, comparator())) || selectDirectRank(1, comparator, false)) {
                return Optional.of(elements.next());
            }

            T candidate = elements.next();
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                if (comparator.compare(next, candidate) < 0) {
                    candidate = next;
                }
            }

            return Optional.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the maximum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This terminal operation returns the first maximal element. It scans the source unless
     * the rank can be read directly from a boxed primitive range or repetition under natural
     * or reverse order. The stream is closed after this call.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the maximum element, or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (hasSplitParts(elements) && isStandardOrder(comparator)) {
            return sorted(comparator).last();
        }

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (hasSplitParts(elements) && elements.remainingForCount() == 1) {
                return selectedValue(elements, elements.next());
            } else if (selectDirectRank(1, comparator, true)) {
                return Optional.of(elements.next());
            }

            // A sorted iterator can have distinct objects tied for maximum. Returning its last
            // element would discard the first maximal object in encounter order.

            T candidate = elements.next();
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                if (comparator.compare(next, candidate) > 0) {
                    candidate = next;
                }
            }

            return Optional.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    final boolean selectDirectRank(final int rank, final Comparator<?> comparator, final boolean largest) {
        if (elements instanceof SeriesOrder<?> series && series.canSkipComparisons(comparator)) {
            final boolean reverse = comparator == Comparator.reverseOrder() || comparator == REVERSED_COMPARATOR;
            series.retainSortedRank(rank, largest != reverse);
            return true;
        }
        if (elements instanceof RepeatIterator<?> repeat && repeat.canSkipComparisons(comparator)) {
            repeat.retainRank(rank, false);
            return true;
        }
        if (!(elements instanceof BoxedSeries<?> series) || !isStandardOrder(comparator)) {
            return false;
        }

        // Reversing the order of a descending series puts its largest value at the end again.
        final boolean reverse = comparator == Comparator.reverseOrder() || comparator == REVERSED_COMPARATOR;
        final boolean ascending = reverse == series.descending();
        series.retainRank(rank, largest == ascending);
        return true;
    }

    @SuppressWarnings("unchecked")
    @Override
    public Optional<T> kthLargest(final int k, final Comparator<? super T> comparator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgPositive(k, cs.k);
        checkArgNotNull(comparator, cs.comparator);

        if (hasSplitParts(elements) && isStandardOrder(comparator)) {
            return sorted(comparator).reversed().elementAt(k - 1L);
        }

        try {
            if (selectDirectRank(k, comparator, true)) {
                return elements.hasNext() ? Optional.of(elements.next()) : Optional.empty();
            } else if (!elements.hasNext()) {
                return Optional.empty();
            } else if (hasSplitParts(elements) && elements.remainingForCount() == 1) {
                if (k == 1) {
                    return selectedValue(elements, elements.next());
                }
                // No comparison or result can expose the sole child.
                elements.advance(1);
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator, comparator())) {
                // Ring buffer of the last k elements (as in the primitive streams) instead of a LinkedList, so no node
                // is allocated per element; once full, window[idx] is the oldest of the last k elements.
                Object[] window = new Object[Math.min(k, 16)];
                int idx = 0;
                int size = 0;

                do {
                    final T next = elements.next();

                    if (size < k) {
                        if (size == window.length) {
                            window = Arrays.copyOf(window, (int) Math.min(k, (long) window.length * 2));
                        }

                        window[size++] = next;
                    } else {
                        window[idx] = next;

                        if (++idx == k) {
                            idx = 0;
                        }
                    }
                } while (elements.hasNext());

                return size < k ? Optional.empty() : Optional.of((T) window[idx]);
            }

            // Store nullable elements directly and grow the heap only as candidates arrive.
            // The method reference gives this terminal a single comparator type inside the shared heap.
            // It keeps mixed custom comparisons fast while the cutoff test below uses the caller directly.
            final InternalUtil.TopCandidates<T> candidates = new InternalUtil.TopCandidates<>(k, comparator::compare);
            do {
                final T value = elements.next();
                if (candidates.size() < k || comparator.compare(value, candidates.get(0)) > 0) {
                    candidates.addSelected(value);
                }
            } while (elements.hasNext());

            return candidates.size() < k ? Optional.empty() : Optional.of(candidates.get(0));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the count of elements in this stream. The underlying iterator is asked for a terminal count: an iterator
     * that knows its size answers without reading the elements, a {@code skipLast}/{@code takeLast} stage counts
     * without buffering, and any other iterator is drained.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return the number of elements in this stream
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
     * Returns the average of the {@code long} values the mapper extracts from the elements of this stream: the exact
     * total divided by the count, as {@link LongStream#average()} computes it, or an empty {@code OptionalDouble} if this
     * stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param mapper the function that extracts a {@code long} value from each element
     * @return the average, or an empty {@code OptionalDouble} if this stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    // Fuse sequential mapping and averaging to avoid constructing a second stream.
    // Match IteratorLongStream by counting signed wraps and rounding only the final quotient.
    @Override
    public OptionalDouble averageLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.averageLong(mapper);
        }

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed): the exact total is carry * 2^64 + sum
            long count = 0;

            do {
                final long value = mapper.applyAsLong(elements.next());
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) { // Math.addExact's overflow test, as in IteratorLongStream.average()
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

    /**
     * Returns {@code true} if any element of this stream matches the given predicate.
     * Returns {@code false} if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if at least one element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.next())) {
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
     * Returns {@code true} if every element of this stream matches the given predicate,
     * or if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if all elements match the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.next())) {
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
     * Returns {@code true} if no element of this stream matches the given predicate,
     * or if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if no element matches the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.next())) {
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
    public <E extends Exception> boolean hasMatchCountBetween(final long atLeast, final long atMost, final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNegative(atLeast, cs.atLeast);
        checkArgument(atLeast <= atMost, "'atLeast' (%s) must be <= 'atMost' (%s)", atLeast, atMost);
        checkArgNotNull(predicate, cs.predicate);

        long cnt = 0;

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.next())) {
                    if (cnt == atMost) {
                        return false;
                    }
                    cnt++;
                }
            }

            return cnt >= atLeast;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the first element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the first matching element, or an empty Optional if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findFirst(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            T e = null;

            while (elements.hasNext()) {
                e = elements.next();

                if (predicate.test(e)) {
                    return Optional.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return Optional.empty();
    }

    /**
     * Returns an Optional containing the last element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal operation that must consume the entire iterator to find the last
     * match. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the last matching element, or an empty Optional if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findLast(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            T result = (T) NONE;
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();

                if (predicate.test(next)) {
                    result = next;
                }
            }

            return result == NONE ? Optional.empty() : Optional.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Stream<T> appendIfEmpty(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        final boolean emptyCollection;

        try {
            emptyCollection = N.isEmpty(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        if (emptyCollection) {
            return newStream(elements, isSorted(), comparator());
        }

        return withFallback(new Fallback<>(elements, ObjIteratorEx.empty(), stage -> collectionFallback(c.iterator(), stage)));
    }

    // The collection supplies elements, not an owned stream. Keep the ordinary Iterator
    // traversal and cancellation checks even for a collection returning an IteratorEx.
    private static <T> ObjIteratorEx<T> collectionFallback(final Iterator<? extends T> input, final Fallback<Stream<T>, ObjIteratorEx<T>> stage) {
        return new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return !stage.isStopped() && input.hasNext() && !stage.isStopped();
            }

            @Override
            public T next() {
                return input.next();
            }
        };
    }

    @Override
    public Stream<T> appendIfEmpty(final Supplier<? extends Stream<T>> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return withFallback(elements, supplier);
    }

    @Override
    public Stream<T> ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return withEmptyAction(elements, action);
    }

    /**
     * Returns the backing iterator itself, not a copy: reading it consumes the elements of this stream.
     *
     * @return the backing iterator {@link #elements}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    ObjIteratorEx<T> iteratorEx() throws IllegalStateException {
        assertNotClosed();

        iteratorExposed = true;
        return shareIterator(elements);
    }

    /**
     * Creates a parallel version of this iterator-backed stream using the specified parameters.
     *
     * @param maxThreadNum the maximum number of threads for parallel execution
     * @param splitStrategy the strategy used to split the iterator for parallel processing
     * @param asyncExecutor the executor for submitting parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a new {@link ParallelIteratorStream} wrapping the same underlying iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Stream<T> parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorStream<>(elements, isSorted(), comparator(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns a standard JDK {@link java.util.stream.Stream} backed by this stream's underlying iterator.
     * Close handlers registered on this stream are forwarded to the returned JDK stream.
     *
     * <p>This conversion is lazy. The returned JDK stream owns subsequent traversal and should
     * be closed when it is no longer needed, particularly when this stream has close handlers.
     *
     * @return a JDK {@link java.util.stream.Stream} over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public java.util.stream.Stream<T> toJdkStream() throws IllegalStateException {
        assertNotClosed();

        @SuppressWarnings("MagicConstant")
        final Spliterator<T> spliterator = Spliterators.spliteratorUnknownSize(elements, DEFAULT_CHARACTERISTICS_OBJ_JDK_STREAM);

        // Always attach this::close so closing the JDK stream marks this stream closed and runs handlers added on a sequential() view.
        return StreamSupport.stream(spliterator, isParallel()).onClose(this::close);
    }

    /**
     * Returns {@code true} if the underlying iterator has no more elements.
     *
     * @return {@code true} if this stream is empty
     */
    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }

    /**
     * Empties a buffer whose elements have been copied into a caller-supplied collection and returns it for reuse,
     * or {@code null} if it held more than {@link #EXACT_PRESIZE_THRESHOLD} elements, so that an unusually large
     * backing array is not kept alive for the rest of the traversal.
     *
     * @param <T> the element type
     * @param buffer the buffer whose contents have been copied
     * @return {@code buffer} (now empty), or {@code null}
     */
    private static <T> ArrayList<T> releaseChunkBuffer(final ArrayList<T> buffer) {
        if (buffer.size() > EXACT_PRESIZE_THRESHOLD) {
            return null;
        }

        buffer.clear();
        return buffer;
    }

    /**
     * Converts a chunk/window read by {@code split}/{@code sliding} into the collection type requested by
     * {@code collectionSupplier}, which receives the exact number of elements of that chunk. The default factory
     * ({@link IntFunctions#ofList()}) would just create an {@code ArrayList}, so the list is returned as is, trimmed to
     * its size: a full chunk of an exactly pre-sized list has no spare capacity (the trim is then a no-op), while a
     * short chunk (the last one, or a source shorter than {@code maxSize}) or a list grown beyond
     * {@link #EXACT_PRESIZE_THRESHOLD} is copied once into an exactly sized array. Any other factory gets the elements
     * copied from {@code chunk}, which the caller may then reuse.
     *
     * @param <T> the element type
     * @param <C> the collection type
     * @param chunk the elements of the chunk, in encounter order
     * @param collectionSupplier creates the collection from the element count
     * @param isDefaultFactory whether {@code collectionSupplier} is {@link IntFunctions#ofList()}
     * @return the chunk as a {@code C}
     * @throws IllegalArgumentException if the supplier returns a nonempty collection
     * @throws NullPointerException if {@code collectionSupplier} returns {@code null}
     */
    @SuppressWarnings("unchecked")
    private static <T, C extends Collection<T>> C toChunkCollection(final ArrayList<T> chunk, final IntFunction<? extends C> collectionSupplier,
            final boolean isDefaultFactory) throws NullPointerException {
        if (isDefaultFactory) {
            // Unconditional (a no-op for a full, exactly pre-sized chunk): maxSize is only an upper bound, so a short
            // chunk would otherwise keep up to min(maxSize, EXACT_PRESIZE_THRESHOLD) - size spare slots for as long as
            // the caller retains it.
            chunk.trimToSize();

            return (C) chunk;
        }

        final C result = InternalUtil.checkCollectionDestination(N.requireNonNull(collectionSupplier.apply(chunk.size()), "collectionSupplier returned null"));
        result.addAll(chunk);
        return result;
    }
}
