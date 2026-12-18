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

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Random;
import java.util.RandomAccess;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.BiFunctions;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.CsvUtil;
import com.landawn.abacus.util.DataSourceUtil;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Iterables;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.PermutationIterator;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.function.TriPredicate;

/**
 * Abstract base implementation of {@link Stream} providing common functionality for object stream operations.
 * This class sits between the abstract {@link Stream} API and the concrete stream implementations
 * ({@code ArrayStream} and {@code IteratorStream}, and their parallel subclasses {@code ParallelArrayStream} and
 * {@code ParallelIteratorStream}), providing shared logic that is reused across all object-stream subtypes.
 * Subclasses override many of these operations with faster array- or iterator-specific versions.
 *
 * <p>Direct instantiation is not possible. Use the factory methods on {@link Stream} to obtain instances.
 *
 * <p>This implementation covers:
 * <ul>
 * <li>Rate limiting and delay operations for controlling stream processing speed</li>
 * <li>Filtering, mapping, and transformation operations for objects</li>
 * <li>FlatMap operations targeting all primitive and object stream types</li>
 * <li>Sliding, collapsing, and range-mapping operations</li>
 * <li>Collection, grouping, and aggregation operations</li>
 * <li>Sorting with custom comparators</li>
 * <li>Distinct operations based on object equality or custom key extractors</li>
 * <li>Join operations for combining elements into strings</li>
 * <li>Persistence operations for writing to files, {@link java.io.OutputStream}, {@link java.io.Writer},
 *     databases ({@link java.sql.PreparedStatement}), and CSV/JSON formats</li>
 * </ul>
 *
 * <p>Methods annotated with {@code @SequentialOnly} are always executed sequentially even when the
 * stream is in parallel mode. Methods annotated with {@code @ParallelSupported} may execute their
 * mapped function concurrently across threads when the stream is parallel.
 *
 * @param <T> the type of stream elements
 *
 * @see Stream
 * @see BaseStream
 */
@SuppressWarnings({ "java:S1192", "java:S1698", "java:S1845", "java:S2445", "java:S3077" })
abstract class AbstractStream<T> extends Stream<T> {

    // Iterator state intentionally keeps a bounded number of element/child references.
    // Avoid per-element clearing or field-to-local rewrites solely to shorten reference lifetimes.
    // Resource close and buffer cleanup still follow their lifecycle requirements.

    /**
     * Constructs an AbstractStream with the specified sorting state, comparator, and close handlers.
     *
     * @param sorted whether the stream elements are in sorted order
     * @param comparator the comparator for ordering elements, or {@code null} if using natural order
     * @param closeHandlers collection of handlers to execute when the stream is closed
     */
    AbstractStream(final boolean sorted, final Comparator<? super T> comparator, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, comparator, closeHandlers);
    }

    @Override
    public <U> Stream<U> select(final Class<? extends U> targetType) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(targetType, cs.targetType);

        if (isParallel()) {
            //noinspection resource
            return (Stream<U>) sequential().filter(Fn.instanceOf(targetType))
                    .parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return (Stream<U>) filter(Fn.instanceOf(targetType));
        }
    }

    @Override
    public <U> Stream<Pair<T, U>> pairWith(final Function<? super T, ? extends U> extractor) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(extractor, cs.extractor);

        return map(t -> Pair.of(t, extractor.apply(t)));
    }

    @Override
    public Stream<T> skipUntil(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return dropWhile(Fn.not(predicate));
    }

    @Override
    public Stream<T> filter(final Predicate<? super T> predicate, final Consumer<? super T> onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public Stream<T> dropWhile(final Predicate<? super T> predicate, final Consumer<? super T> onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public Stream<T> step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1) {
            return skip(0);
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        if (hasSplitParts(iter)) {
            return firstPart(iter, false);
        }

        if (iter instanceof SelectionIterator<?> previous && previous.directSteps >= SelectionIterator.STEP_LIMIT - 1) {
            return newStream(new NestedStepIterator<>(this, iter, step), isSorted(), comparator());
        }

        final boolean sized = iter instanceof ObjIteratorEx.BufferedIterator || iter instanceof DirectSelection || iter instanceof FiniteCycleIterator<?>
                || iter instanceof SizedStepIterator<?>;
        final ObjIteratorEx<T> iterator = sized ? new SizedStepIterator<>(this, iter, step) : new StepIterator<>(this, iter, step);
        return newStream(iterator, isSorted(), comparator());
    }

    // A pending skip, first-element hook or first cycle can hide a seekable run.
    // Check between batches so an unknown input still takes the ordinary callback path.
    private abstract static class SelectionIterator<T> extends ObjIteratorEx<T> implements PrefixPosition, InternalUtil.SelectionStage<ObjIteratorEx<T>> {
        final byte directSteps;
        ObjIteratorEx<T> input;
        boolean reading;
        boolean selected;

        SelectionIterator(final ObjIteratorEx<T> input, final boolean stepping) {
            this.input = input;
            final int previous = input instanceof SelectionIterator<?> stage ? stage.directSteps : input.canReadWithoutCallback() ? 0 : -1;
            directSteps = (byte) (stepping && previous >= 0 ? Math.min(STEP_LIMIT, previous + 1) : previous);
            selected = input instanceof DirectSelection || directSteps == STEP_LIMIT;
        }

        @Override
        public final byte directSteps() {
            return directSteps;
        }

        @Override
        public final ObjIteratorEx<T> selectionInput() {
            return input;
        }

        @Override
        public final long selectionStride() {
            return this instanceof StepIterator<T> stage ? stage.step : 0;
        }

        @Override
        public final long selectionGap() {
            if (this instanceof StepIterator<T> stage) {
                return stage.remainingGap;
            }
            return input == null ? -1 : ((InterspersingIterator<T>) this).insert ? 1 : 0;
        }

        @Override
        public final void selectionGap(final long gap) {
            if (gap < 0) {
                finish();
                return;
            }
            selected = true;
            if (this instanceof StepIterator<T> stage) {
                stage.remainingGap = gap;
            } else {
                ((InterspersingIterator<T>) this).insert = gap != 0;
            }
        }

        abstract long outputSize(long size);

        abstract BigInteger outputSize(BigInteger size);

        abstract void advanceKnown(long outputs);

        abstract void finish();

        abstract long countKnown(BigInteger size, long skipped, long cap);

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return inputSize(counting, false) == null ? this : null;
        }

        // Only a count may drain a stage that knows its size but cannot seek.
        // A seek through a pass-through last mapper must leave the final value pending.
        private BigInteger inputSize(final boolean counting, final boolean reserveLast) {
            if (!selected) {
                return null;
            }
            if (input instanceof InterspersingIterator<?> layers && layers.nested()) {
                return layers.groupSize(counting, reserveLast);
            }
            return counting ? IteratorStream.beforeLastSource(input).knownSizeForCount() : positionSize(input, reserveLast);
        }

        @Override
        BigInteger knownSizeForCount() {
            return outputSize(inputSize(true, false));
        }

        @Override
        public BigInteger wideSize(final boolean reserveLast) {
            return outputSize(inputSize(false, reserveLast));
        }

        @Override
        final long skipBufferedResults(final long limit) {
            return skipKnown(limit, false);
        }

        @Override
        final long skipBeforeLast(final long limit) {
            return skipKnown(limit, true);
        }

        private long skipKnown(final long limit, final boolean keepLast) {
            if (!selected || limit <= 0) {
                return 0;
            }
            checkSelection(reading);
            reading = true;
            try {
                final long available = input.supportsFailureAtomicAdvance() ? input.remainingForCount() : -1;
                if (available < 0 && this instanceof InterspersingIterator<?> layers && layers.grouped()) {
                    return layers.skipPending(limit);
                }
                final long outputs = available <= 0 ? 0 : outputSize(available);
                if (available < 0 || available == Long.MAX_VALUE && limit > outputs - (keepLast ? 1 : 0)) {
                    BigInteger size = wideSize();
                    final boolean reserveLast = size == null;
                    if (reserveLast) {
                        size = wideSize(true);
                        // A nonempty infinite cycle has no last element to reserve. The number of
                        // source positions skipped by nested steps can still exceed Long.MAX_VALUE.
                        if (size == null && IteratorStream.canSeekUnbounded(input)) {
                            advanceKnown(BigInteger.valueOf(limit), true);
                            return limit;
                        }
                    }
                    if (size != null) {
                        final BigInteger bound = keepLast || reserveLast ? size.subtract(BigInteger.ONE).max(BigInteger.ZERO) : size;
                        final BigInteger distance = bound.min(BigInteger.valueOf(limit));
                        if (distance.signum() > 0) {
                            advanceKnown(distance, reserveLast);
                        }
                        return distance.longValue();
                    }
                }
                final long distance = Math.min(limit, keepLast && outputs > 0 ? outputs - 1 : outputs);
                if (distance > 0) {
                    advanceKnown(distance);
                }
                return distance;
            } finally {
                reading = false;
            }
        }

        @Override
        public final ObjIteratorEx<?> unboundedInput() {
            return selected ? input : null;
        }

        @Override
        BigInteger wideRemainingForCount() {
            return knownSizeForCount();
        }

        @Override
        public List<T> toList() {
            final BigInteger available = directSteps < 0 ? null : wideSize(false);
            if (available == null) {
                return super.toList();
            }

            final int size = Stream.checkedListSize(available.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());
            final List<T> values = new ArrayList<>(size);
            final ObjIteratorEx<T> source = listSource(this);
            while (source.hasNext()) {
                values.add(source.next());
            }
            if (source != this) {
                finish();
            }
            return values;
        }

        @Override
        public long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            return countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            checkSelection(reading);
            if (finished()) {
                return 0;
            }
            // A raw JDK list iterator has no size query. Count through the iterator itself
            // to preserve its live position and fail-fast behavior. No selected values or
            // delimiters need to be created or walked, even if several stages are nested.
            final long listCount = drainSmallList();
            if (listCount >= 0) {
                return listCount <= skipped ? 0 : Math.min(cap, listCount - skipped);
            }
            long total = -skipped;
            int batch = 1;
            while (true) {
                // The first read can expose a list behind skip, defer or a first-element hook.
                if (batch <= 2 && input instanceof SelectionIterator<?> previous) {
                    final BigInteger values = previous.drainListSelections();
                    if (values != null) {
                        final long rest = InternalUtil.countAfterSkipping(outputSize(values), Math.max(0, -total), cap);
                        finish();
                        return total > 0 ? addCount(total, rest, cap) : rest;
                    }
                }
                if (selected) {
                    reading = true;
                    try {
                        final BigInteger size = inputSize(true, false);
                        if (size != null) {
                            final long rest = countKnown(size, Math.max(0, -total), cap);
                            finish();
                            return total > 0 ? addCount(total, rest, cap) : rest;
                        }
                    } finally {
                        reading = false;
                    }
                }
                int reads = batch;
                do {
                    if (!hasNext()) {
                        return Math.max(0, total);
                    }
                    next();
                    total = addCount(total, 1, cap);
                } while (--reads > 0);
                batch = Math.min(SCAN_CLOSED_CHECK_INTERVAL, batch * 2);
            }
        }

        private boolean finished() {
            return input == null || this instanceof StepIterator<?> step && step.remainingGap < 0;
        }

        // A chain of steps can only shrink an int-sized list. Even one final
        // intersperse fits in long, so the ordinary path needs no BigIntegers.
        long drainSmallList() {
            final long values = input.drainPlainList();
            if (values < 0) {
                return -1;
            }
            final long result = outputSize(values);
            finish();
            return result;
        }

        // Each intersperse can double the count. An outer step can bring the result
        // back into the long range, so keep the exact intermediate lengths.
        private BigInteger drainListSelections() {
            checkSelection(reading);
            if (finished()) {
                return BigInteger.ZERO;
            }
            if (this instanceof NestedStepIterator<?> chain) {
                final ObjIteratorEx<?> source = chain.selectionSource(false);
                final long count = source == null ? 0 : source.drainPlainList();
                return count < 0 ? null : chain.selectionSize(BigInteger.valueOf(count), true);
            }
            final InterspersingIterator<?> layers = this instanceof InterspersingIterator<?> chain && chain.nested() ? chain : null;
            final ObjIteratorEx<?> source = layers == null ? input : layers.baseInput();
            final BigInteger values;
            if (source instanceof SelectionIterator<?> previous) {
                values = previous.drainListSelections();
            } else {
                final long count = source == null ? 0 : IteratorStream.hasPlainListSource(source) ? source.count() : -1;
                values = count < 0 ? null : BigInteger.valueOf(count);
            }
            if (values == null) {
                return null;
            }
            if (layers != null) {
                final BigInteger result = layers.expand(values);
                layers.finishGroup();
                return result;
            }

            final BigInteger result = outputSize(values);
            finish();
            return result;
        }

        @Override
        public void advance(final long n) {
            advanceBuffered(n, null, false);
        }

        @Override
        protected boolean advanceReportingEnd(final long n) {
            return advanceBuffered(n, null, false) > 0;
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            if (advanceBuffered(n, left, false) > 0) {
                left[0] = END_OF_SOURCE;
            }
        }
    }

    // A pass-through last mapper changes the cost of the final value but never the size.
    static BigInteger positionSize(final ObjIteratorEx<?> input, final boolean reserveLast) {
        final ObjIteratorEx<?> source = reserveLast ? IteratorStream.beforeLastSource(input) : IteratorStream.positionInput(input);
        if (reserveLast && source.wideSeekPosition() instanceof PrefixPosition prefix) {
            return prefix.wideSize(true);
        }
        return source.seekableSize();
    }

    // The distance is exact and is already known to fit in the selected run.
    static void advancePosition(final ObjIteratorEx<?> input, final BigInteger distance, final boolean reserveLast) {
        if (distance.signum() == 0) {
            return;
        }

        final ObjIteratorEx<?> source = IteratorStream.positionInput(input);
        if (reserveLast) {
            final ObjIteratorEx<?> next = source.seekSource(true);
            if (next != source) {
                // A skipped last-value mapper probes its immediate input after each read.
                // A shared dropWhile cursor may need to refill even if its source can seek.
                advancePosition(next, distance, true);
                next.hasNext();
                return;
            }
        }

        final WidePosition position = source.wideSeekPosition();
        if (reserveLast && position instanceof PrefixPosition prefix) {
            prefix.advanceKnown(distance, true);
        } else if (position != null) {
            position.advanceWide(distance);
        } else if (distance.bitLength() < Long.SIZE) {
            source.advance(distance.longValue());
        } else if (source instanceof DirectSelection) {
            // Even a full-width long range spans at most two long-sized chunks and two values.
            advanceWindow(source, distance);
        } else {
            IteratorStream.widePosition(source).advanceWide(distance);
        }
    }

    private static class StepIterator<T> extends SelectionIterator<T> {
        private final AbstractStream<T> owner;
        final long step;
        private final boolean resumableUpstream;
        private long[] gapLeft;

        // Defer the gap until another value is requested. A short-circuiting first()
        // must not read or invoke callbacks on any of the following elements.
        long remainingGap;

        StepIterator(final AbstractStream<T> owner, final ObjIteratorEx<T> iter, final long step) {
            super(iter, true);
            this.owner = owner;
            this.step = step;
            resumableUpstream = iter instanceof CycleIterator<?> || ObjIteratorEx.skipKind(iter) != ObjIteratorEx.SKIP_BY_OWN_ADVANCE;
        }

        @Override
        void finish() {
            selected = false;
            remainingGap = END_OF_SOURCE;
        }

        @Override
        long drainPlainList() {
            checkSelection(reading);
            return remainingGap < 0 ? 0 : drainSmallList();
        }

        @Override
        BigInteger outputSize(final BigInteger size) {
            if (size == null) {
                return null;
            }
            return size.bitLength() < Long.SIZE ? BigInteger.valueOf(outputSize(size.longValue()))
                    : InternalUtil.countSlidingWindows(size.subtract(BigInteger.valueOf(remainingGap)), step, step);
        }

        @Override
        public void advanceKnown(final BigInteger outputs, final boolean reserveLast) {
            final BigInteger distance = outputs.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(step)).add(BigInteger.valueOf(remainingGap + 1));
            advancePosition(input, distance, reserveLast);
            remainingGap = step - 1;
        }

        @Override
        void advanceKnown(final long outputs) {
            // Stop just after the last selected value. The product is bounded by the available input.
            input.advance(remainingGap + (outputs - 1) * step + 1);
            remainingGap = step - 1;
        }

        @Override
        long countKnown(final BigInteger size, final long skipped, final long cap) {
            final long result;
            if (size.bitLength() < Long.SIZE && input.supportsFailureAtomicAdvance()) {
                final long total = outputSize(size.longValue());
                input.advance(size.longValue());
                result = total <= skipped ? 0 : Math.min(cap, total - skipped);
            } else {
                result = countWideWindows(input, size.subtract(BigInteger.valueOf(remainingGap)), step, step, skipped, cap);
            }
            return result;
        }

        @Override
        final long outputSize(final long size) {
            final long unread = size - remainingGap;
            return unread <= 0 ? 0 : (unread - 1) / step + 1;
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            reading = true;
            try {
                if (remainingGap != 0 && !skipGap()) {
                    return false;
                }

                if (input.hasNext()) {
                    selected = true;
                    return true;
                }

                finish();
                return false;
            } finally {
                reading = false;
            }
        }

        @Override
        public T next() throws NoSuchElementException {
            // The input can call back before the step's gap has been recorded.
            checkSelection(reading);
            reading = true;
            try {
                if (remainingGap != 0 && !skipGap()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = input.next();
                selected = true;
                remainingGap = step - 1;
                return next;
            } finally {
                reading = false;
            }
        }

        // Resumable iterators report the unfinished gap after a failure. They can also observe exhaustion
        // inside the gap. Remember it here because a resource-backed source may already have closed itself.
        // An iterator with only its own bulk advance cannot report partial progress. Retry its full gap
        // only if the advance was failure-atomic.
        private boolean skipGap() {
            if (resumableUpstream && gapLeft == null && remainingGap > 0) {
                gapLeft = new long[1];
            }

            if ((remainingGap > SCAN_CLOSED_CHECK_INTERVAL || remainingGap < 0) && !skipLongGap()) {
                return false;
            }
            if (remainingGap == 0) {
                return true;
            }

            if (resumableUpstream) {
                try {
                    advanceGap(remainingGap);
                } catch (final Throwable e) {
                    remainingGap = gapLeft[0];
                    throw e;
                }

                if (gapLeft[0] == ObjIteratorEx.END_OF_SOURCE) {
                    finish();
                    return false;
                }

                remainingGap = 0;
            } else {
                final long gap = remainingGap;

                if (!input.supportsFailureAtomicAdvance()) {
                    remainingGap = 0; // a failing non-atomic advance leaves an unknown position: the gap counts as skipped
                }

                input.advance(gap);
                remainingGap = 0;
            }

            return true;
        }

        // Poll for closure between batches so a large step over an endless source can stop.
        // Grow the batches gradually to keep a Long.MAX_VALUE seek affordable for cursors
        // that can skip cheaply but cannot promise an all-or-nothing advance.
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

            while (remainingGap > next && !input.supportsFailureAtomicAdvance()) {
                // A completed first callback, a cached cycle or a selected step can
                // reveal a seekable position behind an otherwise opaque wrapper.
                remainingGap -= input.skipBufferedResults(remainingGap);
                if (remainingGap <= next) {
                    break;
                }
                final long rest = remainingGap - next;

                try {
                    advanceGap(next);
                } catch (final Throwable e) {
                    remainingGap = rest + gapLeft[0];
                    throw e;
                }

                remainingGap = rest;

                if (gapLeft[0] == ObjIteratorEx.END_OF_SOURCE || owner.isClosed() || !input.hasNext()) {
                    finish();
                    return false;
                }

                if ((++parts & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && part <= Long.MAX_VALUE / 2) {
                    part <<= 1;
                }

                next = part;
            }

            return true;
        }

        private void advanceGap(final long distance) {
            // A cycle can report a partial first round even though it has its own bulk advance.
            if (input instanceof CycleIterator<?> cycle) {
                cycle.advanceWithProgress(distance, gapLeft);
            } else {
                input.advanceResumably(distance, gapLeft);
            }
        }
    }

    /**
     * Walks nested steps and delimiters without recursion. Only a trusted source can combine
     * these reads because custom iterators must still observe each individual probe.
     */
    private static final class NestedStepIterator<T> extends StepIterator<T> {
        NestedStepIterator(final AbstractStream<T> owner, final ObjIteratorEx<T> input, final long step) {
            super(owner, input, step);
        }

        @Override
        long drainPlainList() {
            return -1; // Intermediate delimiter counts may exceed the long range.
        }

        @Override
        public long count() {
            return countForTerminal(0, Long.MAX_VALUE);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            final ObjIteratorEx<T> source = selectionSource(false);
            if (source == null) {
                return 0;
            }
            // A plain list must consume its original iterator. For a known source first
            // validate the final count, so a caller can still read after an overflow.
            final BigInteger available = source.seekableSize();
            final BigInteger size = selectionSize(available == null ? BigInteger.valueOf(source.drainPlainList()) : available, available == null);
            final long count = InternalUtil.countAfterSkipping(size, skipped, cap);
            if (available != null) {
                advancePosition(source, available, false);
            }
            finish();
            return count;
        }

        @Override
        BigInteger knownSizeForCount() {
            return wideSize(false);
        }

        @Override
        public BigInteger wideSize(final boolean reserveLast) {
            final ObjIteratorEx<T> source = selectionSource(false);
            if (source == null) {
                return BigInteger.ZERO;
            }
            final BigInteger size = source.seekableSize();
            if (size == null) {
                if (reserveLast && selected && source.hasNext()) {
                    // Pending delimiters can be skipped. Reserve the following value
                    // so the original list iterator still performs its fail-fast read.
                    return selectionSize(BigInteger.ONE, false);
                }
                return null;
            }
            return selectionSize(size, false);
        }

        @Override
        public void advanceKnown(final BigInteger outputs, final boolean reserveLast) {
            advanceWindow(selectionSource(false), selectionDistance(outputs, false));
        }

        @Override
        public boolean hasNext() {
            final ObjIteratorEx<T> source = moveToSelection(ObjIteratorEx::advance);
            if (source != null && source.hasNext()) {
                return true;
            }
            finish();
            return false;
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final ObjIteratorEx<T> producer = selectionSource(true);
            if (producer == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final T value = producer instanceof InterspersingIterator<T> layer ? layer.delimiter : producer.next();
            commitSelection(producer);
            return value;
        }
    }

    // Only counting may replace the walk with a size from a callback-free source.
    private static final class SizedStepIterator<T> extends StepIterator<T> {
        SizedStepIterator(final AbstractStream<T> owner, final ObjIteratorEx<T> input, final long step) {
            super(owner, input, step);
        }

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            // An uncached cycle may still need to walk an arbitrary first round. Let that
            // cursor decide, including when several steps separate it from the split.
            if (counting && (input instanceof SizedStepIterator<?> || input instanceof FiniteCycleIterator<?>)) {
                return input;
            }
            return counting && canCountInput() ? null : super.splitWalkSource(counting);
        }

        private boolean canCountInput() {
            // A previous step can carry an exact count through another step even when
            // the number of intermediate results exceeds Long.MAX_VALUE.
            return input instanceof SizedStepIterator<?> || input instanceof FiniteCycleIterator<?> || input.supportsFailureAtomicAdvance();
        }

        @Override
        BigInteger wideRemainingForCount() {
            if (remainingGap < 0 || !canCountInput()) {
                return null;
            }

            final BigInteger wide = input.wideRemainingForCount();
            if (wide != null) {
                return InternalUtil.countSlidingWindows(wide.subtract(BigInteger.valueOf(remainingGap)), step, step);
            }

            // A nested window would otherwise call the ordinary iterator count, reading every
            // selected element even for a direct finite range.
            final long size = input.remainingForCount();
            return size < 0 ? null : BigInteger.valueOf(outputSize(size));
        }

        @Override
        protected long countForTerminal() {
            return countForTerminal(0);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            if (remainingGap < 0) {
                return 0;
            }

            if (!canCountInput()) {
                return super.countForTerminal(skipped, cap);
            }

            final BigInteger wide = input.wideRemainingForCount();
            if (wide != null) {
                final long total = countWideWindows(input, wide.subtract(BigInteger.valueOf(remainingGap)), step, step, skipped, cap);
                finish();
                return total;
            }

            final long total = outputSize(input.countForTerminal());
            finish();
            return total <= skipped ? 0 : Math.min(cap, total - skipped);
        }
    }

    @Override
    public <R> Stream<R> slidingMap(final BiFunction<? super T, ? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return slidingMap(1, mapper);
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        return slidingMap(increment, false, mapper);
    }

    @Override
    public <R> Stream<R> slidingMap(final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return slidingMap(1, mapper);
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        return slidingMap(increment, false, mapper);
    }

    @Override
    public <R> Stream<R> mapIfNotNull(final Function<? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        //noinspection resource
        return skipNulls().map(mapper);
    }

    @Override
    public <K, V> EntryStream<K, V> mapToEntry(final Function<? super T, ? extends Map.Entry<? extends K, ? extends V>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final Function<T, T> secondMapper = Fn.identity();

        if (mapper == secondMapper) {
            return EntryStream.of((Stream<Map.Entry<K, V>>) this);
        }

        return EntryStream.of(map(mapper));
    }

    @Override
    public <K, V> EntryStream<K, V> mapToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        final Function<T, Map.Entry<K, V>> mapper = t -> new SimpleImmutableEntry<>(keyMapper.apply(t), valueMapper.apply(t));

        return mapToEntry(mapper);
    }

    @Override
    public <R> Stream<R> flattMap(final Function<? super T, ? extends java.util.stream.Stream<? extends R>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMap(t -> Stream.from(mapper.apply(t)));
    }

    @Override
    public CharStream flatMapArrayToChar(final Function<? super T, char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToChar(t -> CharStream.of(mapper.apply(t)));
    }

    // Use one unboxing stage after flattening. Keep each collection's iterator and its pending read semantics,
    // without creating and closing an object stream and a primitive stream for every collection.
    private <R> Stream<R> collectionsForUnboxing(final Function<? super T, ? extends Collection<R>> mapper) {
        final ObjIteratorEx<T> source = iteratorEx();
        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() {
            private ObjIteratorEx<R> cur;
            private volatile boolean closed;
            private byte state;

            @Override
            public boolean hasNext() {
                return select(false);
            }

            private boolean select(final boolean reading) {
                checkSelection(state == SELECTING);
                if ((!reading || state != BUFFERED) && closed) {
                    state = UNBUFFERED;
                    cur = null;
                    return false;
                }

                state = SELECTING;
                boolean more = false;
                try {
                    more = (cur != null && cur.hasNext()) || advanceGroup();
                    return more;
                } finally {
                    state = more && !reading ? BUFFERED : UNBUFFERED;
                }
            }

            private boolean advanceGroup() {
                cur = null;
                while (!closed && source.hasNext()) {
                    // Both source callbacks and the collection methods may close this pipeline.
                    if (closed) {
                        return false;
                    }

                    final T element = source.next();
                    if (closed) {
                        return false;
                    }

                    final Collection<R> values = mapper.apply(element);
                    if (closed || N.isEmpty(values)) {
                        continue;
                    }
                    if (closed) {
                        return false;
                    }

                    cur = ObjIteratorEx.ofNonEmpty(values);
                    if (!closed && cur.hasNext()) {
                        return true;
                    }
                    cur = null;
                }

                return false;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!select(true)) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.next();
            }

            @Override
            public void closeResource() {
                // cur belongs to the reader, including a read pending after a successful hasNext().
                closed = true;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public CharStream flatmapToChar(final Function<? super T, ? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToChar(t -> CharStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToChar(Fn.FC.unbox());
    }

    @Override
    public ByteStream flatMapArrayToByte(final Function<? super T, byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToByte(t -> ByteStream.of(mapper.apply(t)));
    }

    @Override
    public ByteStream flatmapToByte(final Function<? super T, ? extends Collection<Byte>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToByte(t -> ByteStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToByte(Fn.FB.unbox());
    }

    @Override
    public ShortStream flatMapArrayToShort(final Function<? super T, short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToShort(t -> ShortStream.of(mapper.apply(t)));
    }

    @Override
    public ShortStream flatmapToShort(final Function<? super T, ? extends Collection<Short>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToShort(t -> ShortStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToShort(Fn.FS.unbox());
    }

    @Override
    public IntStream flatMapArrayToInt(final Function<? super T, int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToInt(t -> IntStream.of(mapper.apply(t)));
    }

    @Override
    public IntStream flatmapToInt(final Function<? super T, ? extends Collection<Integer>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToInt(t -> IntStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToInt(Fn.FI.unbox());
    }

    @Override
    public LongStream flatMapArrayToLong(final Function<? super T, long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToLong(t -> LongStream.of(mapper.apply(t)));
    }

    @Override
    public LongStream flatmapToLong(final Function<? super T, ? extends Collection<Long>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToLong(t -> LongStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToLong(Fn.FL.unbox());
    }

    @Override
    public FloatStream flatMapArrayToFloat(final Function<? super T, float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToFloat(t -> FloatStream.of(mapper.apply(t)));
    }

    @Override
    public FloatStream flatmapToFloat(final Function<? super T, ? extends Collection<Float>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToFloat(t -> FloatStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToFloat(Fn.FF.unbox());
    }

    @Override
    public DoubleStream flatMapArrayToDouble(final Function<? super T, double[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToDouble(t -> DoubleStream.of(mapper.apply(t)));
    }

    @Override
    public DoubleStream flatmapToDouble(final Function<? super T, ? extends Collection<Double>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToDouble(t -> DoubleStream.of(mapper.apply(t)));
        }

        return collectionsForUnboxing(mapper).mapToDouble(Fn.FD.unbox());
    }

    @Override
    public <R> Stream<R> flatmapIfNotNull(final Function<? super T, ? extends Collection<? extends R>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        //noinspection resource
        return skipNulls().flatmap(mapper);
    }

    @Override
    public <U, R> Stream<R> flatmapIfNotNull(final Function<? super T, ? extends Collection<? extends U>> mapper,
            final Function<? super U, ? extends Collection<? extends R>> secondMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);
        checkArgNotNull(secondMapper, cs.secondMapper);

        //noinspection resource
        return skipNulls().flatmap(mapper).skipNulls().flatmap(secondMapper);
    }

    @Override
    public <K, V> EntryStream<K, V> flatMapToEntry(final Function<? super T, ? extends Stream<? extends Map.Entry<? extends K, ? extends V>>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return EntryStream.of(flatMap(mapper));
    }

    @Override
    public <K, V> EntryStream<K, V> flatmapToEntry(final Function<? super T, ? extends Map<? extends K, ? extends V>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final Function<? super T, ? extends Collection<Entry<K, V>>> secondMapper = t -> N.nullToEmpty((Map<K, V>) mapper.apply(t)).entrySet();

        //noinspection resource
        return flatmap(secondMapper).mapToEntry(Fn.identity());
    }

    @Override
    public <K, V> EntryStream<K, V> flattMapToEntry(final Function<? super T, ? extends EntryStream<? extends K, ? extends V>> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final Function<? super T, ? extends Stream<? extends Entry<? extends K, ? extends V>>> secondMapper = t -> {
            final EntryStream<? extends K, ? extends V> s = mapper.apply(t);

            if (s == null) {
                return null;
            }

            s._map = null;
            return s._stream;
        };

        return flatMapToEntry(secondMapper);
    }

    @Override
    public <R> Stream<R> mapMulti(final BiConsumer<? super T, ? super Consumer<R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final boolean isParallel = isParallel();

        if (isParallel) {
            final Function<T, Collection<R>> secondMapper = t -> {
                final SpinedBuffer<R> buffer = new SpinedBuffer<>();

                mapper.accept(t, buffer);

                return buffer;
            };

            return flatmap(secondMapper);
        } else {
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();
            final ObjIteratorEx<R> mappedIter = new ObjIteratorEx<>() { //NOSONAR
                private final InternalUtil.ExpansionBuffer<R> buffer = new InternalUtil.ExpansionBuffer<>();

                @Override
                public boolean hasNext() {
                    if (buffer.hasNext()) {
                        return true;
                    }

                    if (!buffer.beginFill()) {
                        return false;
                    }

                    try {
                        do {
                            // Either source callback can close this stage. A resource may also close on EOF.
                            if (!iter.hasNext() || buffer.isClosed()) {
                                buffer.close();
                                return false;
                            }

                            final T element = iter.next();
                            if (buffer.isClosed()) {
                                return false;
                            }

                            mapper.accept(element, buffer);
                            if (buffer.publish()) {
                                return true;
                            }
                        } while (!buffer.isClosed());
                    } catch (final Throwable e) { // NOSONAR: discard any partial output and allow a retry after a source or mapper failure.
                        buffer.reset();
                        throw e;
                    }

                    return false;
                }

                @Override
                public R next() {
                    if (!buffer.hasNext() && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                    return buffer.next();
                }

                @Override
                public void closeResource() {
                    buffer.close();
                }
            };

            return newStream(mappedIter, false, null, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
        }
    }

    @Override
    public IntStream mapMultiToInt(final BiConsumer<? super T, ? super IntConsumer> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Function<T, IntStream> secondMapper = t -> {
                final SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();

                mapper.accept(t, buffer);

                return IntStream.of(buffer.iterator());
            };

            return flatMapToInt(secondMapper);
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        final IntIteratorEx mappedIter = new AbstractIntStream.MapMultiIterator() {
            @Override
            boolean readAndMap(final IntConsumer output) {
                if (!iter.hasNext() || stopped) {
                    return false;
                }

                final T value = iter.next();

                if (!stopped) {
                    mapper.accept(value, output);
                }

                return true;
            }
        };

        return newStream(mappedIter, false, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    @Override
    public LongStream mapMultiToLong(final BiConsumer<? super T, ? super LongConsumer> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Function<T, LongStream> secondMapper = t -> {
                final SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();

                mapper.accept(t, buffer);

                return LongStream.of(buffer.iterator());
            };

            return flatMapToLong(secondMapper);
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        final LongIteratorEx mappedIter = new AbstractLongStream.MapMultiIterator() {
            @Override
            boolean readAndMap(final LongConsumer output) {
                if (!iter.hasNext() || stopped) {
                    return false;
                }

                final T value = iter.next();

                if (!stopped) {
                    mapper.accept(value, output);
                }

                return true;
            }
        };

        return newStream(mappedIter, false, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    @Override
    public DoubleStream mapMultiToDouble(final BiConsumer<? super T, ? super DoubleConsumer> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Function<T, DoubleStream> secondMapper = t -> {
                final SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();

                mapper.accept(t, buffer);

                return DoubleStream.of(buffer.iterator());
            };

            return flatMapToDouble(secondMapper);
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        final DoubleIteratorEx mappedIter = new AbstractDoubleStream.MapMultiIterator() {
            @Override
            boolean readAndMap(final DoubleConsumer output) {
                if (!iter.hasNext() || stopped) {
                    return false;
                }

                final T value = iter.next();

                if (!stopped) {
                    mapper.accept(value, output);
                }

                return true;
            }
        };

        return newStream(mappedIter, false, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    /**
     * Rejects a {@code null} {@code Optional} returned by a {@code mapPartial*} mapper with a
     * {@link NullPointerException} that names the cause (the type stays NPE, as for any other null dereference of a
     * mapper result). Same as {@code requireNonNullOptional(opt, "Optional")}.
     *
     * @param <O> the optional type
     * @param opt the value returned by the mapper
     * @return {@code opt}
     * @throws NullPointerException if {@code opt} is {@code null}
     */
    static <O> O requireNonNullOptional(final O opt) throws NullPointerException {
        return requireNonNullOptional(opt, "Optional");
    }

    /**
     * Rejects a {@code null} optional returned by a {@code mapPartial*} mapper with a {@link NullPointerException}
     * whose message names the optional type the mapper should have returned, e.g. {@code "mapper returned a null
     * OptionalInt; return OptionalInt.empty() for no result"}.
     *
     * @param <O> the optional type
     * @param opt the value returned by the mapper
     * @param optionalTypeName the simple (or qualified, for {@code java.util} types) name of the mapper's optional
     *        return type, such as {@code "OptionalInt"} or {@code "java.util.OptionalInt"}
     * @return {@code opt}
     * @throws NullPointerException if {@code opt} is {@code null}
     */
    static <O> O requireNonNullOptional(final O opt, final String optionalTypeName) throws NullPointerException {
        if (opt == null) {
            throw new NullPointerException("mapper returned a null " + optionalTypeName + "; return " + optionalTypeName + ".empty() for no result");
        }

        return opt;
    }

    @Override
    public <R> Stream<R> mapPartial(final Function<? super T, Optional<R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<Optional<R>> isPresent = o -> requireNonNullOptional(o).isPresent();
            final Function<Optional<R>, R> func = Fn.getIfPresentOrElseNull();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).map(func));
        } else {
            return mapPartialSequentially(mapper, "Optional", Optional::isPresent, Optional::get);
        }
    }

    @Override
    public IntStream mapPartialToInt(final Function<? super T, OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<OptionalInt> isPresent = o -> requireNonNullOptional(o, "OptionalInt").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToInt(Fn.GET_AS_INT));
        } else {
            return mapPartialToIntSequentially(mapper, "OptionalInt", OptionalInt::isPresent, Fn.GET_AS_INT);
        }
    }

    @Override
    public LongStream mapPartialToLong(final Function<? super T, OptionalLong> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<OptionalLong> isPresent = o -> requireNonNullOptional(o, "OptionalLong").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToLong(Fn.GET_AS_LONG));
        } else {
            return mapPartialToLongSequentially(mapper, "OptionalLong", OptionalLong::isPresent, Fn.GET_AS_LONG);
        }
    }

    @Override
    public DoubleStream mapPartialToDouble(final Function<? super T, OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<OptionalDouble> isPresent = o -> requireNonNullOptional(o, "OptionalDouble").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToDouble(Fn.GET_AS_DOUBLE));
        } else {
            return mapPartialToDoubleSequentially(mapper, "OptionalDouble", OptionalDouble::isPresent, Fn.GET_AS_DOUBLE);
        }
    }

    @Override
    public <R> Stream<R> mapPartialJdk(final Function<? super T, java.util.Optional<R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<java.util.Optional<R>> isPresent = o -> requireNonNullOptional(o, "java.util.Optional").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).map(Fn.getIfPresentOrElseNullJdk()));
        } else {
            return mapPartialSequentially(mapper, "java.util.Optional", java.util.Optional::isPresent, java.util.Optional::get);
        }
    }

    @Override
    public IntStream mapPartialToIntJdk(final Function<? super T, java.util.OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<java.util.OptionalInt> isPresent = o -> requireNonNullOptional(o, "java.util.OptionalInt").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToInt(Fn.GET_AS_INT_JDK));
        } else {
            return mapPartialToIntSequentially(mapper, "java.util.OptionalInt", java.util.OptionalInt::isPresent, Fn.GET_AS_INT_JDK);
        }
    }

    @Override
    public LongStream mapPartialToLongJdk(final Function<? super T, java.util.OptionalLong> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<java.util.OptionalLong> isPresent = o -> requireNonNullOptional(o, "java.util.OptionalLong").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToLong(Fn.GET_AS_LONG_JDK));
        } else {
            return mapPartialToLongSequentially(mapper, "java.util.OptionalLong", java.util.OptionalLong::isPresent, Fn.GET_AS_LONG_JDK);
        }
    }

    @Override
    public DoubleStream mapPartialToDoubleJdk(final Function<? super T, java.util.OptionalDouble> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final Predicate<java.util.OptionalDouble> isPresent = o -> requireNonNullOptional(o, "java.util.OptionalDouble").isPresent();

            //noinspection resource
            return map(mapper).psp(s -> s.filter(isPresent).mapToDouble(Fn.GET_AS_DOUBLE_JDK));
        } else {
            return mapPartialToDoubleSequentially(mapper, "java.util.OptionalDouble", java.util.OptionalDouble::isPresent, Fn.GET_AS_DOUBLE_JDK);
        }
    }

    // deep review 2026-11-27 G11: the sequential mapPartial* stages map, reject a null optional and unwrap the present
    // values in ONE iterator, as the primitive mapPartial operations do, instead of chaining
    // map(mapper).filter(isPresent).map(get): three stages, and three iterator layers, per element. Results, failures
    // (the same NullPointerException for a null optional) and laziness are unchanged.

    /**
     * The sequential {@code mapPartial} stage with an object result: emits {@code getter(o)} for each
     * {@code o = mapper(element)} for which {@code isPresent(o)} is {@code true}.
     *
     * @param <O> the optional type returned by {@code mapper}
     * @param <R> the element type of the returned stream
     * @param mapper the user mapper
     * @param optionalTypeName names the optional type in the {@code NullPointerException} for a {@code null} result
     * @param isPresent tests whether an optional has a value
     * @param getter returns the value of a present optional
     * @return the mapped stream
     */
    private <O, R> Stream<R> mapPartialSequentially(final Function<? super T, ? extends O> mapper, final String optionalTypeName,
            final Predicate<? super O> isPresent, final Function<? super O, ? extends R> getter) {
        final ObjIteratorEx<T> iter = iteratorEx();

        final ObjIteratorEx<R> mappedIter = new ObjIteratorEx<>() { //NOSONAR
            // A present optional cannot contain null, so an empty slot needs no separate ready flag.
            private R next;
            private volatile boolean stopped;
            private boolean selecting;

            @Override
            public boolean hasNext() {
                if (stopped || next != null) {
                    return !stopped;
                }

                checkSelection(selecting);
                selecting = true;
                try {
                    return select();
                } finally {
                    selecting = false;
                }
            }

            private boolean select() {
                int fruitless = 0;

                while (!stopped && iter.hasNext() && !stopped) {
                    final T element = iter.next();
                    if (stopped) {
                        break;
                    }

                    final O opt = requireNonNullOptional(mapper.apply(element), optionalTypeName);
                    if (isPresent.test(opt)) {
                        next = getter.apply(opt);
                        // The mapper or a downstream reader may have closed the stage during this call.
                        if (!stopped) {
                            return true;
                        }
                        next = null;
                        return false;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                        break;
                    }
                }

                stopped = true;
                return false;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (next == null && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final R result = next;
                next = null;
                if (result == null) { // A close cleared the slot after hasNext().
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return result;
            }

            @Override
            public void closeResource() {
                stopped = true;
                next = null;
            }
        };

        return newStream(mappedIter, false, null, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    /**
     * The sequential {@code mapPartialToInt} stage; see {@link #mapPartialSequentially(Function, String, Predicate, Function)}.
     *
     * @param <O> the optional type returned by {@code mapper}
     * @param mapper the user mapper
     * @param optionalTypeName names the optional type in the {@code NullPointerException} for a {@code null} result
     * @param isPresent tests whether an optional has a value
     * @param getter returns the value of a present optional
     * @return the mapped stream
     */
    private <O> IntStream mapPartialToIntSequentially(final Function<? super T, ? extends O> mapper, final String optionalTypeName,
            final Predicate<? super O> isPresent, final ToIntFunction<? super O> getter) {
        final ObjIteratorEx<T> iter = iteratorEx();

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
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);
                        if (isPresent.test(opt)) {
                            next = getter.applyAsInt(opt);
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractStream.this.isClosed()) {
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

    /**
     * The sequential {@code mapPartialToLong} stage; see {@link #mapPartialSequentially(Function, String, Predicate, Function)}.
     *
     * @param <O> the optional type returned by {@code mapper}
     * @param mapper the user mapper
     * @param optionalTypeName names the optional type in the {@code NullPointerException} for a {@code null} result
     * @param isPresent tests whether an optional has a value
     * @param getter returns the value of a present optional
     * @return the mapped stream
     */
    private <O> LongStream mapPartialToLongSequentially(final Function<? super T, ? extends O> mapper, final String optionalTypeName,
            final Predicate<? super O> isPresent, final ToLongFunction<? super O> getter) {
        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new LongIteratorEx() { //NOSONAR
            private long next;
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
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);
                        if (isPresent.test(opt)) {
                            next = getter.applyAsLong(opt);
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractStream.this.isClosed()) {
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
            public long nextLong() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }, false);
    }

    /**
     * The sequential {@code mapPartialToDouble} stage; see {@link #mapPartialSequentially(Function, String, Predicate, Function)}.
     *
     * @param <O> the optional type returned by {@code mapper}
     * @param mapper the user mapper
     * @param optionalTypeName names the optional type in the {@code NullPointerException} for a {@code null} result
     * @param isPresent tests whether an optional has a value
     * @param getter returns the value of a present optional
     * @return the mapped stream
     */
    private <O> DoubleStream mapPartialToDoubleSequentially(final Function<? super T, ? extends O> mapper, final String optionalTypeName,
            final Predicate<? super O> isPresent, final ToDoubleFunction<? super O> getter) {
        final ObjIteratorEx<T> iter = iteratorEx();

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
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);
                        if (isPresent.test(opt)) {
                            next = getter.applyAsDouble(opt);
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractStream.this.isClosed()) {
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
    public <U> Stream<U> rangeMap(final BiPredicate<? super T, ? super T> sameRange, final BiFunction<? super T, ? super T, ? extends U> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        return groupConsecutive((first, previous, next) -> sameRange.test(first, next), Function.identity(), (previous, next) -> next, mapper);
    }

    private <A, R> Stream<R> groupConsecutive(final TriPredicate<? super T, ? super T, ? super T> belongs, final Function<T, A> start,
            final BiFunction<? super A, ? super T, A> add, final BiFunction<? super T, ? super A, ? extends R> finish) {
        final GroupScan<ObjIteratorEx<T>> scan = new GroupScan<>(this, iteratorEx());

        return newStream(consecutiveGroupIterator(scan, belongs, start, add, finish), false, null);
    }

    // In an instance method some compilers capture the enclosing stream even when unused.
    // Keep the source reachable only through GroupScan, which releases it on exhaustion.
    private static <T, A, R> ObjIteratorEx<R> consecutiveGroupIterator(final GroupScan<ObjIteratorEx<T>> scan,
            final TriPredicate<? super T, ? super T, ? super T> belongs, final Function<T, A> start, final BiFunction<? super A, ? super T, A> add,
            final BiFunction<? super T, ? super A, ? extends R> finish) {
        return new ObjIteratorEx<>() {
            private boolean pending;
            private T next;

            @Override
            public boolean hasNext() {
                return scan.ready(pending);
            }

            @Override
            public R next() throws NoSuchElementException {
                final T first;
                A value;
                final ObjIteratorEx<T> iter = scan.begin();
                try {
                    if (!pending) {
                        next = iter.next();
                        pending = true;
                    }

                    // A failed supplier, predicate or accumulation leaves the current candidate pending for a retry.
                    // Keep only the boundary element between groups, even when the last group exhausts the source.
                    first = next;
                    T previous = first;
                    value = start.apply(first);
                    pending = false;
                    next = null;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        next = iter.next();
                        pending = true;

                        if (!belongs.test(first, previous, next)) {
                            break;
                        }

                        value = add.apply(value, next);
                        previous = next;
                        pending = false;
                        next = null;
                    }
                } finally {
                    scan.end();
                }

                return finish.apply(first, value);
            }
        };
    }

    @Override
    public Stream<List<T>> collapse(final BiPredicate<? super T, ? super T> collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        return collapse(collapsible, Suppliers.ofList());
    }

    @Override
    public <C extends Collection<T>> Stream<C> collapse(final BiPredicate<? super T, ? super T> collapsible, final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(supplier, cs.supplier);

        return collapse((first, previous, next) -> collapsible.test(previous, next), supplier);
    }

    @Override
    public Stream<T> collapse(final BiPredicate<? super T, ? super T> collapsible, final BinaryOperator<T> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return collapse((first, previous, next) -> collapsible.test(previous, next), mergeFunction);
    }

    @Override
    public <U> Stream<U> collapse(final BiPredicate<? super T, ? super T> collapsible, final U init, final BiFunction<? super U, ? super T, U> operator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(operator, cs.mergeFunction); // the public parameter is named mergeFunction

        return collapse((first, previous, next) -> collapsible.test(previous, next), init, operator);
    }

    @Override
    public <R> Stream<R> collapse(final BiPredicate<? super T, ? super T> collapsible, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(collector, cs.collector);

        return collapse((first, previous, next) -> collapsible.test(previous, next), collector);
    }

    @Override
    public Stream<List<T>> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        return collapse(collapsible, Suppliers.ofList());
    }

    @Override
    public <C extends Collection<T>> Stream<C> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(supplier, cs.supplier);

        return groupConsecutive(collapsible, first -> {
            final C result = InternalUtil.checkCollectionDestination(supplier.get());
            result.add(first);
            return result;
        }, (result, next) -> {
            result.add(next);
            return result;
        }, (first, result) -> result);
    }

    @Override
    public Stream<T> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final BinaryOperator<T> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return groupConsecutive(collapsible, Function.identity(), mergeFunction, (first, result) -> result);
    }

    @Override
    public <U> Stream<U> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final U init,
            final BiFunction<? super U, ? super T, U> operator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(operator, cs.mergeFunction); // the public parameter is named mergeFunction

        return groupConsecutive(collapsible, first -> operator.apply(init, first), operator, (first, result) -> result);
    }

    @Override
    public <R> Stream<R> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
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

        return groupConsecutive(collapsible, first -> {
            final Object result = supplier.get();
            accumulator.accept(result, first);
            return result;
        }, (result, next) -> {
            accumulator.accept(result, next);
            return result;
        }, (first, result) -> identityFinish ? (R) result : finisher.apply(result));
    }

    @Override
    public Stream<T> scan(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator<>(iteratorEx(), null, false, Function.identity(), accumulator), false, null);
    }

    @Override
    public <U> Stream<U> scan(final U init, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        return scan(init, false, accumulator);
    }

    @Override
    public <U> Stream<U> scan(final U init, final boolean initIncluded, final BiFunction<? super U, ? super T, U> accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator<>(iteratorEx(), init, initIncluded, null, accumulator), false, null);
    }

    private static final class ScanIterator<T, U> extends ObjIteratorEx<U> {
        private ObjIteratorEx<T> input;
        private BiFunction<? super U, ? super T, U> accumulator;
        private Function<T, U> firstValue;
        private U prefix;
        private boolean emitInitial;
        private boolean reading;

        ScanIterator(final ObjIteratorEx<T> input, final U init, final boolean initIncluded, final Function<T, U> firstValue,
                final BiFunction<? super U, ? super T, U> accumulator) {
            this.input = input;
            this.accumulator = accumulator;
            this.firstValue = firstValue;
            prefix = init;
            emitInitial = initIncluded;
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            if (emitInitial) {
                return true;
            }
            if (input == null) {
                return false;
            }

            reading = true;
            try {
                if (input.hasNext()) {
                    return true;
                }
                // The source may release its own resources on the first end probe.
                input = null;
                accumulator = null;
                firstValue = null;
                prefix = null;
                return false;
            } finally {
                reading = false;
            }
        }

        @Override
        public U next() throws NoSuchElementException {
            checkSelection(reading);
            if (emitInitial) {
                emitInitial = false;
                return prefix;
            }
            if (input == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Guard both callbacks. A recursive read could overwrite a prefix that the outer
            // accumulator still needs. Commit the new value only after a successful read.
            reading = true;
            try {
                final T value = input.next();
                if (firstValue != null) {
                    prefix = firstValue.apply(value);
                    firstValue = null;
                } else {
                    prefix = accumulator.apply(prefix, value);
                }
                return prefix;
            } finally {
                reading = false;
            }
        }
    }

    @Override
    public Stream<List<T>> split(final int chunkSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return split(chunkSize, IntFunctions.ofList());
    }

    @Override
    public Stream<List<T>> split(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return split(predicate, Suppliers.ofList());
    }

    // Only break element-by-element walks into batches. A specialized advance can skip a virtual range
    // of Long.MAX_VALUE elements in one step, even when it makes no guarantees about failure.
    private boolean advanceSplitSource(final ObjIteratorEx<?> input, long n, final long[] left) {
        final int kind = ObjIteratorEx.skipKind(input);
        while (n > 0) {
            if (left != null) {
                left[0] = n;
            }
            // A walk can become a constant-time seek after the first cycle or a short prefix.
            // Recheck at batch boundaries and consume any callback-free run in a single step.
            final boolean walk = n > SCAN_CLOSED_CHECK_INTERVAL && input.advancesByWalking();
            if (isClosed()) {
                return true;
            }
            if (walk) {
                n -= input.skipBufferedResults(n);
                if (n == 0) {
                    break;
                }
            }
            final long batch = walk ? Math.min(n, SCAN_CLOSED_CHECK_INTERVAL) : n;
            // An adapter can forward a resumable skip without walking the input itself.
            // Retrying the full batch after a partial failure would move the split point.
            if (left != null) {
                try {
                    if (input.advanceForSplit(batch, left, kind) || isClosed()) {
                        return true;
                    }
                } catch (final Throwable failure) {
                    left[0] += n - batch;
                    throw failure;
                }
            } else if (ObjIteratorEx.skipReportingEnd(input, batch, kind) || isClosed()) {
                return true;
            }
            n -= batch;
        }
        return false;
    }

    private void drainSplitSource(final ObjIteratorEx<?> input) {
        if (isClosed() || input.tryDrainSplitTail()) {
            return;
        }
        // A cycle can hold more than Long.MAX_VALUE elements, so one advance may leave a suffix.
        while (!isClosed() && input.hasNext()) {
            if (input.traversalForSplit(false) == ObjIteratorEx.SplitTraversal.CYCLE) {
                // A seekable period can itself span Long.MAX_VALUE elements. Discard all
                // remaining rounds at once without computing their product in a long.
                input.countForTerminal(0, 0);
                return;
            }
            if (advanceSplitSource(input, Long.MAX_VALUE, null)) {
                return;
            }
        }
    }

    private void drainForSplitCount(final ObjIteratorEx<?> input, final boolean terminal) {
        if (!terminal && input.tryDrainSplitTail()) {
            return;
        }
        if (terminal && input.tryCountWithoutCaching(0, 0, null) >= 0) {
            return;
        }

        final ObjIteratorEx.SplitTraversal traversal = input.traversalForSplit(true);
        if (traversal == ObjIteratorEx.SplitTraversal.WALK) {
            // The ordinary count loop cannot notice cancellation on a long or endless input.
            drainSplitSource(input);
        } else if (terminal || traversal == ObjIteratorEx.SplitTraversal.CYCLE || input instanceof Stream.ConcatenatedIterator<?>
                || input.wideRemainingForCount() != null) {
            // Only the number of parts matters. A zero cap consumes even a cycle larger than Long.MAX_VALUE.
            input.countForTerminal(0, 0);
        } else {
            // A manual iterator must still be resumable if a source count fails.
            input.count();
        }
    }

    @Override
    public Stream<Stream<T>> splitAt(final int position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        return splitParts(position, null);
    }

    @Override
    public <R> Stream<R> splitAt(final int position, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(position, cs.position);
        checkArgNotNull(collector, cs.collector);

        return collectParts(splitAt(position), collector);
    }

    /**
     * Collects each of the two parts produced by {@code splitAt} with {@code collector}, keeping the positional
     * {@code [head, tail]} result. On a parallel stream the outer map and each part's collect run sequentially:
     * a parallel outer map could emit the tail before the head, and a parallel collect scrambles the order of the
     * elements inside each part - both contradict the "sequential only" contract of the Collector overloads. The
     * 2-element result is then switched back to this stream's parallel settings, as {@link #select(Class)} does.
     *
     * @param <R> the collector result type
     * @param parts the two part streams
     * @param collector collects each part
     * @return a stream of the two collected parts, in order
     */
    private <R> Stream<R> collectParts(final Stream<Stream<T>> parts, final Collector<? super T, ?, R> collector) {
        if (isParallel()) {
            //noinspection resource
            return parts.sequential()
                    .map(s -> s.sequential().collect(collector))
                    .parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return parts.map(s -> s.collect(collector));
        }
    }

    @Override
    public Stream<Stream<T>> splitAt(final Predicate<? super T> where) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(where, cs.where);

        return splitParts(0, where);
    }

    // A split commits its position only after the whole skip succeeds. A retry may resume
    // a partial source scan, but it has not lost either logical part. Use advance for a
    // discarded part: pulling it with next() would hand ownership to an unreachable child.
    abstract static class SplitParts<E> extends ObjIteratorEx<E> {
        @Override
        final boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        protected final boolean countFitsInLong() {
            return true;
        }

        @Override
        protected final long countForTerminal(final long skipped, final long cap) {
            // Even a huge source has at most two parts. Probing the size of a takeLast
            // buffer here would build the entire prefix just to check for overflow.
            final long total = countForTerminal();
            return total <= skipped ? 0 : Math.min(cap, total - skipped);
        }

        @Override
        abstract long remainingForCount();

        boolean observed() {
            return false;
        }
    }

    // An ordering callback can retain both arguments. A singleton never reaches the
    // comparator, so ownership is decided during traversal, not when creating the stage.
    private static SplitParts<?> splitCursor(IteratorEx<?> input) {
        while (input instanceof BoundCursor bound) {
            input = bound.input();
        }
        return input instanceof SplitParts<?> parts ? parts : null;
    }

    static boolean hasSplitParts(final IteratorEx<?> input) {
        return splitCursor(input) != null;
    }

    static boolean ownsSplitParts(final IteratorEx<?> input) {
        final SplitParts<?> parts = splitCursor(input);
        return parts != null && !parts.observed();
    }

    // A reordered tail can come first. When splitting a split, the new prefix can also
    // own a child. Retain only the children that need closing, independently of order.
    abstract static class HeldParts<E> extends SplitParts<E> implements LocalRunnable {
        private Stream<?> firstHeld;
        private Stream<?> secondHeld;
        private boolean observed;
        volatile boolean closed;

        @Override
        final boolean observed() {
            return observed;
        }

        // Coordinate all changes of ownership with closeResource(). Never run a
        // comparator, predicate, source traversal or close handler under this lock.
        final void hold(final Stream<?> child) {
            if (N.notEmpty(child.closeHandlers())) {
                if (firstHeld == null) {
                    firstHeld = child;
                } else {
                    secondHeld = child;
                }
            }
        }

        final void deliver(final Object value) {
            if (value == firstHeld) {
                firstHeld = null;
            } else if (value == secondHeld) {
                secondHeld = null;
            }
        }

        final void markObserved() {
            observed = true;
            firstHeld = null;
            secondHeld = null;
        }

        abstract void detach();

        void stop() {
            // Only asynchronous buffering has a worker to stop.
        }

        @Override
        public final void closeResource() {
            final Stream<?> a;
            final Stream<?> b;
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
                a = firstHeld;
                b = secondHeld;
                firstHeld = null;
                secondHeld = null;
                detach();
            }
            try (b;
                 a) {
                stop();
            }
        }

        @Override
        public final void run() {
            closeResource();
        }
    }

    // A two-part split has an exact size. Buffering both children in a tail queue would
    // transfer the source to the last child even if it is discarded or never requested.
    final Stream<T> firstPart(final ObjIteratorEx<T> elements, final boolean dropLast) {
        return newStream(new SplitParts<>() {
            private boolean consumed;

            @Override
            boolean observed() {
                return !ownsSplitParts(elements);
            }

            @Override
            long remainingForCount() {
                final long available = elements.remainingForCount();
                if (dropLast) {
                    return Math.max(0, available - 1);
                }
                if (consumed && available > 0) {
                    // step consumes the gap only on demand after the first part.
                    elements.advance(1);
                }
                return consumed ? 0 : Math.min(1, available);
            }

            @Override
            public boolean hasNext() {
                return remainingForCount() > 0;
            }

            @Override
            public T next() {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final T part = elements.next();
                consumed = true;
                return part;
            }

            @Override
            public void advance(final long distance) {
                if (distance > 0 && hasNext()) {
                    discardFirst(distance > 1);
                }
            }

            private void discardFirst(final boolean includeGap) {
                // Selecting the first part must still run its boundary predicate. A single
                // advance(2) would discard both parts without locating that boundary.
                elements.advance(1);
                consumed = true;
                if (!dropLast && includeGap) {
                    elements.advance(1);
                }
            }

            @Override
            public long count() {
                final long size = remainingForCount();
                if (size > 0) {
                    discardFirst(true);
                }
                return size;
            }
        }, isSorted(), comparator());
    }

    // A null predicate selects a positional split. Both forms commit the cursor only once
    // the prefix scan, source drain or handoff succeeds. A source or predicate callback can
    // close the owner at any point, but cannot borrow the unfinished part.
    private Stream<Stream<T>> splitParts(final int position, final Predicate<? super T> where) {
        final ObjIteratorEx<T> iter = iteratorEx();
        final InternalUtil.SplitPrefix<T> prefix = new InternalUtil.SplitPrefix<>();
        final LocalRunnable closeSource = newCloseHandler(this);
        // An array split is a pair of views. Its iterator can continue after closing its owner.
        final boolean stopAfterClose = !(this instanceof ArrayStream);

        final ObjIteratorEx<Stream<T>> parts = new SplitParts<>() { //NOSONAR
            private int cursor;
            private int skippedPrefix;
            private volatile boolean closed;
            private IteratorStream.PartBuffer<T> pending = position > 0 && hasSplitParts(iter) ? new IteratorStream.PartBuffer<>() : null;
            private boolean reading;
            private boolean sourceEnded;

            @Override
            public boolean hasNext() {
                checkSelection(reading);
                return cursor < 2 && !closed;
            }

            @Override
            long remainingForCount() {
                return hasNext() ? 2 - cursor : 0;
            }

            @Override
            public Stream<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                reading = true;
                try {
                    final Stream<T> part = cursor == 0 ? readPrefix() : transferTail();
                    cursor++;
                    return part;
                } finally {
                    reading = false;
                }
            }

            private Stream<T> readPrefix() {
                final IteratorStream.PartBuffer<T> stored = pending;
                final List<T> list;
                if (where != null) {
                    list = scanToBoundary(true);
                } else if (position == 0) {
                    return emptyPart();
                } else if (stored != null) {
                    return readNestedPrefix(stored);
                } else {
                    final int length = position - skippedPrefix;
                    list = prefix.read(Throwables.Iterator.<T, RuntimeException> of(iter), length, AbstractStream.this::isClosed);
                    sourceEnded = list.size() < length;
                }
                // Only this unbounded stream reads the snapshot. Its array never escapes as a typed result.
                @SuppressWarnings("unchecked")
                final T[] snapshot = (T[]) StreamBase.toArray(list);
                return newStreamWithTransferredCloseHandlers(snapshot, 0, snapshot.length, isSorted(), comparator(), null);
            }

            // A positional prefix of another split can own its source. Register each
            // child as it arrives so a failed read can be retried or abandoned safely.
            private Stream<T> readNestedPrefix(final IteratorStream.PartBuffer<T> stored) {
                final int length = position - skippedPrefix;
                sourceEnded = stored.gather(iter, length) < length;
                final Stream<T> result = newStreamWithTransferredCloseHandlers(stored, isSorted(), comparator(), LocalArrayDeque.of(stored));
                synchronized (prefix) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                    pending = null;
                }
                return result;
            }

            private List<T> scanToBoundary(final boolean collect) {
                final List<T> list = prefix.read(Throwables.Iterator.<T, RuntimeException> of(iter), where::test,
                        stopAfterClose ? AbstractStream.this::isClosed : null, collect);
                sourceEnded = !prefix.hasBoundary();
                return list;
            }

            private Stream<T> emptyPart() {
                return newStreamWithTransferredCloseHandlers((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator(), null);
            }

            private Stream<T> transferTail() {
                final ObjIteratorEx<T> tail;
                if (where == null) {
                    // Even an empty positional tail owns the source. Never probe it here:
                    // hasNext() can block, fail or invoke callbacks before the tail is used.
                    tail = sourceEnded ? ObjIteratorEx.empty() : iter;
                } else if (prefix.hasBoundaryForTail()) {
                    tail = new SplitTail<>(prefix.boundary(), iter);
                } else {
                    return emptyPart();
                }
                final Stream<T> result = newStreamWithTransferredCloseHandlers(tail, isSorted(), comparator(), LocalArrayDeque.of(closeSource));
                prefix.transfer();
                return result;
            }

            @Override
            protected long countForTerminal() {
                return countParts(true);
            }

            @Override
            public long count() {
                return countParts(false);
            }

            private long countParts(final boolean terminal) {
                if (!hasNext()) {
                    return 0;
                }
                reading = true;
                try {
                    if (!sourceEnded) {
                        drainForSplitCount(iter, terminal);
                    }
                    prefix.discard();
                    final long result = 2 - cursor;
                    cursor = 2;
                    return result;
                } finally {
                    reading = false;
                }
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || !hasNext()) {
                    return;
                }
                reading = true;
                try {
                    if (n == 1 && cursor == 0) {
                        if (where != null) {
                            scanToBoundary(false);
                        } else {
                            skipPrefix();
                            prefix.discard();
                        }
                        cursor = 1;
                    } else {
                        if (!sourceEnded) {
                            drainSplitSource(iter);
                        }
                        prefix.discard();
                        cursor = 2;
                    }
                } finally {
                    reading = false;
                }
            }

            private void skipPrefix() {
                final IteratorStream.PartBuffer<T> stored = pending;
                final int length = position - skippedPrefix;
                final int remaining = stored == null ? prefix.remaining(length) : length - (int) stored.remainingForCount();
                if (remaining == 0) {
                    return;
                }

                // A failed element-by-element skip can already have passed part of the prefix.
                // Track those values separately from the ones retained by an earlier read.
                final long[] left = { remaining };
                try {
                    sourceEnded = advanceSplitSource(iter, remaining, left);
                } catch (final Throwable failure) {
                    skippedPrefix += remaining - (int) left[0];
                    throw failure;
                }
            }

            @Override
            public void closeResource() {
                final IteratorStream.PartBuffer<T> stored;
                synchronized (prefix) {
                    closed = true;
                    prefix.stop();
                    stored = pending;
                    pending = null;
                }
                if (stored != null) {
                    stored.closeResource();
                }
            }
        };

        final LocalRunnable close = LocalRunnable.wrap((Runnable) () -> {
            if (stopAfterClose) {
                try {
                    parts.closeResource();
                } catch (final Throwable failure) {
                    if (!prefix.transferred()) {
                        closeAfterFailure(failure);
                    }
                    throw failure;
                }
            }
            if (!prefix.transferred()) {
                closeSource.run();
            }
        });
        return newStreamWithTransferredCloseHandlers(parts, false, null, LocalArrayDeque.of(close));
    }

    // A predicate split has already consumed the element that starts its tail. Store that
    // element separately from the split state so the tail can release it immediately.
    private static final class SplitTail<E> extends ObjIteratorEx<E> {
        private final ObjIteratorEx<E> input;
        private E first;
        private boolean pending = true;
        private boolean reading;
        private int sourceKind;

        SplitTail(final E boundary, final ObjIteratorEx<E> input) {
            first = boundary;
            this.input = input;
        }

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return input;
        }

        @Override
        ObjIteratorEx<?> seekSource(final boolean reserveLast) {
            return pending || reading ? this : input;
        }

        @Override
        long skipBufferedResults(final long limit) {
            return pending ? 0 : input.skipBufferedResults(limit);
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            return pending || input.hasNext();
        }

        @Override
        public E next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (!pending) {
                return input.next();
            }

            final E result = first;
            clearBoundary();
            return result;
        }

        private void clearBoundary() {
            first = null;
            pending = false;
        }

        @Override
        public void advance(final long n) {
            advanceTail(n, false, null);
        }

        @Override
        protected boolean advanceReportingEnd(final long n) {
            return advanceTail(n, true, null);
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            advanceTail(n, false, left);
        }

        private boolean advanceTail(final long n, final boolean reportEnd, final long[] left) {
            if (n <= 0) {
                return false;
            }
            checkSelection(reading);
            if (!pending) {
                return skipInput(n, reportEnd, left);
            }

            // Keep the boundary if the source fails. A recursive read from the source
            // must not claim it while we are still deciding whether to commit the skip.
            reading = true;
            try {
                if (left != null) {
                    left[0] = n - 1;
                }
                final boolean ended = n > 1 && skipInput(n - 1, reportEnd, left);
                clearBoundary();
                return ended;
            } catch (final Throwable failure) {
                if (left != null) {
                    left[0]++; // The boundary remains part of the unfinished skip.
                }
                throw failure;
            } finally {
                reading = false;
            }
        }

        private boolean skipInput(final long n, final boolean reportEnd, final long[] left) {
            if (reportEnd) {
                return ObjIteratorEx.skipReportingEnd(input, n, sourceKind());
            }
            if (left == null) {
                input.advance(n);
            } else if (sourceKind() == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                ObjIteratorEx.advanceAsBefore(input, n, left);
            } else {
                input.advanceResumably(n, left);
            }
            return false;
        }

        private int sourceKind() {
            if (sourceKind == 0) {
                sourceKind = ObjIteratorEx.skipKind(input);
            }
            return sourceKind;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return input.supportsFailureAtomicAdvance();
        }

        @Override
        long remainingForCount() {
            return pending ? -1 : input.remainingForCount();
        }

        @Override
        BigInteger wideRemainingForCount() {
            checkSelection(reading);
            reading = true;
            try {
                final BigInteger wide = input.wideRemainingForCount();
                return pending && wide != null ? wide.add(BigInteger.ONE) : wide;
            } finally {
                reading = false;
            }
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            checkSelection(reading);
            reading = true;
            try {
                final boolean includeFirst = pending && skipped == 0;
                final long prefix = pending && skipped > 0 ? skipped - 1 : skipped;
                final long total = input.countForTerminal(prefix, cap);
                clearBoundary();
                return includeFirst ? addCount(total, 1, cap) : total;
            } finally {
                reading = false;
            }
        }

        @Override
        public long count() {
            checkSelection(reading);
            reading = true;
            try {
                // A failing source count leaves the boundary available for a retry.
                final long tailCount = input.count();
                if (!pending) {
                    return tailCount;
                }
                clearBoundary();
                return Math.incrementExact(tailCount);
            } finally {
                reading = false;
            }
        }
    }

    @Override
    public <R> Stream<R> splitAt(final Predicate<? super T> where, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(where, cs.where);
        checkArgNotNull(collector, cs.collector);

        return collectParts(splitAt(where), collector);
    }

    @Override
    public Stream<List<T>> sliding(final int windowSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return sliding(windowSize, IntFunctions.ofList());
    }

    @Override
    public Stream<List<T>> sliding(final int windowSize, final int increment) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return sliding(windowSize, increment, IntFunctions.ofList());
    }

    @Override
    public <C extends Collection<T>> Stream<C> sliding(final int windowSize, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return sliding(windowSize, 1, collectionSupplier);
    }

    @Override
    public <R> Stream<R> sliding(final int windowSize, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return sliding(windowSize, 1, collector);
    }

    @Override
    public Stream<T> intersperse(final T delimiter) throws IllegalStateException {
        assertNotClosed();

        return newStream(new InterspersingIterator<>(iteratorEx(), delimiter), false, null);
    }

    /**
     * Inserts a delimiter only when another input remains. Adjacent stages encode the number
     * of delimiters before the next input as one pending bit per stage, outermost bit first.
     * Callback-free inputs can share a probe. Other inputs must observe every nested probe.
     *
     * @param <T> the element and delimiter type
     */
    private static final class InterspersingIterator<T> extends SelectionIterator<T> {
        private T delimiter;
        private boolean insert;

        InterspersingIterator(final ObjIteratorEx<T> input, final T delimiter) {
            super(input, false);
            this.delimiter = delimiter;
        }

        private boolean direct() {
            return directSteps == 0;
        }

        private boolean nested() {
            return input instanceof InterspersingIterator<?>;
        }

        private boolean grouped() {
            return direct() && nested();
        }

        private int depth() {
            int count = 1;
            ObjIteratorEx<?> cursor = input;
            while (cursor instanceof InterspersingIterator<?> stage) {
                count++;
                cursor = stage.input;
            }
            return count;
        }

        // Adjacent stages over arrays, repeated values and plain list cursors can
        // share a probe. User cursors keep the original calls and reentry checks.
        private ObjIteratorEx<T> baseInput() {
            ObjIteratorEx<T> base = this;
            while (base instanceof InterspersingIterator<T> stage) {
                base = stage.input;
            }
            return base;
        }

        private void finishGroup() {
            ObjIteratorEx<?> cursor = this;
            while (cursor instanceof InterspersingIterator<?> stage) {
                cursor = stage.input;
                stage.finish();
            }
        }

        // Delimiters occur only between values. The last value always belongs to the source,
        // even when a retained alias has consumed part of the pending delimiter run.
        private Optional<T> lastDirect() {
            final ObjIteratorEx<T> base = baseInput();
            if (base == null || !base.hasNext()) {
                finishGroup();
                return Optional.empty();
            }
            if (base instanceof LastSelection source) {
                source.retainLast();
            } else if (base.supportsFailureAtomicAdvance()) {
                final long remaining = base.remainingForCount();
                if (remaining > 1) {
                    base.advance(remaining - 1);
                }
            }

            // A failed list read must leave any retained cursor positioned
            // after all preceding delimiters.
            ObjIteratorEx<T> cursor = this;
            while (cursor instanceof InterspersingIterator<T> stage) {
                stage.insert = false;
                cursor = stage.input;
            }
            final T value = base.readLastAfterProbe();
            finishGroup();
            return Optional.of(value);
        }

        private long drainListSource() {
            final ObjIteratorEx<T> base = baseInput();
            return base == null ? 0 : base.drainPlainList();
        }

        @Override
        long drainSmallList() {
            if (!grouped()) {
                return super.drainSmallList();
            }
            // Even with all delimiters pending, an int-sized list can be doubled
            // 32 times without exceeding the long count used by this fast path.
            final int depth = depth();
            if (depth > Integer.SIZE) {
                return -1;
            }
            final long count = drainListSource();
            if (count < 0) {
                return -1;
            }
            final long result = boundedSize(count, depth);
            finishGroup();
            return result;
        }

        private long boundedSize(final long size, final int depth) {
            if (size <= 0) {
                return size;
            }
            final long pending = pendingDelimiters();
            if (pending == Long.MAX_VALUE || size > 1 && (depth >= Long.SIZE - 1 || size - 1 > (Long.MAX_VALUE - pending - 1) >>> depth)) {
                return Long.MAX_VALUE;
            }
            return ((size - 1) << depth) + pending + 1;
        }

        private long pendingDelimiters() {
            long pending = 0;
            int depth = 0;
            ObjIteratorEx<?> cursor = this;
            while (cursor instanceof InterspersingIterator<?> stage) {
                if (stage.insert) {
                    if (depth >= Long.SIZE - 1) {
                        return Long.MAX_VALUE;
                    }
                    pending |= 1L << depth;
                }
                depth++;
                cursor = stage.input;
            }
            return pending;
        }

        // A plain list cursor cannot report its size. A successful probe still
        // guarantees all delimiters before the next real value, even when that
        // value is reserved for a last-element callback.
        private long skipPending(final long limit) {
            final long count = Math.min(limit, pendingDelimiters());
            if (count == 0) {
                return 0;
            }
            final ObjIteratorEx<T> base = baseInput();
            if (base == null || !base.hasNext()) {
                return 0;
            }
            advanceKnown(count);
            return count;
        }

        private BigInteger groupSize(final boolean counting, final boolean reserveLast) {
            final ObjIteratorEx<T> base = baseInput();
            if (base == null) {
                return BigInteger.ZERO;
            }
            final BigInteger available = counting ? IteratorStream.beforeLastSource(base).knownSizeForCount() : positionSize(base, reserveLast);
            if (available == null && reserveLast && selected
                    && (direct() || canRepeatProbe(IteratorStream.beforeLastSource(base)) || IteratorStream.hasPlainListSource(base))) {
                // A repeated probe is safe, but the following value must still
                // perform its list mutation check or invoke its mapper.
                return base.hasNext() ? expand(BigInteger.ONE) : BigInteger.ZERO;
            }
            return expand(available);
        }

        // Each layer doubles the number of gaps. A pending delimiter at depth i
        // contributes 2^i additional outputs, but only if another input remains.
        private BigInteger expand(final BigInteger size) {
            if (size == null || size.signum() == 0) {
                return size;
            }
            final int depth = depth();
            if (size.bitLength() < Long.SIZE) {
                final long bounded = boundedSize(size.longValue(), depth);
                if (bounded < Long.MAX_VALUE) {
                    return BigInteger.valueOf(bounded);
                }
            }
            return expandDelimiters(size, depth);
        }

        @Override
        void finish() {
            selected = false;
            input = null;
            delimiter = null;
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            if (input == null) {
                return false;
            }

            if (!direct() && nested()) {
                readNested(false);
                return input != null;
            }

            if (grouped()) {
                ObjIteratorEx<T> base = this;
                while (base instanceof InterspersingIterator<T> stage) {
                    stage.selected = true;
                    base = stage.input;
                }
                if (base != null && base.hasNext()) {
                    return true;
                }
                finishGroup();
                return false;
            }

            reading = true;
            try {
                if (!input.hasNext()) {
                    finish();
                    return false;
                }
                selected = true;
                return true;
            } finally {
                reading = false;
            }
        }

        @Override
        public T next() {
            if (!direct() && nested()) {
                return readNested(true);
            }

            // A probe or read can re-enter the iterator before the delimiter position is committed.
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (insert) {
                insert = false;
                return delimiter;
            }

            if (grouped()) {
                ObjIteratorEx<T> cursor = this;
                while (cursor instanceof InterspersingIterator<T> stage && !stage.insert) {
                    cursor = stage.input;
                }
                // Commit the flags after a possible fail-fast list read succeeds.
                final T value;
                if (cursor instanceof InterspersingIterator<T> stage) {
                    value = stage.delimiter;
                    stage.insert = false;
                } else {
                    value = cursor.next();
                }
                ObjIteratorEx<T> previous = this;
                while (previous != cursor) {
                    final InterspersingIterator<T> stage = (InterspersingIterator<T>) previous;
                    stage.insert = true;
                    previous = stage.input;
                }
                return value;
            }

            reading = true;
            try {
                final T value = input.next();
                insert = true;
                return value;
            } finally {
                reading = false;
            }
        }

        /**
         * Walks an entire chain without recursion. A nested next() probes once for each stage it
         * enters, stopping at the first pending delimiter. The source can fail or reenter during
         * any probe, so each entered stage stays guarded until the read succeeds or unwinds.
         *
         * @param pull whether to consume the next value
         * @return the value when reading, or null for a probe
         * @throws NoSuchElementException if the input ends during a read
         * @throws IllegalStateException if a callback reenters an active stage
         */
        private T readNested(final boolean pull) {
            ObjIteratorEx<T> base = this;
            ObjIteratorEx<T> producer = null;
            InterspersingIterator<T> exhausted = null;
            try {
                while (base instanceof InterspersingIterator<T> stage) {
                    checkSelection(stage.reading);
                    stage.reading = true;
                    base = stage.input;
                }

                InterspersingIterator<T> current = this;
                for (;;) {
                    if (base == null || !base.hasNext()) {
                        exhausted = current;
                        if (pull) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }
                        return null;
                    }
                    if (!selected) {
                        ObjIteratorEx<T> cursor = this;
                        while (cursor instanceof InterspersingIterator<T> stage) {
                            stage.selected = true;
                            cursor = stage.input;
                        }
                    }
                    if (!pull) {
                        return null;
                    }
                    if (current.insert) {
                        current.insert = false;
                        producer = current;
                        return current.delimiter;
                    }
                    if (!(current.input instanceof InterspersingIterator<T> child)) {
                        final T value = base.next();
                        producer = base;
                        return value;
                    }
                    current = child;
                }
            } finally {
                // Only ancestors of the producer consumed a value. On reentry, base is
                // the first already guarded stage and belongs to the outer call.
                ObjIteratorEx<T> cursor = this;
                while (cursor != base) {
                    final InterspersingIterator<T> stage = (InterspersingIterator<T>) cursor;
                    stage.reading = false;
                    if (stage == producer) {
                        producer = null;
                    } else if (producer != null) {
                        stage.insert = true;
                    }
                    cursor = stage.input;
                }
                if (exhausted != null) {
                    exhausted.finishGroup();
                }
            }
        }

        @Override
        long remainingForCount() {
            if (input == null) {
                return 0;
            }
            if (!selected) {
                return -1;
            }
            if (nested()) {
                final ObjIteratorEx<T> base = baseInput();
                if (base == null) {
                    return 0;
                }
                return base.supportsFailureAtomicAdvance() ? boundedSize(base.remainingForCount(), depth()) : -1;
            }
            return input.supportsFailureAtomicAdvance() ? outputSize(input.remainingForCount()) : -1;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return remainingForCount() >= 0;
        }

        // There is no trailing delimiter. A pending delimiter adds one output
        // only if there is another input value for it to precede.
        @Override
        long outputSize(final long size) {
            if (size <= 0) {
                return size;
            }
            return size > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : size * 2 - (insert ? 0 : 1);
        }

        @Override
        BigInteger outputSize(final BigInteger size) {
            return size == null || size.signum() == 0 ? size : size.shiftLeft(1).subtract(insert ? BigInteger.ZERO : BigInteger.ONE);
        }

        @Override
        public void advanceKnown(final BigInteger outputs, final boolean reserveLast) {
            if (nested()) {
                // An odd distance toggles the pending delimiter. Starting on a value rounds
                // that half up. Carry the rounding bit across layers to shift the magnitude once.
                final int bits = outputs.bitLength();
                int shift = 0;
                boolean carry = false;
                boolean endsOnDelimiter = false;
                ObjIteratorEx<?> cursor = this;
                while (cursor instanceof InterspersingIterator<?> stage) {
                    if (shift < bits || carry) {
                        if (outputs.testBit(shift) != carry) {
                            stage.insert = !stage.insert;
                            carry = stage.insert;
                        }
                        endsOnDelimiter |= !stage.insert;
                        shift++;
                    } else if (direct()) {
                        return;
                    }
                    cursor = stage.input;
                }

                final BigInteger whole = outputs.shiftRight(shift);
                advancePosition(cursor, carry ? whole.add(BigInteger.ONE) : whole, reserveLast);
                if (endsOnDelimiter && !direct()) {
                    // A pending step gap must be discharged before delivering a delimiter.
                    cursor.hasNext();
                }
                return;
            }
            final boolean odd = outputs.testBit(0);
            final BigInteger values = outputs.shiftRight(1).add(odd && !insert ? BigInteger.ONE : BigInteger.ZERO);
            advancePosition(input, values, reserveLast);
            finishAdvance(odd);
        }

        @Override
        void advanceKnown(final long outputs) {
            if (!direct() && nested()) {
                advanceKnown(BigInteger.valueOf(outputs), false);
                return;
            }
            if (grouped()) {
                long distance = outputs;
                ObjIteratorEx<?> cursor = this;
                while (cursor instanceof InterspersingIterator<?> stage && distance > 0) {
                    final boolean odd = (distance & 1) != 0;
                    distance = distance / 2 + (odd && !stage.insert ? 1 : 0);
                    stage.insert ^= odd;
                    cursor = stage.input;
                }
                if (distance > 0) {
                    cursor.advance(distance);
                }
                return;
            }
            final boolean odd = (outputs & 1) != 0;
            final long values = outputs / 2 + (odd && !insert ? 1 : 0);
            if (values > 0) {
                input.advance(values);
            }
            finishAdvance(odd);
        }

        private void finishAdvance(final boolean odd) {
            insert ^= odd;
            // A delimiter is emitted only after confirming the following value. Even in a known
            // run, that probe can move a retained upstream cursor across a pending step gap.
            if (!insert && !(input instanceof DirectSelection)) {
                input.hasNext();
            }
        }

        @Override
        long countKnown(final BigInteger size, final long skipped, final long cap) {
            final long result;
            if (size.bitLength() < Long.SIZE - 1) {
                final long total = outputSize(size.longValue());
                result = total <= skipped ? 0 : Math.min(cap, total - skipped);
            } else {
                result = InternalUtil.countAfterSkipping(outputSize(size), skipped, cap);
            }
            if (nested()) {
                final ObjIteratorEx<T> base = baseInput();
                if (base != null) {
                    base.countForTerminal(0, 0);
                }
                finishGroup();
            } else {
                input.countForTerminal(0, 0);
            }
            return result;
        }
    }

    @Override
    public Stream<T> onFirst(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final Function<? super T, ? extends T> mapperForFirst = t -> {
            action.accept(t);
            return t;
        };

        return mapFirst(mapperForFirst);
    }

    @Override
    public Stream<T> onLast(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final Function<? super T, ? extends T> mapperForLast = t -> {
            action.accept(t);
            return t;
        };

        return mapLast(mapperForLast);
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.Consumer<? super T, E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        forEach(action, Fn.emptyAction());
    }

    @Override
    public <E extends Exception> void forEachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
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
    public <E extends Exception> void forEachUntil(final Throwables.BiConsumer<? super T, MutableBoolean, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final MutableBoolean flagToBreak = MutableBoolean.of(false);

        forEachUntil(flagToBreak, t -> action.accept(t, flagToBreak));
    }

    @Override
    public <E extends Exception> void forEachUntil(final MutableBoolean flagToBreak, final Throwables.Consumer<? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flagToBreak, cs.flagToBreak);
        checkArgNotNull(action, cs.action);

        forEachUntilSequentially(flagToBreak, action);
    }

    /**
     * Runs {@code action} for each element while {@code flagToBreak} is {@code false}, consuming from the
     * source exactly the elements it delivers.
     *
     * <p>{@code takeWhile(v -> flagToBreak.isFalse())} cannot be used for this: {@code takeWhile.hasNext()}
     * has to pull an element before it can test the predicate, so it reads one element past the stop point,
     * and reads one element even when the flag is already {@code true} - which contradicts the documented
     * guarantee that a flag set at the start iterates nothing. {@code Seq.forEachUntil} uses this same plain
     * loop for exactly this reason.
     *
     * @throws E if {@code action} throws while processing an element
     */
    final <E extends Exception> void forEachUntilSequentially(final MutableBoolean flagToBreak, final Throwables.Consumer<? super T, E> action) throws E {
        try {
            final ObjIteratorEx<T> iter = iteratorEx();

            while (flagToBreak.isFalse() && iter.hasNext()) {
                action.accept(iter.next());
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> void forEachPair(final Throwables.BiConsumer<? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        forEachPair(1, action);
    }

    @Override
    public <E extends Exception> void forEachTriple(final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        forEachTriple(1, action);
    }

    @Override
    public <K> Stream<Entry<K, List<T>>> groupBy(final Function<? super T, ? extends K> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        return groupBy(keyMapper, Suppliers.ofMap());
    }

    @Override
    public <K> Stream<Entry<K, List<T>>> groupBy(final Function<? super T, ? extends K> keyMapper, final Supplier<? extends Map<K, List<T>>> mapFactory)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupBy(keyMapper, Fn.identity(), mapFactory);
    }

    @Override
    public <K, V> Stream<Entry<K, List<V>>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return groupBy(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V> Stream<Map.Entry<K, List<V>>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Supplier<? extends Map<K, List<V>>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupBy(keyMapper, valueMapper, Collectors.toList(), mapFactory);
    }

    @Override
    public <K, D> Stream<Entry<K, D>> groupBy(final Function<? super T, ? extends K> keyMapper, final Collector<? super T, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupBy(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, D> Stream<Entry<K, D>> groupBy(final Function<? super T, ? extends K> keyMapper, final Collector<? super T, ?, D> downstream,
            final Supplier<? extends Map<K, D>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupBy(keyMapper, Fn.identity(), downstream, mapFactory);
    }

    @Override
    public <K, V, D> Stream<Entry<K, D>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Collector<? super V, ?, D> downstream) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupBy(keyMapper, valueMapper, downstream, Suppliers.ofMap());
    }

    /**
     * Returns a view of this stream's remaining elements with identical sequential/parallel configuration and no close
     * handlers, so terminal-backed intermediate stages ({@code groupBy}, {@code partitionBy}) can materialize the map on
     * first traversal while deferring this stream's {@code onClose} handlers until the derived stream itself closes.
     */
    private Stream<T> viewWithoutCloseHandlers() {
        assertNotClosed();

        if (this instanceof ArrayStream<T> s) {
            return newStreamWithTransferredCloseHandlers(s.elements, s.fromIndex, s.toIndex, isSorted(), comparator(), null);
        } else {
            return newStreamWithTransferredCloseHandlers(iteratorEx(), isSorted(), comparator(), null);
        }
    }

    /**
     * Returns the stream of a terminal-backed intermediate stage ({@code groupBy}, {@code partitionBy}): the entries are
     * materialized by {@code iteratorSupplier} on the first traversal call, not by the call that builds the stage.
     * A failure of that materialization is cached and rethrown by every later traversal call. Closing the returned
     * stream drops the materialized entries and then runs this stream's close handlers; after that the iterator
     * reports no further elements, and an iterator that was never traversed does not call {@code iteratorSupplier}.
     *
     * @param <E> the element type of the returned stream
     * @param iteratorSupplier materializes the remaining elements of the supplied view and returns the result iterator
     * @return the deferred stream
     */
    private <E> Stream<E> deferredEntryStream(final Function<Stream<T>, ? extends Iterator<E>> iteratorSupplier) {
        final DeferredEntryIterator<T, E> iter = new DeferredEntryIterator<>(this, iteratorSupplier);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    private static final class DeferredEntryIterator<S, T> extends ObjIteratorEx<T> implements LocalRunnable {
        private AbstractStream<S> source;
        private Function<Stream<S>, ? extends Iterator<T>> materializer;
        private Iterator<T> delegate;
        private Throwable failure;
        private volatile boolean closed;
        // Reader-owned recursion guard; kept separate from materializer so a concurrent
        // closeResource() clearing materializer before volatile closed is visible cannot look recursive.
        private boolean loading;

        DeferredEntryIterator(final AbstractStream<S> source, final Function<Stream<S>, ? extends Iterator<T>> materializer) {
            this.source = source;
            this.materializer = materializer;
        }

        @Override
        public boolean hasNext() {
            final Iterator<T> current = get();
            // A user-supplied map can close the stage from its own entry iterator.
            return current != null && current.hasNext() && !closed;
        }

        @Override
        public T next() throws NoSuchElementException {
            final Iterator<T> current = get();
            if (current == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return current.next();
        }

        private Iterator<T> get() {
            final Iterator<T> current = delegate;
            if (current != null || closed) {
                return closed ? null : current;
            }
            if (loading) {
                throw new IllegalStateException("Recursive entry materialization");
            }

            final Throwable error = failure;
            final AbstractStream<S> input = source;
            final Function<Stream<S>, ? extends Iterator<T>> loader = materializer;
            if (closed) {
                return null;
            }
            if (error != null) {
                throw rethrowCachedFailure(error);
            }
            if (input == null || loader == null) {
                // A concurrent close may already have detached either reference.
                return null;
            }

            // A failed load is final. Release the source, key mapper and collectors on either outcome.
            source = null;
            materializer = null;
            loading = true;
            try {
                final Stream<S> view;
                try {
                    view = input.viewWithoutCloseHandlers();
                } catch (final IllegalStateException e) {
                    // Closing this stage detaches us before closing the source. If it won the race
                    // with acquisition, the iterator is exhausted. A separately closed source still
                    // fails, and exceptions from mappers, collectors or map factories stay visible.
                    if (closed && input.isClosed()) {
                        return null;
                    }
                    throw e;
                }
                if (!closed) {
                    delegate = N.requireNonNull(loader.apply(view), "Map entry iterator is null");
                }
            } catch (final Throwable e) {
                failure = e;
                throw e;
            } finally {
                loading = false;
                if (closed) {
                    delegate = null;
                    failure = null;
                }
            }
            return delegate;
        }

        @Override
        public void closeResource() {
            closed = true;
            source = null;
            materializer = null;
            delegate = null;
            failure = null;
        }

        @Override
        public void run() {
            closeResource();
        }
    }

    @Override
    public <K, V, D> Stream<Entry<K, D>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Collector<? super V, ?, D> downstream, final Supplier<? extends Map<K, D>> mapFactory)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return deferredEntryStream(view -> view.groupTo(Fn.from(keyMapper), Fn.from(valueMapper), downstream, mapFactory).entrySet().iterator());
    }

    @Override
    public <K, V> Stream<Entry<K, V>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final BinaryOperator<V> mergeFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return groupBy(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, V> Stream<Entry<K, V>> groupBy(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final BinaryOperator<V> mergeFunction, final Supplier<? extends Map<K, V>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return deferredEntryStream(view -> view.toMap(Fn.from(keyMapper), Fn.from(valueMapper), mergeFunction, mapFactory).entrySet().iterator());
    }

    @Override
    public Stream<Entry<Boolean, List<T>>> partitionBy(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return partitionBy(predicate, Collectors.toList());
    }

    @Override
    public <D> Stream<Entry<Boolean, D>> partitionBy(final Predicate<? super T> predicate, final Collector<? super T, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(downstream, cs.downstream);

        return deferredEntryStream(view -> view.partitionTo(Fn.from(predicate), downstream).entrySet().iterator());
    }

    @Override
    public EntryStream<Boolean, List<T>> partitionByToEntry(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return partitionByToEntry(predicate, Collectors.toList());
    }

    @Override
    public <D> EntryStream<Boolean, D> partitionByToEntry(final Predicate<? super T> predicate, final Collector<? super T, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        //noinspection resource
        return partitionBy(predicate, downstream).mapToEntry(Fn.identity());
    }

    @Override
    public <K> EntryStream<K, List<T>> groupByToEntry(final Function<? super T, ? extends K> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        return groupByToEntry(keyMapper, Suppliers.ofMap());
    }

    @Override
    public <K> EntryStream<K, List<T>> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Supplier<? extends Map<K, List<T>>> mapFactory)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupByToEntry(keyMapper, Fn.identity(), mapFactory);
    }

    @Override
    public <K, V> EntryStream<K, List<V>> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return groupByToEntry(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V> EntryStream<K, List<V>> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Supplier<? extends Map<K, List<V>>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        //noinspection resource
        return groupBy(keyMapper, valueMapper, mapFactory).mapToEntry(Fn.identity());
    }

    @Override
    public <K, D> EntryStream<K, D> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Collector<? super T, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupByToEntry(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, D> EntryStream<K, D> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Collector<? super T, ?, D> downstream,
            final Supplier<? extends Map<K, D>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        //noinspection resource
        return groupBy(keyMapper, downstream, mapFactory).mapToEntry(Fn.identity());
    }

    @Override
    public <K, V, D> EntryStream<K, D> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Collector<? super V, ?, D> downstream) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupByToEntry(keyMapper, valueMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, V, D> EntryStream<K, D> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final Collector<? super V, ?, D> downstream, final Supplier<? extends Map<K, D>> mapFactory)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        //noinspection resource
        return groupBy(keyMapper, valueMapper, downstream, mapFactory).mapToEntry(Fn.identity());
    }

    @Override
    public <K, V> EntryStream<K, V> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final BinaryOperator<V> mergeFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return groupByToEntry(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, V> EntryStream<K, V> groupByToEntry(final Function<? super T, ? extends K> keyMapper, final Function<? super T, ? extends V> valueMapper,
            final BinaryOperator<V> mergeFunction, final Supplier<? extends Map<K, V>> mapFactory) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        //noinspection resource
        return groupBy(keyMapper, valueMapper, mergeFunction, mapFactory).mapToEntry(Fn.identity());
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMap(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMap(keyMapper, valueMapper, Fn.throwingMerger(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return toMap(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, E extends Exception> Map<K, List<T>> groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        return groupTo(keyMapper, Suppliers.ofMap());
    }

    @Override
    public <K, M extends Map<K, List<T>>, E extends Exception> M groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupTo(keyMapper, Collectors.toList(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, List<V>> groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return groupTo(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, List<V>>, E extends Exception, E2 extends Exception> M groupTo(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Throwables.Function<? super T, ? extends V, E2> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupTo(keyMapper, valueMapper, Collectors.toList(), mapFactory);
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Collector<? super T, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Collector<? super T, ?, D> downstream, final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return groupTo(keyMapper, Fn.identity(), downstream, mapFactory);
    }

    @Override
    public <K, V, D, E extends Exception, E2 extends Exception> Map<K, D> groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, valueMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, V, D, M extends Map<K, D>, E extends Exception, E2 extends Exception> M groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super V> downstreamAccumulator = (BiConsumer<Object, ? super V>) downstream.accumulator();
            final boolean isIdentityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            T next = null;

            while (iter.hasNext()) {
                next = iter.next();
                // A null key is ordinary here. Maps that disallow it report their own exception.
                key = keyMapper.apply(next);

                if ((v = intermediate.get(key)) == null) {
                    v = downstreamSupplier.get();
                    intermediate.put(key, v);
                }

                downstreamAccumulator.accept(v, valueMapper.apply(next));
            }

            if (!isIdentityFinish) {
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
    public <K, E extends Exception> Map<K, List<T>> flatGroupTo(final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);

        return flatGroupTo(flatKeyExtractor, Suppliers.ofMap());
    }

    @Override
    public <K, M extends Map<K, List<T>>, E extends Exception> M flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return flatGroupTo(flatKeyExtractor, BiFunctions.selectSecond(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, List<V>> flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Throwables.BiFunction<? super K, ? super T, ? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return flatGroupTo(flatKeyExtractor, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, List<V>>, E extends Exception, E2 extends Exception> M flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Throwables.BiFunction<? super K, ? super T, ? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return flatGroupTo(flatKeyExtractor, valueMapper, Collectors.toList(), mapFactory);
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> flatGroupTo(final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Collector<? super T, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(downstream, cs.downstream);

        return flatGroupTo(flatKeyExtractor, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor, final Collector<? super T, ?, D> downstream,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return flatGroupTo(flatKeyExtractor, BiFunctions.selectSecond(), downstream, mapFactory);
    }

    @Override
    public <K, V, D, E extends Exception, E2 extends Exception> Map<K, D> flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Throwables.BiFunction<? super K, ? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);

        return flatGroupTo(flatKeyExtractor, valueMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <K, V, D, M extends Map<K, D>, E extends Exception, E2 extends Exception> M flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Throwables.BiFunction<? super K, ? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super V> downstreamAccumulator = (BiConsumer<Object, ? super V>) downstream.accumulator();
            final boolean isIdentityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;

            Collection<? extends K> ks = null;
            Object v = null;

            T next = null;

            while (iter.hasNext()) {
                next = iter.next();
                ks = flatKeyExtractor.apply(next);

                if (N.notEmpty(ks)) {
                    for (final K k : ks) {
                        // deep review 2026-11-30 (round 13, F6): a null key is an ordinary key, as in groupTo since round 12
                        // (D1); a map from mapFactory that cannot hold it fails with its own exception.
                        if ((v = intermediate.get(k)) == null) {
                            v = downstreamSupplier.get();
                            intermediate.put(k, v);
                        }

                        downstreamAccumulator.accept(v, valueMapper.apply(k, next));
                    }
                }
            }

            if (!isIdentityFinish) {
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
    public <E extends Exception> Map<Boolean, List<T>> partitionTo(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return partitionTo(predicate, Collectors.toList());
    }

    @Override
    public <D, E extends Exception> Map<Boolean, D> partitionTo(final Throwables.Predicate<? super T, E> predicate, final Collector<? super T, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(downstream, cs.downstream);

        if (!isParallel()) {
            return partitionToSequentially(predicate, downstream);
        }

        final Throwables.Function<T, Boolean, E> keyMapper = predicate::test;

        final Supplier<Map<Boolean, D>> mapFactory = () -> N.newHashMap(2);

        final Map<Boolean, D> map = groupTo(keyMapper, downstream, mapFactory);

        // Same contract as Seq.partitionTo: a LinkedHashMap that always iterates false-then-true, whatever
        // the encounter order of the two partitions (groupTo inserts keys in first-seen order).
        final Map<Boolean, D> result = new LinkedHashMap<>(4);

        if (map.size() == 2) {
            result.put(Boolean.FALSE, map.get(Boolean.FALSE));
            result.put(Boolean.TRUE, map.get(Boolean.TRUE));
        } else {
            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final boolean isIdentityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();

            result.put(Boolean.FALSE, map.containsKey(Boolean.FALSE) ? map.get(Boolean.FALSE)
                    : (isIdentityFinish ? (D) downstreamSupplier.get() : downstreamFinisher.apply(downstreamSupplier.get())));
            result.put(Boolean.TRUE, map.containsKey(Boolean.TRUE) ? map.get(Boolean.TRUE)
                    : (isIdentityFinish ? (D) downstreamSupplier.get() : downstreamFinisher.apply(downstreamSupplier.get())));
        }

        return result;
    }

    // deep review 2026-11-30 (round 10, P13): the sequential partitionTo, as Seq.partitionTo: one loop that tests the
    // predicate and accumulates into one of two containers, instead of groupTo(..) with a Boolean key and a HashMap lookup
    // per element and a LinkedHashMap rebuilt from that map (partitionTo(p, counting()) over 1,000,000 elements took about
    // 9 ms). The collector's callbacks run exactly as on that path: a partition's container is created when the partition
    // receives its first element; the finisher runs over the non-empty partitions in the order false, true (the iteration
    // order of groupTo's two-key HashMap), before the stream is closed; an empty partition gets its container (and the
    // finisher) after the close, false before true. The parallel streams keep the groupTo path.
    @SuppressWarnings("unchecked")
    private <D, E extends Exception> Map<Boolean, D> partitionToSequentially(final Throwables.Predicate<? super T, E> predicate,
            final Collector<? super T, ?, D> downstream) throws E {
        Object falseContainer = null;
        Object trueContainer = null;
        boolean hasFalse = false;
        boolean hasTrue = false;

        try {
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super T> downstreamAccumulator = (BiConsumer<Object, ? super T>) downstream.accumulator();
            final boolean isIdentityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();

            T next = null;

            while (iter.hasNext()) {
                next = iter.next();

                if (predicate.test(next)) {
                    if (trueContainer == null) { // re-asked while the supplier returns null, as groupTo's map lookup did
                        trueContainer = downstreamSupplier.get();
                        hasTrue = true;
                    }

                    downstreamAccumulator.accept(trueContainer, next);
                } else {
                    if (falseContainer == null) {
                        falseContainer = downstreamSupplier.get();
                        hasFalse = true;
                    }

                    downstreamAccumulator.accept(falseContainer, next);
                }
            }

            if (!isIdentityFinish) {
                if (hasFalse) {
                    falseContainer = downstreamFinisher.apply(falseContainer);
                }

                if (hasTrue) {
                    trueContainer = downstreamFinisher.apply(trueContainer);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        final Map<Boolean, D> result = new LinkedHashMap<>(4);

        if (hasFalse && hasTrue) {
            result.put(Boolean.FALSE, (D) falseContainer);
            result.put(Boolean.TRUE, (D) trueContainer);
        } else {
            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final boolean isIdentityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();

            result.put(Boolean.FALSE,
                    hasFalse ? (D) falseContainer : (isIdentityFinish ? (D) downstreamSupplier.get() : downstreamFinisher.apply(downstreamSupplier.get())));
            result.put(Boolean.TRUE,
                    hasTrue ? (D) trueContainer : (isIdentityFinish ? (D) downstreamSupplier.get() : downstreamFinisher.apply(downstreamSupplier.get())));
        }

        return result;
    }

    @Override
    public <K, E extends Exception> ListMultimap<K, T> toMultimap(final Throwables.Function<? super T, ? extends K, E> keyMapper)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        return toMultimap(keyMapper, Suppliers.ofListMultimap());
    }

    @Override
    public <K, V extends Collection<T>, M extends Multimap<K, T, V>, E extends Exception> M toMultimap(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMultimap(keyMapper, Fn.identity(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> ListMultimap<K, V> toMultimap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMultimap(keyMapper, valueMapper, Suppliers.ofListMultimap());
    }

    @Override
    public long sumInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.summingIntToLong(mapper));
    }

    @Override
    public long sumLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.summingLong(mapper));
    }

    @Override
    public double sumDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.summingDouble(mapper));
    }

    @Override
    public OptionalDouble averageInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.averagingIntOrEmpty(mapper));
    }

    @Override
    public OptionalDouble averageLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Keep the same rounding as LongStream.average() and the sequential iterator implementation.
        //noinspection resource
        return mapToLong(mapper).average();
    }

    @Override
    public OptionalDouble averageDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.averagingDoubleOrEmpty(mapper));
    }

    // A worker publishes the value and its position together. Readers use the volatile position
    // to stop searching beyond it. A matching null is distinct from no match until Optional.of.
    static final class OrderedMatch<E> {
        private final boolean first;
        private volatile boolean found;
        volatile long position;
        private E value;
        long nextPosition; // Iterator-backed streams assign positions under the source monitor.

        OrderedMatch(final boolean first) {
            this.first = first;
            position = first ? Long.MAX_VALUE : -1;
        }

        boolean found() {
            return found;
        }

        synchronized void offer(final long index, final E candidate) {
            if (!found || (first ? index < position : index > position)) {
                value = candidate;
                position = index;
                found = true;
            }
        }

        Optional<E> result() {
            return found() ? Optional.of(value) : Optional.empty();
        }
    }

    // Once the sorted and direct shortcuts have declined, the parallel reduction owns cleanup.
    // It combines values directly, without allocating one collector container per worker.
    final Optional<T> reduceExtremum(final Comparator<? super T> comparator, final boolean maximum) {
        return maximum ? reduce((a, b) -> comparator.compare(a, b) >= 0 ? a : b) : reduce((a, b) -> comparator.compare(a, b) <= 0 ? a : b);
    }

    @Override
    public List<T> minAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        return allExtrema(comparator, false);
    }

    @Override
    public List<T> maxAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        return allExtrema(comparator, true);
    }

    private List<T> allExtrema(final Comparator<? super T> comparator, final boolean maximum) {
        final boolean parts = this instanceof IteratorStream<T> input && hasSplitParts(input.elements);
        if (parts && isStandardOrder(comparator)) {
            // Two split children have no natural order. The sort buffer still owns both
            // if comparison fails and can transfer a lone child after a successful close.
            return sorted(comparator).toList();
        }
        if (isParallel() && !parts) {
            return maximum ? collect(Collectors.maxAll(comparator)) : collect(Collectors.minAll(comparator));
        }

        try {
            final ObjIteratorEx<T> iter = iteratorEx();
            if (parts && iter.remainingForCount() == 1) {
                return toList(); // No comparator will see the selected child.
            }

            List<T> result = new ArrayList<>();
            if (!iter.hasNext()) {
                return result;
            }

            T candidate = iter.next();
            result.add(candidate);
            final boolean sortedMin = !maximum && isSorted() && isSameComparator(comparator(), comparator);
            while (iter.hasNext()) {
                final T next = iter.next();
                final int cmp = comparator.compare(next, candidate);
                if (cmp == 0) {
                    result.add(next);
                } else if (sortedMin) {
                    break;
                } else if ((cmp > 0) == maximum) {
                    // Let an oversized array of earlier ties go when a better value appears.
                    if (result.size() > 16) {
                        result = new ArrayList<>();
                    } else {
                        result.clear();
                    }
                    result.add(next);
                    candidate = next;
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
    public <E extends Exception> Optional<T> findAny(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    // These terminals never return a split child or pass it to a user callback.
    // Reading the tail transfers ownership of its source, even for a string or
    // boolean result. Only close children still identifiable as split parts.
    private static <E> boolean consumeParts(final IteratorEx<E> parts, final Throwables.Predicate<? super E, RuntimeException> action) {
        while (parts.hasNext()) {
            final E value = parts.next();
            final Stream<?> part = ownsSplitParts(parts) ? (Stream<?>) value : null;
            try (part) {
                if (action.test(value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesEither(final T first, final T second) {
        if (this instanceof IteratorStream<T> stream && stream.useSeriesMembership()) {
            return stream.matchesSeries(first == second ? java.util.Collections.singleton(first) : Arrays.asList(first, second), false);
        }
        return matchesMember(first == second ? Fn.equal(first) : value -> N.equals(value, first) || N.equals(value, second), false);
    }

    private boolean matchesSet(final Set<T> set, final boolean all) {
        if (this instanceof IteratorStream<T> stream && stream.useSeriesMembership()) {
            return stream.matchesSeries(set, all);
        }
        return matchesMember(all ? value -> set.remove(value) && set.isEmpty() : set::contains, all);
    }

    private boolean matchesMember(final Throwables.Predicate<? super T, RuntimeException> predicate, final boolean forceSequential) {
        if (this instanceof IteratorStream<T> stream && hasSplitParts(stream.elements)) {
            return consumeParts(stream.elements, predicate);
        }
        return (forceSequential ? sequential() : this).anyMatch(predicate);
    }

    @SafeVarargs
    @Override
    public final boolean containsAll(final T... a) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(a)) {
                return true;
            } else if (a.length == 1 || (a.length == 2 && N.equals(a[0], a[1]))) {
                return matchesEither(a[0], a[0]);
            } else {
                return matchesSet(N.toSet(a), true);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public boolean containsAll(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(c)) {
                return true;
            } else if (c.size() == 1) {
                final T val = c instanceof List ? ((List<T>) c).get(0) : c.iterator().next();
                return matchesEither(val, val);
            } else {
                return matchesSet(N.newHashSet(c), true);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SafeVarargs
    @Override
    public final boolean containsAny(final T... a) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(a)) {
                return false;
            } else if (a.length == 1 || (a.length == 2 && N.equals(a[0], a[1]))) {
                return matchesEither(a[0], a[0]);
            } else if (a.length == 2) {
                return matchesEither(a[0], a[1]);
            } else {
                return matchesSet(N.toSet(a), false);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public boolean containsAny(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(c)) {
                return false;
            } else if (c.size() == 1) {
                final T val = c instanceof List ? ((List<T>) c).get(0) : c.iterator().next();
                return matchesEither(val, val);
            } else {
                return matchesSet(asMembershipSet(c), false);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    // Only these two exact classes may be reused: a null-hostile set (Set.of(..), a natural-order TreeSet) throws on a
    // null probe, and a set with its own equality rule (comparator TreeSet, identity set) would change the answer.
    @SuppressWarnings("unchecked")
    private static <T> Set<T> asMembershipSet(final Collection<? extends T> c) {
        return c.getClass() == java.util.HashSet.class || c.getClass() == java.util.LinkedHashSet.class ? (Set<T>) c : N.newHashSet(c);
    }

    @SafeVarargs
    @Override
    public final boolean containsNone(final T... a) throws IllegalStateException {
        return !containsAny(a);
    }

    @Override
    public boolean containsNone(final Collection<? extends T> c) throws IllegalStateException {
        return !containsAny(c);
    }

    @Override
    public Optional<T> first() throws IllegalStateException, NullPointerException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final Iterator<T> iter = iteratorEx();

            if (!iter.hasNext()) {
                return Optional.empty();
            }

            return selectedValue(iter, iter.next());
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    // Pulling a split child transfers the source to it. Until close succeeds the caller
    // cannot receive the result. Never close arbitrary values returned by a user mapper.
    final Optional<T> selectedValue(final Iterator<T> iter, final T value) {
        final Optional<T> result = Optional.of(value);
        if (iter instanceof IteratorEx<?> parts && ownsSplitParts(parts)) {
            try {
                close();
            } catch (final Throwable failure) {
                ((Stream<?>) value).closeAfterFailure(failure);
                throw failure;
            }
        }
        return result;
    }

    // A buffered end probe can close the upstream before a terminal hands the
    // selected part to the caller. Preserve the probe failure if that part also fails to close.
    private static boolean hasNextAfter(final Iterator<?> iter, final Object value) {
        try {
            return iter.hasNext();
        } catch (final Throwable failure) {
            if (iter instanceof IteratorEx<?> parts && ownsSplitParts(parts)) {
                ((Stream<?>) value).closeAfterFailure(failure);
            }
            throw failure;
        }
    }

    @Override
    public Optional<T> last() throws IllegalStateException, NullPointerException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();

            if (iter instanceof BoxedArray<?, T> array) {
                return array.drainLast();
            } else if (iter instanceof InterspersingIterator<T> layers && layers.direct()) {
                return layers.lastDirect();
            }

            final boolean parts = hasSplitParts(iter);
            if (parts && iter.remainingForCount() == 2) {
                // A limited split also implements LastSelection. Discard the first child
                // without claiming its close handlers through next().
                iter.advance(1);
            } else if (iter instanceof LastSelection source) {
                source.retainLast();
            }

            if (!iter.hasNext()) {
                return Optional.empty();
            }

            if (iter instanceof StepIterator<?> steps && steps.input instanceof DirectSelection) {
                // hasNext() already skipped the pending gap. Skip complete strides before boxing the final value.
                steps.skipBeforeLast(Long.MAX_VALUE);
            }

            if (!parts && iter.canReadWithoutCallback()) {
                return Optional.of(iter.readLastAfterProbe());
            }

            T next = iter.next();
            int batch = 1;
            int untilSeek = 1;
            while (hasNextAfter(iter, next)) {
                // A deferred source or cycle may become seekable after its first reads.
                // A concatenation may expose only the current run. Keep its last value
                // for ordinary iteration, including any pending last-value callback.
                if (--untilSeek == 0 && !parts) {
                    final BigInteger size = positionSize(iter, true);
                    if (size != null && size.compareTo(BigInteger.ONE) > 0) {
                        advancePosition(iter, size.subtract(BigInteger.ONE), true);
                        if (!iter.hasNext()) {
                            break;
                        }
                        batch = 1;
                    } else {
                        batch = Math.min(SCAN_CLOSED_CHECK_INTERVAL, batch * 2);
                    }
                    untilSeek = batch;
                }

                next = iter.next();
            }

            return selectedValue(iter, next);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Optional<T> elementAt(final long position) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position == 0) {
                return first();
            } else {
                //noinspection resource
                return skip(position).first();
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public Optional<T> onlyOne() throws IllegalStateException, TooManyElementsException, NullPointerException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final Iterator<T> iter = iteratorEx();

            if (!iter.hasNext()) {
                return Optional.empty();
            }

            // Check cardinality before wrapping: [null, x] must throw TooManyElementsException,
            // while a sole null element throws NullPointerException when wrapped below.
            final T first = iter.next();

            if (hasNextAfter(iter, first)) {
                if (iter instanceof IteratorEx<?> parts && ownsSplitParts(parts)) {
                    // No child escapes a failed cardinality check. Preserve that failure
                    // if releasing the source also fails, whichever part owns it.
                    try (Stream<?> a = (Stream<?>) first;
                         Stream<?> b = (Stream<?>) iter.next()) {
                        throw Collectors.onlyOneTooManyElements(a, b);
                    }
                }
                // deep review 2026-11-30 (round 11, E3): abbreviate each element as Seq.onlyOne does - an element's toString()
                // is arbitrary user data and may be huge or multi-line.
                throw Collectors.onlyOneTooManyElements(first, iter.next());
            }

            return selectedValue(iter, first);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Stream<T> rateLimited(final RateLimiter rateLimiter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(rateLimiter, cs.rateLimiter);

        final Consumer<T> action = it -> rateLimiter.acquire();

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public Stream<T> delay(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);

        final long millis = duration.toMillis();

        // deep review 2026-11-30 (round 12, D6): a negative duration is rejected (it was taken as no delay), as
        // Seq.delay(Duration) rejects it and with its message; the check closes this stream. Zero still means no delay.
        checkArgNotNegative(millis, cs.duration);

        if (millis == 0) {
            return this;
        }

        final Consumer<T> action = new Consumer<>() {
            private boolean isFirst = true;

            @Override
            public void accept(final T it) {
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
    public Stream<T> debounce(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(duration, cs.duration);
        final long millis = duration.toMillis();
        checkArgPositive(millis, cs.duration);

        if (isParallel()) {
            // Debounce is inherently sequential and time-ordered.
            return psp(s -> s.debounce(duration));
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        final long durationNanos = TimeUnit.MILLISECONDS.toNanos(millis);
        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private T pending;
            private boolean hasPending;
            private long previousTime;
            private T next;
            private byte state;

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // A reentrant read must not start a second scan while the current burst is incomplete.
                state = SELECTING;
                try {
                    int superseded = 0;
                    while (iter.hasNext()) {
                        final T value = iter.next();
                        final long now = System.nanoTime();
                        final boolean emit = hasPending && now - previousTime >= durationNanos;
                        final T previous = pending;
                        pending = value;
                        previousTime = now;

                        if (!hasPending) {
                            hasPending = true;
                        } else if (emit) {
                            next = previous;
                            state = BUFFERED;
                            return true;
                        } else if ((++superseded & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            // A continuous burst from an endless source might otherwise never return.
                            state = EXHAUSTED;
                            pending = null;
                            hasPending = false;
                            return false;
                        }
                    }

                    // The last burst may end in a null value. Flush it once without another source probe.
                    state = hasPending ? BUFFERED : EXHAUSTED;
                    next = pending;
                    pending = null;
                    hasPending = false;
                    return state == BUFFERED;
                } finally {
                    if (state == SELECTING) {
                        state = UNBUFFERED; // A failed probe or read leaves the previous burst available for retry.
                    }
                }
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = hasPending ? UNBUFFERED : EXHAUSTED;
                final T value = next;
                next = null;
                return value;
            }
        }, isSorted(), comparator());
    }

    @Override
    public Stream<T> skipNulls() throws IllegalStateException {
        assertNotClosed();

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return this; // Even an empty part is a non-null stream.
        }

        if (isParallel()) {
            //noinspection resource
            return sequential().filter(Fn.notNull()).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return filter(Fn.notNull());
        }
    }

    @Override
    public Stream<T> skipRange(final int startInclusive, final int endExclusive) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(startInclusive, cs.startInclusive);
        checkArgNotNegative(endExclusive, cs.endExclusive);
        checkArgument(startInclusive <= endExclusive, "'startInclusive' (%s) must be <= 'endExclusive' (%s)", startInclusive, endExclusive);

        if (startInclusive == endExclusive) {
            return skip(0);
        }

        final ObjIteratorEx<T> iter = iteratorEx();
        if (hasSplitParts(iter)) {
            if (startInclusive == 0) {
                return skip(endExclusive);
            }
            // Excluding the second part leaves its lazy (possibly infinite) tail unread.
            return startInclusive == 1 ? limit(1) : skip(0);
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int idx = 0; // position of the next source element; only counted until the range has been skipped
            private boolean skipped = false;
            // deep review 2026-12-04 G12: set (and skipped left false) once the element-by-element walk over the range
            // has run into the end of the source, or has seen this stream closed: the stream has ended, and the source is
            // not asked again - as skip(n) since 2026-11-30 rounds 16 and 21. Tested only off the per-element path.
            private boolean ended = false;

            @Override
            ObjIteratorEx<?> splitWalkSource(final boolean counting) {
                return ended ? null : iter;
            }

            @Override
            public boolean hasNext() {
                if (!skipped && idx >= startInclusive && !skipTheRange()) {
                    return false;
                }

                return iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = iter.next();

                if (!skipped) {
                    idx++;
                }

                return next;
            }

            // deep review 2026-11-30 G12: count() and advance(n) go through the source in bulk when it advances
            // failure-atomically (array-, collection- or range-backed: O(1), no element reads), instead of the inherited
            // next() loops. Any other source keeps those loops, which count each successful read (see skipTheRange()).
            @Override
            public long count() {
                if (!iter.supportsFailureAtomicAdvance()) {
                    return super.count();
                }

                if (!skipped && idx >= startInclusive && !skipTheRange()) {
                    return 0;
                }

                if (skipped) {
                    return iter.count();
                }

                // Still in front of the range: the first (startInclusive - idx) remaining elements are kept, the next
                // (endExclusive - startInclusive) are dropped, and whatever follows is kept.
                final long remaining = iter.count();
                final long head = (long) startInclusive - idx;
                final long rangeEnd = (long) endExclusive - idx;

                skipped = true; // the source is exhausted: nothing is left to skip

                return remaining <= head ? remaining : head + Math.max(0L, remaining - rangeEnd);
            }

            @Override
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            long remainingForCount() {
                if (ended) {
                    return 0;
                }
                // Before the drop a saturated size cannot safely be reduced by the range length.
                return skipped ? iter.remainingForCount() : -1;
            }

            @Override
            long skipBeforeLast(final long limit) {
                if (ended || skipped) {
                    return ended ? 0 : iter.skipBeforeLast(limit);
                }
                // A saturated input can be larger than Long.MAX_VALUE. Subtracting the
                // whole range gives a safe lower bound here, not an exact remaining size.
                final long available = iter.remainingForCount();
                final long removed = (long) endExclusive - Math.max(idx, startInclusive);
                if (available <= removed + 1 || !iter.supportsFailureAtomicAdvance()) {
                    return 0;
                }
                final long distance = Math.min(limit, available - removed - 1);
                advance(distance);
                return distance;
            }

            @Override
            ObjIteratorEx<?> seekSource(final boolean reserveLast) {
                return skipped && !ended ? iter : this;
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                if (ended) {
                    return length <= 0;
                }
                if (skipped || length <= startInclusive - idx) {
                    return iter.coversPrefixForCount(length);
                }

                final long rangeLeft = (long) endExclusive - Math.max(idx, startInclusive);
                return length <= Long.MAX_VALUE - rangeLeft && iter.coversPrefixForCount(length + rangeLeft);
            }

            @Override
            protected long countForTerminal(final long prefix, final long cap) {
                if (ended) {
                    // Honor an earlier mid-range close or exhaustion even if iter now reports a known size.
                    return 0;
                }
                if (skipped) {
                    return iter.countForTerminal(prefix, cap);
                }
                if (cap == 0 && iter.traversalForSplit(true) == ObjIteratorEx.SplitTraversal.CYCLE) {
                    // Discarding the entire result of a split needs no range arithmetic.
                    // Preserve mapLast callbacks even when the cycle has no cheap size probe.
                    final long total = iter.countForTerminal(0, 0);
                    ended = true;
                    return total;
                }
                if (!iter.coversPrefixForCount(endExclusive - idx)) {
                    // A pass-through last mapper hides its size to preserve its callback.
                    // The source can still prove that the entire skipped range exists.
                    final ObjIteratorEx<?> source = IteratorStream.beforeLastSource(iter);
                    if (source == iter || source.remainingForCount() < endExclusive - idx) {
                        final long total = count();
                        return total <= prefix ? 0 : Math.min(cap, total - prefix);
                    }
                }

                // A full range removes exactly its length, wherever it falls. Apply both deductions before
                // counting a cycle whose original size may exceed Long.MAX_VALUE even when the answer fits.
                final long rangeLeft = (long) endExclusive - Math.max(idx, startInclusive);
                if (prefix > Long.MAX_VALUE - rangeLeft) {
                    iter.advance(rangeLeft);
                    return iter.countForTerminal(prefix, cap);
                }

                return iter.countForTerminal(prefix + rangeLeft, cap);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || ended) {
                    return;
                }

                if (!iter.supportsFailureAtomicAdvance()) {
                    super.advance(n);
                    return;
                }

                if (skipped) {
                    iter.advance(n);
                    return;
                }

                final int head = Math.max(0, startInclusive - idx); // the kept elements in front of the range

                // At the boundary the next probe still owns the drop, just as after head calls to next().
                if (n <= head) {
                    iter.advance(n);
                    idx += (int) n;
                } else {
                    // One advance over the n kept elements and the dropped range between them, so that a failing
                    // (failure-atomic) advance consumes nothing here either.
                    final long rangeLeft = (long) endExclusive - Math.max(idx, startInclusive);

                    if (n > Long.MAX_VALUE - rangeLeft) {
                        // Keep the drop pending for the next access. Splitting this into two immediate advances
                        // would lose the first one's progress if the second failed and the caller retried.
                        iter.advance(n);
                        idx = Math.max(idx, startInclusive);
                    } else {
                        iter.advance(n + rangeLeft);
                        skipped = true;
                    }
                }
            }

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the source reported its end inside the
            // skip (see IteratorStream.mapFirst): this iterator's own walk over a source that is not failure-atomic (the
            // calls of super.advance(n), counted). A failure-atomic source (array-, collection- or range-backed) is skipped
            // by its bulk advance, as before, and asked again after it.
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n > 0 && !iter.supportsFailureAtomicAdvance()) {
                    return walkReportingEnd(n);
                }

                advance(n);
                return false;
            }

            // deep review 2026-11-30 (round 7, step): exactly advance(n), counted: over a failure-atomic source its bulk
            // advance (which consumes nothing if it throws); over any other this iterator read element by element, in this
            // class's own loop (hasNext()/next() are bound statically), as super.advance(n) reads it.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0) {
                    return;
                }

                long rest = n;

                try {
                    // A deferred source can fail while reporting its capabilities, before the first skipped element.
                    if (iter.supportsFailureAtomicAdvance()) {
                        advance(n);
                        return;
                    }

                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
                    }

                    if (rest > 0) {
                        left[0] = ObjIteratorEx.END_OF_SOURCE;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return iter.supportsFailureAtomicAdvance();
            }

            // Returns false if the stream has ended inside the range, now or before (see ended).
            private boolean skipTheRange() {
                if (ended) {
                    return false;
                }

                if (iter.supportsFailureAtomicAdvance()) {
                    // deep review 2026-11-27 G11: one bulk advance (O(1) and no element reads for an array-backed source)
                    // instead of reading the range element by element. A failure-atomic advance consumes nothing if it
                    // throws, so a retry still skips the whole range, as documented.
                    iter.advance(endExclusive - idx);
                } else {
                    // Count each successful read, so a retry after a source failure skips only the unfinished part.
                    while (idx < endExclusive && iter.hasNext()) {
                        iter.next();
                        idx++;

                        // deep review 2026-12-04 G12: as skip(n), stop once this stream is closed, checked once per
                        // SCAN_CLOSED_CHECK_INTERVAL skipped elements - a reader thread of a downstream buffered() or
                        // parallel stage runs this walk (of up to Integer.MAX_VALUE elements), where nothing else stops it.
                        if (((endExclusive - idx) & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && idx < endExclusive && AbstractStream.this.isClosed()) {
                            ended = true;
                            return false;
                        }
                    }

                    if (idx < endExclusive) {
                        ended = true; // the source has ended inside the range: it is not asked again
                        return false;
                    }
                }

                skipped = true;
                return true;
            }
        }, isSorted(), comparator());
    }

    @Override
    public Stream<T> skip(final long n, final Consumer<? super T> onSkip) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(onSkip, cs.onSkip);

        if (n == 0) {
            return this;
        }

        if (isParallel()) {
            // Like rateLimited/delay: the skip stage runs sequentially and the parallel settings are restored for the
            // downstream stages. A parallel dropWhile stage serialised every element under its lock anyway, and emitted
            // the retained elements in completion order.
            //noinspection resource
            return sequential().skip(n, onSkip).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        }

        return dropWhile(new Predicate<T>() {
            private long remaining = n;

            @Override
            public boolean test(final T value) {
                if (remaining == 0) {
                    return false;
                }

                remaining--; // The input has been consumed even if onSkip throws.
                onSkip.accept(value);
                return true;
            }
        });
    }

    // Parallel intersection and difference share the same occurrence accounting. A null result
    // lets each source choose its empty-input path while preserving upstream callbacks.
    final <U> Predicate<T> parallelOccurrenceFilter(final Function<? super T, ? extends U> mapper, final Collection<U> c, final boolean intersection) {
        final Multiset<?> counts;
        try {
            counts = N.isEmpty(c) ? null : Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
        if (counts == null || counts.isEmpty()) {
            return null;
        }

        final Holder<Multiset<?>> remaining = Holder.of(counts);
        return value -> {
            final Multiset<?> available = remaining.value();
            if (available == null) {
                return !intersection;
            }

            final Object key = mapper.apply(value);
            synchronized (available) {
                if (available.isEmpty()) {
                    return !intersection;
                }
                final boolean removed = available.remove(key);
                if (removed && available.isEmpty()) {
                    // Release even the backing table while the rest of the source is still draining.
                    remaining.setValue(null);
                }
                return removed == intersection;
            }
        };
    }

    @Override
    public Stream<T> intersection(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        final Multiset<?> multiset = createMultiset(c);

        //noinspection resource
        return newStream(sequential().filter(value -> !multiset.isEmpty() && multiset.remove(value)).iteratorEx(), isSorted(), comparator());
    }

    @Override
    public <U> Stream<T> intersection(final Function<? super T, ? extends U> mapper, final Collection<U> c)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final Multiset<?> multiset = createMultiset(c);

        //noinspection resource
        return newStream(sequential().filter(value -> !multiset.isEmpty() && multiset.remove(mapper.apply(value))).iteratorEx(), isSorted(), comparator());
    }

    @Override
    public Stream<T> difference(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        final Multiset<?> multiset = createMultiset(c);

        //noinspection resource
        return newStream(sequential().filter(value -> multiset.isEmpty() || !multiset.remove(value)).iteratorEx(), isSorted(), comparator());
    }

    @Override
    public <U> Stream<T> difference(final Function<? super T, ? extends U> mapper, final Collection<U> c)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final Multiset<?> multiset = createMultiset(c);

        //noinspection resource
        return newStream(sequential().filter(value -> multiset.isEmpty() || !multiset.remove(mapper.apply(value))).iteratorEx(), isSorted(), comparator());
    }

    final Stream<T> withEmptyAction(final ObjIteratorEx<T> input, final Runnable action) {
        final EmptyAction<ObjIteratorEx<T>> state = new EmptyAction<>(input, ObjIteratorEx.empty(), action);
        return newStream(new EmptyActionIterator<>(state), isSorted(), comparator(), mergeCloseHandlers(state, closeHandlers(), true));
    }

    private static final class EmptyActionIterator<T> extends ObjIteratorEx<T> implements EmptyActionCursor<ObjIteratorEx<T>> {
        private final EmptyAction<ObjIteratorEx<T>> state;

        EmptyActionIterator(final EmptyAction<ObjIteratorEx<T>> state) {
            this.state = state;
        }

        @Override
        public EmptyAction<ObjIteratorEx<T>> emptyAction() {
            return state;
        }

        @Override
        public boolean hasNext() {
            return state.hasNext();
        }

        @Override
        public T next() {
            return state.get().next();
        }

        @Override
        long remainingForCount() {
            return state.remainingForCount();
        }

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return state.get();
        }

        @Override
        protected boolean advanceReportingEnd(final long n) {
            if (n <= 0) {
                return false;
            }
            final ObjIteratorEx<T> source = state.get();
            return ObjIteratorEx.skipReportingEnd(source, n, state.skipKind(source));
        }

        @Override
        boolean advanceForSplit(final long n, final long[] left, final int kind) {
            if (n <= 0) {
                return false;
            }
            left[0] = n;
            final ObjIteratorEx<T> source = state.get();
            return source.advanceForSplit(n, left, state.skipKind(source));
        }

        @Override
        ObjIteratorEx<?> cycleCountInput() {
            return state.get();
        }

        @Override
        BigInteger wideRemainingForCount() {
            return IteratorStream.selectedCountInput(state.get()).wideRemainingForCount();
        }

        @Override
        protected long countForTerminal() {
            return countForTerminal(0);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            // A finite cycle may fit in a long only after deducting a downstream skip.
            return state.get().countForTerminal(skipped, cap);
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
        public Object[] toArray() {
            return state.get().toArray();
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);
            return state.get().toArray(a);
        }

        @Override
        public List<T> toList() {
            return state.get().toList();
        }

        @Override
        public void closeResource() {
            state.run();
        }
    }

    final Stream<T> withFallback(final ObjIteratorEx<T> input, final Supplier<? extends Stream<T>> supplier) {
        final boolean[] retained = new boolean[1];
        final Fallback<Stream<T>, ObjIteratorEx<T>> fallback = new Fallback<>(input, ObjIteratorEx.empty(), supplier, source -> {
            final ObjIteratorEx<T> supplied = IteratorStream.suppliedInput(source);
            if (retained[0]) {
                // Propagate cursor retention to lazily supplied streams so fresh cycle prefix counts preserve position.
                if (source instanceof IteratorStream<?> s) {
                    s.iteratorExposed = true;
                }
                IteratorStream.markCycleRetained(supplied);
            }
            return supplied;
        });
        return newStream(new FallbackIterator<>(fallback, retained), false, null, mergeCloseHandlers(fallback, closeHandlers(), true));
    }

    final Stream<T> withFallback(final Fallback<Stream<T>, ObjIteratorEx<T>> fallback) {
        return newStream(new FallbackIterator<>(fallback, null), false, null, mergeCloseHandlers(fallback, closeHandlers(), true));
    }

    static StreamBase<?, ?, ?, ?, ?, ?, ?, ?> fallbackOwner(final IteratorEx<?> input) {
        return input instanceof FallbackIterator<?> selected ? selected.fallback.suppliedOwner() : null;
    }

    // The concrete checks let the hot map loop recognize both lazy adapters
    // without an extra flag in every mapper or an interface lookup per value.
    static boolean isLazyInput(final ObjIteratorEx<?> input) {
        return input instanceof FallbackIterator<?> || input instanceof ObjIteratorEx.DeferredIterator<?>;
    }

    private static final class FallbackIterator<T> extends ObjIteratorEx<T> implements FallbackCursor<ObjIteratorEx<T>>, RetainedCycleCursor {
        private final Fallback<Stream<T>, ObjIteratorEx<T>> fallback;
        private final boolean[] retained;

        FallbackIterator(final Fallback<Stream<T>, ObjIteratorEx<T>> fallback, final boolean[] retained) {
            this.fallback = fallback;
            this.retained = retained;
        }

        @Override
        public void markRetained() {
            if (retained != null) {
                retained[0] = true;
            }
        }

        @Override
        public Fallback<?, ObjIteratorEx<T>> choice() {
            return fallback;
        }

        @Override
        ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return fallback.isStopped() ? null : fallback.get(this);
        }

        @Override
        public boolean hasNext() {
            return fallback.get(this).hasNext() && !fallback.isStopped();
        }

        @Override
        public T next() {
            return fallback.forNext(this).next();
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
        protected boolean advanceReportingEnd(final long n) {
            if (n <= 0 || fallback.isStopped()) {
                return false;
            }
            final ObjIteratorEx<T> input = fallback.get(this);
            return ObjIteratorEx.skipReportingEnd(input, n, fallback.skipKind(input));
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            fallback.advanceResumably(this, n, left);
        }

        @Override
        boolean canCountWideCycle() {
            return fallback.get(this).canCountWideCycle();
        }

        @Override
        ObjIteratorEx<?> cycleCountInput() {
            return fallback.get(this);
        }

        @Override
        long skipBeforeLast(final long limit) {
            return fallback.isStopped() ? 0 : fallback.get(this).skipBeforeLast(limit);
        }

        @Override
        protected boolean preservesCallbacksOnCount() {
            return canCountWideCycle();
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            // A cycle or boxed range may overflow before subtracting a prefix. Other fallbacks
            // retain the selected iterator's public count() behavior.
            final ObjIteratorEx<T> input = fallback.get(this);
            return IteratorStream.hasCycleForCount(input) ? input.countForTerminal(skipped, cap) : super.countForTerminal(skipped, cap);
        }

        @Override
        public long count() {
            return fallback.get(this).count();
        }

        @Override
        public Object[] toArray() {
            return fallback.get(this).toArray();
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);
            return fallback.get(this).toArray(a);
        }

        @Override
        public List<T> toList() {
            return fallback.get(this).toList();
        }

        @Override
        public void closeResource() {
            fallback.stop();
        }
    }

    @Override
    public Stream<T> symmetricDifference(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        final Multiset<T> multiset;

        try {
            if (N.isEmpty(c)) {
                multiset = null;
            } else {
                // new Multiset<>(c) counts a Multiset argument per distinct element and sizes its map by the distinct count, so
                // a large count costs no memory. The remaining elements are emitted from c itself below - c's own objects in c's
                // order (review 2026-11-26: a LinkedHashMap copy of c merged equal-but-distinct elements of an identity-based
                // Multiset into one object).
                multiset = new Multiset<>(c);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final ObjIteratorEx<T> sourceIter = iteratorEx();

        if (multiset == null || multiset.isEmpty()) {
            // deep review 2026-11-27 (coordinator, as G36-2): nothing to remove or append, so the result is this stream's
            // elements as they are and keeps its sorted state.
            return newStream(sourceIter, isSorted(), comparator());
        }

        final SymmetricDifferenceIterator<T> iter = new SymmetricDifferenceIterator<>(
                new InternalUtil.SymmetricDifferenceIterator<>(Throwables.Iterator.of(sourceIter), c, multiset, this::isClosed));
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    private static final class SymmetricDifferenceIterator<T> extends ObjIteratorEx<T> implements LocalRunnable {
        private final InternalUtil.SymmetricDifferenceIterator<T, RuntimeException> cursor;

        SymmetricDifferenceIterator(final InternalUtil.SymmetricDifferenceIterator<T, RuntimeException> cursor) {
            this.cursor = cursor;
        }

        @Override
        public boolean hasNext() {
            return cursor.hasNext();
        }

        @Override
        public T next() {
            return cursor.next();
        }

        @Override
        long skipBufferedResults(final long limit) {
            return cursor.skipBuffered(limit);
        }

        @Override
        public long count() {
            return cursor.count();
        }

        @Override
        public void closeResource() {
            cursor.closeResource();
        }

        @Override
        public void run() {
            closeResource();
        }
    }

    @Override
    public Stream<T> reversed() throws IllegalStateException {
        assertNotClosed();

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.bufferParts(2, () -> true);
        }
        final ObjIteratorEx<T> reordered = reorderSeries(true, 0, null);
        return newStream(reordered == null ? reversedIterator(this) : reordered, false, null);
    }

    private ObjIteratorEx<T> reorderSeries(final boolean reverse, final int distance, final Comparator<? super T> order) {
        if (!(this instanceof IteratorStream<T> input)) {
            return null;
        }

        final SeriesInput<? extends T> values;
        if (input.elements instanceof BoxedSeries<T> series && (order == null || isStandardOrder(order))) {
            values = series.source;
        } else if (input.elements instanceof RepeatIterator<T> repeat && (order == null || repeat.canSkipComparisons(order))) {
            values = repeat;
        } else if (input.elements instanceof SeriesOrder<T> previous && (order == null || previous.canSkipComparisons(order))) {
            values = previous.pendingValues();
            if (values == null) {
                return null;
            }
        } else {
            return null;
        }

        if (order == null) {
            return new SeriesOrder<>(this, values, reverse, distance);
        }

        final boolean descending = order == Comparator.reverseOrder() || order == REVERSED_COMPARATOR;
        return new SeriesOrder<T>(this, values, values.descending() != descending, 0).forSort();
    }

    // Review 2026-11-26 nit I4g: static, with the source set through bind(..) and cleared once loaded, and the loaded
    // array cleared on exhaustion, as in AbstractIntStream.reversedIterator. The anonymous iterator used to be created
    // in this instance method, so a held, exhausted iterator still reached AbstractStream.this (and the upstream) and
    // the materialized array.
    // deep review 2026-11-30 (round 10, P12): whether s is an iterator-backed stream directly over an array or a collection
    // (its iterator a BufferedIterator), whose count() is size arithmetic or a plain read of the data: it runs no callback
    // of an upstream stage. Another source's own count() may skip callbacks that a load runs (a JDK stream's count()
    // skips its peek()), so reversed()/rotated(d).count() load such a source as before.
    private static boolean isInMemory(final AbstractStream<?> s) {
        return s instanceof final IteratorStream<?> iteratorStream && iteratorStream.elements instanceof ObjIteratorEx.BufferedIterator;
    }

    private static <T> ObjIteratorEx<T> reversedIterator(final AbstractStream<T> source) {
        return new ObjIteratorEx<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private T[] elements;
            private int fromIndex = 0;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > fromIndex;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = elements[--cursor];

                if (cursor == fromIndex) {
                    elements = null;
                }

                return ret;
            }

            @Override
            public long count() {
                if (!initialized) {
                    if (isInMemory(src)) {
                        return countSource();
                    }

                    init();
                }

                final long ret = cursor - fromIndex;
                cursor = fromIndex;
                elements = null;
                return ret;
            }

            // deep review 2026-11-30 (round 10, P12): not loaded yet, so the reversed order does not matter: a source that
            // is an iterator-backed stream directly over an array or a collection (see isInMemory) is counted by its own
            // count() instead of being copied into an array only to be counted, as Seq.reversed().count() counts its
            // source. That terminal count() closes the source when it has read it or failed, exactly as the load
            // (arrayForIntermediateOp() -> toArray(true)) does, and fails on a closed source as the load does. Any other
            // source is loaded as before, so that every upstream callback runs; an array-backed stream's load is O(1).
            private long countSource() {
                checkSelection(loading);
                loading = true;
                try {
                    final long ret = src.count();
                    initialized = true;
                    src = null;
                    return ret;
                } finally {
                    loading = false;
                }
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

            /**
             * Copies the remaining reversed elements, including when the destination is the backing array.
             *
             * @param <A> the destination component type
             * @param a the destination array, reused when large enough
             * @return the array containing the remaining elements
             * @throws NullPointerException if {@code a} is null, before reading the source
             * @throws ArrayStoreException if an element cannot be stored in the destination array
             */
            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                if (!initialized) {
                    init();
                }

                final int len = cursor - fromIndex;

                a = arrayTarget(a, len);

                // Reordered writes can overwrite unread source slots when the caller supplies the backing array.
                final Object[] target = a == elements ? new Object[len] : a;

                for (int i = 0; i < len; i++) {
                    target[i] = elements[cursor - i - 1];
                }

                if (target != a) {
                    System.arraycopy(target, 0, a, 0, len);
                }

                cursor = fromIndex; // Move cursor to the end after copying.
                elements = null;

                return nullTerminate(a, len);
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<Object[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    cursor = tp._3;
                    elements = fromIndex < cursor ? (T[]) tp._1 : null;
                    initialized = true;
                    src = null;
                } finally {
                    loading = false;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26 nit I4g).
            ObjIteratorEx<T> bind(final AbstractStream<T> s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public Stream<T> rotated(final int distance) throws IllegalStateException {
        assertNotClosed();

        if (distance == 0) {
            return this;
        }

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.bufferParts(2, () -> (distance & 1) != 0);
        }
        final ObjIteratorEx<T> reordered = reorderSeries(false, distance, null);
        return newStream(reordered == null ? rotatedIterator(this, distance) : reordered, false, null);
    }

    // Review 2026-11-26 nit I4g: static with bind(..), as reversedIterator above and AbstractIntStream.rotatedIterator, so
    // a held, exhausted iterator no longer reaches AbstractStream.this (and the upstream) or the materialized array.
    private static <T> ObjIteratorEx<T> rotatedIterator(final AbstractStream<T> source, final int distance) {
        return new ObjIteratorEx<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private T[] elements;
            private int fromIndex = -1;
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
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = elements[fromIndex + rotatedIndex(cnt++)];

                if (cnt >= len) {
                    elements = null;
                }

                return ret;
            }

            private int rotatedIndex(final int index) {
                // The sum is below 2 * len, so at most one wrap is needed. Widen before adding.
                final long position = (long) start + index;
                return (int) (position < len ? position : position - len);
            }

            @Override
            public long count() {
                if (!initialized) {
                    if (isInMemory(src)) {
                        return countSource();
                    }

                    init();
                }

                final long ret = len - cnt;
                cnt = len;
                elements = null;
                return ret;
            }

            // deep review 2026-11-30 (round 10, P12): as reversedIterator: the rotation does not change the count, so a
            // source that is an iterator-backed stream directly over an array or a collection, not loaded yet, is counted
            // by its own count() (which closes it as the load does) instead of being copied into an array, as
            // Seq.rotated(d).count() counts its source. Any other source is loaded as before.
            private long countSource() {
                checkSelection(loading);
                loading = true;
                try {
                    final long ret = src.count();
                    initialized = true;
                    src = null;
                    return ret;
                } finally {
                    loading = false;
                }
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

            /**
             * Copies the remaining rotated elements, including when the destination is the backing array.
             *
             * @param <A> the destination component type
             * @param a the destination array, reused when large enough
             * @return the array containing the remaining elements
             * @throws NullPointerException if {@code a} is null, before reading the source
             * @throws ArrayStoreException if an element cannot be stored in the destination array
             */
            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                if (!initialized) {
                    init();
                }

                final int remaining = len - cnt;

                a = arrayTarget(a, remaining);

                // Snapshot only the remaining output when copying back into the source would corrupt a later run.
                final Object[] target = a == elements ? new Object[remaining] : a;

                if (remaining > 0 && target.getClass().getComponentType().isAssignableFrom(elements.getClass().getComponentType())) {
                    // No element can fail the array-store check here (the usual case: toArray() passes an Object[]) and
                    // the target is not the source array, so copy the at most two contiguous runs of the backing range,
                    // [head, len) then [0, ...), in bulk.
                    final int head = rotatedIndex(cnt);
                    final int headLength = Math.min(len - head, remaining);

                    System.arraycopy(elements, fromIndex + head, target, 0, headLength);
                    System.arraycopy(elements, fromIndex, target, headLength, remaining - headLength);
                } else {
                    // Element by element, so that a mistyped array fails with the usual ArrayStoreException.
                    for (int i = cnt; i < len; i++) {
                        target[i - cnt] = elements[fromIndex + rotatedIndex(i)];
                    }
                }

                if (target != a) {
                    System.arraycopy(target, 0, a, 0, remaining);
                }

                cnt = len; // Move cursor to the end after copying.
                elements = null;

                return nullTerminate(a, remaining);
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<Object[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    len = tp._3 - fromIndex;
                    elements = len > 0 ? (T[]) tp._1 : null;

                    if (len > 0) {
                        start = distance % len;

                        if (start < 0) {
                            start += len;
                        }

                        start = len - start;
                    }

                    initialized = true;
                    src = null;
                } finally {
                    loading = false;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26 nit I4g).
            ObjIteratorEx<T> bind(final AbstractStream<T> s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public Stream<T> shuffled(final Random random) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(random, cs.random);

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.bufferParts(2, () -> random.nextInt(2) == 0);
        }
        return lazyLoad(a -> {
            N.shuffle(a, random);
            return a;
        }, false, null);
    }

    @Override
    public Stream<T> sorted() throws IllegalStateException {
        assertNotClosed();

        return sorted(NATURAL_COMPARATOR);
    }

    @Override
    public Stream<T> sorted(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        final Comparator<? super T> cmpToUse = comparator;

        // isSameComparator, like every other sorted shortcut: a boxed primitive stream is flagged sorted with its
        // primitive comparator (e.g. IntStream.range(..).boxed()), which orders exactly like NATURAL_COMPARATOR.
        if (isSorted() && isSameComparator(cmpToUse, comparator())) {
            return this;
        }

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.bufferParts(2, null, cmpToUse, false);
        }

        final ObjIteratorEx<T> reordered = reorderSeries(false, 0, cmpToUse);
        if (reordered != null) {
            return newStream(reordered, true, cmpToUse);
        }

        return lazyLoad(a -> {
            if (isParallel()) {
                N.parallelSort((T[]) a, cmpToUse);
            } else {
                N.sort((T[]) a, cmpToUse);
            }

            return a;
        }, true, cmpToUse);
    }

    static boolean isStandardOrder(final Comparator<?> comparator) {
        return comparator == NATURAL_COMPARATOR || comparator == REVERSED_COMPARATOR || comparator == Comparators.nullsLast()
                || comparator == Comparator.naturalOrder() || comparator == Comparator.reverseOrder();
    }

    private IteratorStream.PartBuffer<T> keySortBuffer() {
        return this instanceof IteratorStream<T> input && hasSplitParts(input.elements) ? new IteratorStream.PartBuffer<>(input, 2, null, null, false) : null;
    }

    @SuppressWarnings("rawtypes")
    @Override
    public Stream<T> sortedBy(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.comparingBy(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order) : parts.sortBy(order, Comparators.comparingBy(value -> parts.expose(value) ? keyMapper.apply(value) : null));
    }

    @Override
    public Stream<T> sortedByInt(final ToIntFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.comparingInt(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order) : parts.sortBy(order, Comparators.comparingInt(value -> parts.expose(value) ? keyMapper.applyAsInt(value) : 0));
    }

    @Override
    public Stream<T> sortedByLong(final ToLongFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.comparingLong(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order) : parts.sortBy(order, Comparators.comparingLong(value -> parts.expose(value) ? keyMapper.applyAsLong(value) : 0));
    }

    @Override
    public Stream<T> sortedByDouble(final ToDoubleFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.comparingDouble(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order)
                : parts.sortBy(order, Comparators.comparingDouble(value -> parts.expose(value) ? keyMapper.applyAsDouble(value) : 0));
    }

    @Override
    public Stream<T> reverseSorted() throws IllegalStateException {
        assertNotClosed();

        return sorted(REVERSED_COMPARATOR);
    }

    @Override
    public Stream<T> reverseSorted(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        final Comparator<? super T> cmpToUse = Comparators.reverseOrder(comparator);

        return sorted(cmpToUse);
    }

    @Override
    public Stream<T> reverseSortedByInt(final ToIntFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.reversedComparingInt(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order)
                : parts.sortBy(order, Comparators.reversedComparingInt(value -> parts.expose(value) ? keyMapper.applyAsInt(value) : 0));
    }

    @Override
    public Stream<T> reverseSortedByLong(final ToLongFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.reversedComparingLong(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order)
                : parts.sortBy(order, Comparators.reversedComparingLong(value -> parts.expose(value) ? keyMapper.applyAsLong(value) : 0));
    }

    @Override
    public Stream<T> reverseSortedByDouble(final ToDoubleFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.reversedComparingDouble(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order)
                : parts.sortBy(order, Comparators.reversedComparingDouble(value -> parts.expose(value) ? keyMapper.applyAsDouble(value) : 0));
    }

    @Override
    public Stream<T> reverseSortedBy(@SuppressWarnings("rawtypes") final Function<? super T, ? extends Comparable> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> order = Comparators.reversedComparingBy(keyMapper);
        final IteratorStream.PartBuffer<T> parts = keySortBuffer();

        return parts == null ? sorted(order)
                : parts.sortBy(order, Comparators.reversedComparingBy(value -> parts.expose(value) ? keyMapper.apply(value) : null));
    }

    private Stream<T> lazyLoad(final UnaryOperator<Object[]> operator, final boolean sorted, final Comparator<? super T> comparator) {
        // Preserve sorted/comparator on the outer stream. Stream.defer(...) wraps the supplier as a
        // plain unsorted iterator stream, which drops isSorted() and breaks sorted-aware ops (min/max
        // short-circuit, top window, redundant sorted() elision, etc.).
        return newStream(ObjIteratorEx.defer(() -> { //NOSONAR
            @SuppressWarnings("unchecked")
            final T[] a = (T[]) operator.apply(toArrayForIntermediateOp());
            return a == null || a.length == 0 ? ObjIteratorEx.<T> empty() : ObjIteratorEx.of(a);
        }), sorted, comparator);
    }

    @Override
    public final Stream<T> distinctBy(final Function<? super T, ?> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(keyMapper, cs.keyMapper);

        // Match the single-worker fallback in parallel filter. An ordinary predicate would keep
        // the key set alive even in a closed or exhausted iterator.
        if (!isParallel()
                || (this instanceof ArrayStream<T> array ? canBeSequential(maxThreadNum(), array.fromIndex, array.toIndex) : canBeSequential(maxThreadNum()))) {
            return distinctInOrder(keyMapper);
        }

        final Set<Object> keys = ConcurrentHashMap.newKeySet();
        // ConcurrentHashMap rejects null. A key local to this operation cannot collide with a
        // marker observed elsewhere, including through a borrowed queue.
        final Object nullKey = new Object();
        return filter(value -> {
            final Object key = keyMapper.apply(value);
            return keys.add(key == null ? nullKey : key);
        });
    }

    // Plain distinct uses the candidate itself (a null mapper) and preserves encounter order
    // even when the subsequent stage is parallel. The public distinctBy always supplies a mapper.
    abstract Stream<T> distinctInOrder(Function<? super T, ?> keyMapper);

    @Override
    public Stream<T> top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return limit(0);
        }

        return top(n, NATURAL_COMPARATOR);
    }

    @Override
    public Optional<Map<Percentage, T>> percentiles() throws IllegalStateException, ClassCastException {
        return percentiles(NATURAL_COMPARATOR);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Optional<Map<Percentage, T>> percentiles(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
            if (this instanceof IteratorStream<T> input) {
                // Ranks on direct series need no array, even for more than Long.MAX_VALUE elements.
                final boolean reversed = comparator == Comparator.reverseOrder() || comparator == REVERSED_COMPARATOR;
                if (input.elements instanceof SeriesOrder<T> series && series.canSkipComparisons(comparator)) {
                    return series.hasNext() ? Optional.of(series.drainPercentiles(reversed)) : Optional.empty();
                }
                if (input.elements instanceof BoxedSeries<T> series && isStandardOrder(comparator)) {
                    if (!series.hasNext()) {
                        return Optional.empty();
                    }
                    return Optional.of((Map<Percentage, T>) series.source.drainPercentiles(reversed));
                }
                if (input.elements instanceof RepeatIterator<T> repeat && repeat.canSkipComparisons(comparator)) {
                    if (!repeat.hasNext()) {
                        return Optional.empty();
                    }
                    repeat.retainLast();
                    final T value = repeat.next();
                    return Optional.of(InternalUtil.percentilesAt(1L, ignored -> value));
                }
            }

            final Object[] a = toSortedArray(comparator);

            if (N.isEmpty(a)) {
                return Optional.empty();
            }

            return Optional.of((Map<Percentage, T>) N.percentilesOfSorted(a));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the remaining elements in a private array sorted by {@code cmp}, for the percentile terminals.
     * Uses the same sorted-stream shortcut and sequential/parallel sort as {@code sorted(cmp).toArray()}, while
     * materializing via {@link #toArrayForIntermediateOp()} (which snapshots and closes this stream before the
     * first comparison; the caller's {@code try}/{@code finally} also guarantees closure if materialization fails).
     * Sorting the snapshot in place avoids re-copying it element by element into a second array through the lazy
     * stream that {@code sorted(cmp)} returns.
     *
     * @param cmp the comparator to sort by
     * @return the sorted elements
     */
    @SuppressWarnings("unchecked")
    private Object[] toSortedArray(final Comparator<? super T> cmp) {
        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return sorted(cmp).toArray();
        }

        final boolean alreadySorted = isSorted() && isSameComparator(cmp, comparator());
        final Object[] a = toArrayForIntermediateOp();

        if (!alreadySorted) {
            if (isParallel()) {
                N.parallelSort((T[]) a, cmp);
            } else {
                N.sort((T[]) a, cmp);
            }
        }

        return a;
    }

    @Override
    public Stream<List<T>> combinations() throws IllegalStateException {
        assertNotClosed();

        if (this instanceof ArrayStream<T> s) {
            final int count = s.toIndex - s.fromIndex;

            //noinspection resource
            return newStream(IntStream.rangeClosed(0, count).flatMapToObj(len -> Stream.of(s.elements, s.fromIndex, s.toIndex).combinations(len)).iteratorEx(),
                    false, null);
        } else {
            //noinspection resource
            return newStream(toArrayWithoutClosing(), false, null).combinations(); //NOSONAR
        }
    }

    @Override
    public Stream<List<T>> combinations(final int length) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        assertNotClosed();
        checkArgNotNegative(length, cs.length);

        if (this instanceof ArrayStream<T> s) {
            final int count = s.toIndex - s.fromIndex;
            checkFromIndexSize(0, length, count);

            if (length == 0) {
                return newStream(N.asArray(new ArrayList<>(0)), false, null);
            } else if (length == 1) {
                // Map a sequential view of the elements, as the other lengths build theirs: map(N::toList) on this
                // stream would run in parallel on a parallel stream and emit the singleton lists in completion order.
                //noinspection resource
                return newStream(Stream.of(s.elements, s.fromIndex, s.toIndex).map(N::toList).iteratorEx(), false, null);
            } else if (length == count) {
                // Copy the elements directly: the terminal toList() would close this stream (running its close
                // handlers) during this intermediate call, before the returned stream is even traversed.
                return newStream(N.asArray(N.toList(s.elements, s.fromIndex, s.toIndex)), false, null);
            } else {
                final T[] a = s.elements;
                final int fromIndex = s.fromIndex;
                final int toIndex = s.toIndex;

                return newStream(new ObjIteratorEx<>() { //NOSONAR
                    private final int[] indices = Array.range(fromIndex, fromIndex + length);

                    @Override
                    public boolean hasNext() {
                        return indices[0] <= toIndex - length;
                    }

                    @Override
                    public List<T> next() throws NoSuchElementException {
                        if (!hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final List<T> result = new ArrayList<>(length);

                        for (final int idx : indices) {
                            result.add(a[idx]);
                        }

                        // Carry once to the rightmost index that can move, then rebuild the suffix once.
                        // Rewriting it at every carry made long combinations quadratic per result.
                        int pivot = length - 1;
                        while (pivot > 0 && indices[pivot] == toIndex - length + pivot) {
                            pivot--;
                        }

                        indices[pivot]++;
                        for (int i = pivot + 1; i < length; i++) {
                            indices[i] = indices[i - 1] + 1;
                        }

                        return result;
                    }

                }, false, null);
            }
        } else {
            //noinspection resource
            return newStream(toArrayWithoutClosing(), false, null).combinations(length); //NOSONAR
        }
    }

    /**
     * Materializes the remaining elements of this stream, in encounter order (also for a parallel stream), for the
     * intermediate operations that need all of them - {@code combinations()}, {@code combinations(int)},
     * {@code combinations(int, boolean)}, {@code permutations()} and {@code rollup()} - without running a terminal
     * operation on it.
     *
     * <p>A terminal {@code toArray()} would close this stream - running its close handlers - during the intermediate
     * call, before the returned stream was even traversed. The derived stream links {@code this::close} through
     * {@code closeHandlersForNewStream()}, so the handlers run when the RESULT is closed, as in the array-backed
     * branch. A failure while reading the source still closes this stream, and wins over a failing close handler
     * (LST/C-114).
     *
     * @return the remaining elements, in an array the caller may keep (a copy, never the backing array of an array-backed stream)
     */
    @SuppressWarnings("unchecked")
    private T[] toArrayWithoutClosing() {
        try {
            return (T[]) toArray(false);
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }
    }

    @Override
    public Stream<List<T>> combinations(final int length, final boolean repeat)
            throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        assertNotClosed();

        checkArgNotNegative(length, cs.length);

        if (!repeat) {
            return combinations(length);
        }

        final ProductIterator<T> iter = new ProductIterator<>(this, length);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    @Override
    public Stream<List<T>> permutations() throws IllegalStateException {
        assertNotClosed();

        // Materialize sequentially without running a closing terminal op so close handlers fire only when the returned stream closes.
        return newStream(PermutationIterator.of(Arrays.asList(toArrayWithoutClosing())), false, null);
    }

    @Override
    public Stream<List<T>> orderedPermutations() throws IllegalStateException {
        assertNotClosed();

        return orderedPermutations(NATURAL_COMPARATOR);
    }

    @SuppressWarnings("unchecked")
    @Override
    public Stream<List<T>> orderedPermutations(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        // Materialize sequentially without running a closing terminal op so close handlers fire only when the returned stream closes.
        final Iterator<List<T>> iter;

        try {
            iter = PermutationIterator.ordered(Arrays.asList((T[]) toArray(false)), comparator);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return newStream(iter, false, null);
    }

    @SuppressWarnings("unchecked")
    @Override
    public Stream<List<T>> cartesianProduct(final Collection<? extends Collection<? extends T>> collections)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collections, cs.cs);

        final List<Collection<? extends T>> cList;

        try {
            cList = new ArrayList<>(collections.size() + 1);
            cList.add(Arrays.asList((T[]) toArray(false)));
            cList.addAll(collections);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final ProductIterator<T> iter = new ProductIterator<>(cList);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    // These stages snapshot finite inputs lazily and produce one list per index. Keep cursor changes
    // after the successful read, so a callback failure leaves the same position available for a retry.
    private abstract static class SnapshotListIterator<T> extends ObjIteratorEx<List<T>> implements LocalRunnable {
        private int size;
        private int cursor;
        private boolean loading;
        volatile boolean closed;

        abstract int load();

        abstract List<T> read(int index);

        abstract void release();

        @Override
        public boolean hasNext() {
            if (!closed && size == 0) {
                checkSelection(loading);
                loading = true;
                try {
                    size = load();
                    if (size == 0) {
                        closed = true;
                    }
                } finally {
                    loading = false;
                    if (closed) {
                        // A callback can close the stage while the snapshot is being built.
                        release();
                    }
                }
            }

            return !closed;
        }

        @Override
        public List<T> next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final List<T> result = read(cursor);
            if (++cursor == size) {
                closeResource();
            }

            return result;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            // A failing snapshot has not consumed any output. Once loaded, we can seek by index.
            return true;
        }

        @Override
        long remainingForCount() {
            return closed ? 0 : size == 0 ? -1 : size - cursor;
        }

        @Override
        public void advance(final long n) {
            if (n > 0 && hasNext()) {
                if (n >= size - cursor) {
                    closeResource();
                } else {
                    cursor += (int) n;
                }
            }
        }

        @Override
        public long count() {
            if (!hasNext()) {
                return 0;
            }

            closeResource();
            return size - cursor;
        }

        @Override
        public void run() {
            closeResource();
        }

        @Override
        public void closeResource() {
            closed = true;
            release();
        }
    }

    // Both operations traverse a finite Cartesian product. A power has only one distinct axis,
    // so keep that snapshot once and decode a tuple index as a base-items.length number.
    private static final class ProductIterator<T> extends SnapshotListIterator<T> {
        private AbstractStream<T> source;
        private final int length;
        private T[] items;
        private int[] divisors;
        private List<Collection<? extends T>> axes;
        private List<List<T>> product;

        ProductIterator(final AbstractStream<T> source, final int length) {
            this.source = source;
            this.length = length;
        }

        ProductIterator(final List<Collection<? extends T>> axes) {
            this.axes = axes;
            length = 0;
        }

        @Override
        int load() {
            final List<Collection<? extends T>> pending = axes;
            if (pending != null) {
                final List<List<T>> built = Iterables.cartesianProduct(pending);
                axes = null;
                product = built;
                return built.size();
            }

            final AbstractStream<T> input = source;
            if (input != null) {
                // Preserve encounter order and defer source close handlers until the result closes.
                items = input.toArrayWithoutClosing();
                source = null;
            }

            // Retain the snapshot on overflow so a retry sees the same input.
            final T[] values = items;
            return values == null || closed ? 0 : powerSize(values.length);
        }

        private int powerSize(final int radix) {
            if (length == 0) {
                return 1;
            }
            if (radix <= 1) {
                return radix;
            }

            // Even a binary axis overflows at 31 places. Check before allocating by the requested length.
            final String tooLarge = "Cartesian product too large; must have size at most Integer.MAX_VALUE";
            N.checkArgument(length < Integer.SIZE - 1, tooLarge);
            final int[] strides = new int[length];
            long total = 1;

            for (int i = length - 1; i >= 0; i--) {
                strides[i] = (int) total;
                total *= radix;
                N.checkArgument(total <= Integer.MAX_VALUE, tooLarge);
            }

            divisors = strides;
            return (int) total;
        }

        @Override
        List<T> read(final int index) {
            final List<List<T>> tuples = product;
            final T[] values = items;
            final int[] strides = divisors;
            if (closed) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (tuples != null) {
                return tuples.get(index);
            } else if (length == 0) {
                return new ArrayList<>(0);
            } else if (values.length == 1) {
                return N.repeat(values[0], length);
            }

            final List<T> result = new ArrayList<>(length);
            int remainder = index;

            for (final int divisor : strides) {
                final int digit = remainder / divisor;
                result.add(values[digit]);
                remainder -= digit * divisor;
            }

            return result;
        }

        @Override
        void release() {
            source = null;
            axes = null;
            items = null;
            divisors = null;
            product = null;
        }
    }

    @Override
    public <A> A[] toArray(final IntFunction<A[]> generator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(generator, cs.generator);

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.materializeParts(parts -> copyToGeneratedArray(parts.toArray(), generator));
        }

        try {
            if (this instanceof IteratorStream<?> stream && stream.elements instanceof ExactArraySource exact) {
                return exact.fillArray(generator);
            }

            // toArray(false), not the closing terminal toArray(): the latter closed this stream
            // (running its close handlers) before the generator was called, so a failing close handler replaced a
            // generator/copy failure that had not even happened yet. The stream is now closed once, below, after
            // the generator step, through the ordinary closeAfterFailure/finally path (LST/C-114 precedence).
            return copyToGeneratedArray(toArray(false), generator);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    private static <A> A[] copyToGeneratedArray(final Object[] src, final IntFunction<A[]> generator) {
        final A[] dest = InternalUtil.generateArray(generator, src.length, null);
        //noinspection SuspiciousSystemArraycopy
        System.arraycopy(src, 0, dest, 0, src.length);
        return dest;
    }

    @Override
    public Dataset toDataset() throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.materializeParts(N::newDataset);
        }

        try {
            return N.newDataset(Arrays.asList(toArray(false)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Dataset toDataset(final List<String> columnNames) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotEmpty(columnNames, cs.columnNames);

        if (this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            return input.materializeParts(parts -> N.newDataset(columnNames, parts));
        }

        try {
            return N.newDataset(columnNames, Arrays.asList(toArray(false)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    private void appendValues(final Joiner joiner) {
        @SuppressWarnings("resource")
        final IteratorEx<T> iter = iteratorEx();
        if (hasSplitParts(iter)) {
            consumeParts(iter, part -> {
                joiner.append(part);
                return false;
            });
        } else {
            while (iter.hasNext()) {
                joiner.append(iter.next());
            }
        }
    }

    @Override
    public void println() throws IllegalStateException {
        if (this instanceof IteratorStream<T> stream && hasSplitParts(stream.elements)) {
            // A split has at most two values and cannot exceed the print limit.
            N.println(join(", ", "[", "]"));
        } else {
            super.println();
        }
    }

    @Override
    public String join(final CharSequence delimiter, final CharSequence prefix, final CharSequence suffix)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        try (final Joiner joiner = Joiner.with(delimiter, prefix, suffix).reuseBuffer()) {
            appendValues(joiner);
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
            appendValues(joiner);
            return joiner;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public boolean containsDuplicates() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Object> set = N.newHashSet();
            @SuppressWarnings("resource")
            final IteratorEx<T> iter = iteratorEx();
            if (hasSplitParts(iter)) {
                return consumeParts(iter, part -> !set.add(part));
            }

            while (iter.hasNext()) {
                if (!set.add(iter.next())) {
                    return true;
                }
            }

            return false;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final BiConsumer<? super R, ? super T> accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);

        @SuppressWarnings("UnnecessaryLocalVariable")
        final BiConsumer<R, R> combiner = collectingCombiner;

        return collect(supplier, accumulator, combiner);
    }

    @Override
    public <R, RR, E extends Exception> RR collectThenApply(final Collector<? super T, ?, R> collector,
            final Throwables.Function<? super R, ? extends RR, E> function) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(function, cs.function);

        return function.apply(collect(collector));
    }

    @Override
    public <R, E extends Exception> void collectThenAccept(final Collector<? super T, ?, R> collector, final Throwables.Consumer<? super R, E> consumer)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(consumer, cs.consumer);

        consumer.accept(collect(collector));
    }

    @Override
    public <R, E extends Exception> R toListThenApply(final Throwables.Function<? super List<T>, ? extends R, E> function)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(function, cs.function);

        return function.apply(toList());
    }

    @Override
    public <E extends Exception> void toListThenAccept(final Throwables.Consumer<? super List<T>, E> consumer)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(consumer, cs.consumer);

        consumer.accept(toList());
    }

    @Override
    public <R, E extends Exception> R toSetThenApply(final Throwables.Function<? super Set<T>, ? extends R, E> function)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(function, cs.function);

        return function.apply(toSet());
    }

    @Override
    public <E extends Exception> void toSetThenAccept(final Throwables.Consumer<? super Set<T>, E> consumer)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(consumer, cs.consumer);

        consumer.accept(toSet());
    }

    @Override
    public <R, C extends Collection<T>, E extends Exception> R toCollectionThenApply(final Supplier<? extends C> supplier,
            final Throwables.Function<? super C, ? extends R, E> function) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(function, cs.function);

        return function.apply(toCollection(supplier));
    }

    @Override
    public <C extends Collection<T>, E extends Exception> void toCollectionThenAccept(final Supplier<? extends C> supplier,
            final Throwables.Consumer<? super C, E> consumer) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(consumer, cs.consumer);

        consumer.accept(toCollection(supplier));
    }

    @Override
    public Stream<Indexed<T>> indexed() throws IllegalStateException {
        assertNotClosed();

        final ObjIteratorEx<T> sourceIter = iteratorForPipeline();

        return newStream(new ObjIteratorEx.IndexedIterator<ObjIteratorEx<T>, Indexed<T>>(sourceIter) {
            @Override
            Indexed<T> read() {
                return Indexed.of(input.next(), commitIndex());
            }

            @Override
            void discard() {
                input.next();
            }
        }, true, INDEXED_COMPARATOR);
    }

    // Both first-round traversal and fresh counts use iteratorForPipeline() so acquiring
    // an inner cycle does not by itself force that cycle to preserve a replay position.
    abstract static class CycleIterator<T> extends ObjIteratorEx<T> implements RetainedCycleCursor {
        boolean retained;

        @Override
        final ObjIteratorEx<?> splitWalkSource(final boolean counting) {
            return supportsFailureAtomicAdvance() || (counting && canCountWideCycle()) ? null : this;
        }

        @Override
        public void markRetained() {
            retained = true;
        }

        // Array-backed cycles are already cached. Iterator-backed cycles can fail only while
        // reading their first round. Track its cursor, which can lag behind a prefetched value.
        int firstRoundPosition() {
            return 0;
        }

        final void advanceWithProgress(final long n, final long[] left) {
            final int before = firstRoundPosition();
            try {
                advance(n);
            } catch (final Throwable failure) {
                left[0] = n - (firstRoundPosition() - before);
                throw failure;
            }
        }
    }

    @Override
    public Stream<T> cycled() throws IllegalStateException {
        assertNotClosed();

        return newStream(cycledIterator(this), false, null);
    }

    // Review 2026-11-26 nit I4g: static with bind(..), as AbstractIntStream.cycledIterator: the source is cleared once
    // its iterator is obtained and that iterator once the first round is cached, so a held iterator no longer reaches
    // AbstractStream.this (and the upstream). The cached cycle itself stays, as it must.
    private static <T> ObjIteratorEx<T> cycledIterator(final AbstractStream<T> source) {
        final class InfiniteCycle extends CycleIterator<T> implements UnboundedCycle {
            private AbstractStream<T> src;
            private ObjIteratorEx<T> iter = null;
            private List<T> list = null;
            private Object[] a = null;
            private int len = 0;
            private int cursor = -1;

            private byte state = CYCLE_NEW;
            private CycleReplay replay;

            @Override
            public boolean hasNext() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return replay.hasNext();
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
            public T next() throws NoSuchElementException {
                return len == 0 ? readFirstRound() : readCached();
            }

            private T readCached() {
                if (cursor >= len) {
                    cursor = 0;
                }

                return (T) a[cursor++];
            }

            private T readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (T) replay.next();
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
                        final T value = iter.next();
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
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                if (replay != null || (state == CYCLE_READY && a == null && skipped > SCAN_CLOSED_CHECK_INTERVAL - limit && startReplay())) {
                    return replay.count(BigInteger.valueOf(skipped), limit, true);
                }
                if (state != CYCLE_NEW) {
                    return -1;
                }
                if (limit == 0) {
                    return 0;
                }
                if (retained) {
                    // A retained/shared cursor must stay positioned after the counted prefix rather
                    // than being retired into an empty state; use compact replay for large direct
                    // periods and decline otherwise so the caller walks/caches normally.
                    if (skipped <= SCAN_CLOSED_CHECK_INTERVAL - limit) {
                        return -1;
                    }
                    final AbstractStream<T> owner = src;
                    init();
                    final ObjIteratorEx<T> input = iter;
                    if (!startReplay()) {
                        return -1;
                    }
                    if (replay.hasPrefix() && owner.isClosed()) {
                        // A first-element hook closed the upstream owner while probing the compact period.
                        // Restore first-round traversal with the committed first element re-prepended instead of
                        // retiring this retained cursor, so the caller's normal walk keeps it positioned and replayable.
                        final T first = (T) replay.next();
                        replay = null;
                        state = CYCLE_READY;
                        iter = ObjIteratorEx.of(Iterators.concat(ObjIterator.of(first), input));
                        list = new ArrayList<>();
                        return -1;
                    }
                    return replay.count(BigInteger.valueOf(skipped), limit, true);
                }

                final AbstractStream<T> owner = src;
                final ObjIteratorEx<T> input = owner.iteratorForPipeline();
                src = null;
                state = CYCLE_READY;
                a = N.EMPTY_OBJECT_ARRAY; // Retire the cursor unless this prefix leaves a compact replay.
                if (skipped > Integer.MAX_VALUE - 8L - limit) {
                    replay = CycleReplay.unbounded(input, null, 0);
                    if (replay != null) {
                        if (replay.hasPrefix() && owner.isClosed()) {
                            // A first hook closed its owner. The normal count path
                            // retains the committed row and its cancellation boundary.
                            final T first = (T) replay.next();
                            replay = null;
                            return countFromFirst(owner, input, first, -1, skipped, limit, true);
                        }
                        state = CYCLE_REPLAY;
                        return replay.count(BigInteger.valueOf(skipped), limit, true);
                    }
                }
                return owner.countFreshCycle(-1, skipped, limit, true, input, input.remainingForCount(), ObjIteratorEx::next);
            }

            @Override
            long remainingForCount() {
                if (replay != null) {
                    return replay.hasNext() ? UNBOUNDED_SIZE : 0;
                }
                if (a == null) {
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
                if (count.bitLength() < Long.SIZE) {
                    advance(count.longValue());
                    return;
                }

                BigInteger distance = count;
                if (replay == null && a == null) {
                    // A wide advance can be the first request to a directly seekable source.
                    advance(Long.MAX_VALUE);
                    distance = count.subtract(BigInteger.valueOf(Long.MAX_VALUE));
                }
                if (replay != null) {
                    replay.count(distance, 0, true);
                } else if (len > 0) {
                    advance(distance.mod(BigInteger.valueOf(len)).longValue());
                }
            }

            @Override
            public void advance(long n) {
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
                            list.add(iter.next());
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
                a = list.toArray();
                list = null; // The immutable cycle snapshot now owns the cached values.
                iter = null; // Never read again once a is set (review 2026-11-26 nit I4g).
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
                list = new ArrayList<>();
                state = CYCLE_READY;
                src = null;
            }

            InfiniteCycle(final AbstractStream<T> owner) {
                src = owner;
            }
        }

        return new InfiniteCycle(source);
    }

    @Override
    public Stream<T> cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        // rounds >= 2 here: repeating the elements is never sorted (as in ArrayStream and AbstractIntStream).
        return newStream(cycledIterator(this, rounds), false, null);
    }

    // A step can span more than Long.MAX_VALUE underlying elements. A non-null size
    // permits an exact advance up to that size without omitting observable callbacks.
    interface WidePosition {
        BigInteger wideSize();

        void advanceWide(BigInteger count);
    }

    // A nested prefix can seek through an onLast or mapLast only while leaving at least
    // one result for ordinary iteration. With reserveLast, the available size may cover
    // just the current run of a concatenation. It is never a substitute for the total count.
    interface PrefixPosition extends WidePosition {
        // Return a selected input only if its unlimited replay permits arbitrary finite
        // jumps here. Never unwrap a limit, a pending callback or an unresolved source.
        default ObjIteratorEx<?> unboundedInput() {
            return null;
        }

        BigInteger wideSize(boolean reserveLast);

        void advanceKnown(BigInteger count, boolean reserveLast);

        @Override
        default BigInteger wideSize() {
            return wideSize(false);
        }

        @Override
        default void advanceWide(final BigInteger count) {
            if (count.signum() > 0) {
                advanceKnown(count, false);
            }
        }
    }

    abstract static class FiniteCycleIterator<E> extends CycleIterator<E> implements ExactArraySource, WidePosition {
        @Override
        public final BigInteger wideSize() {
            return supportsFailureAtomicAdvance() ? wideRemainingForCount() : null;
        }

        @Override
        boolean canCountWideCycle() {
            return remainingForCount() >= 0;
        }

        @Override
        long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final CycleWindow window) {
            return window != null ? countCycleWindow(this, wideSkip, cap) : -1;
        }
    }

    private static <T> long countFromFirst(final AbstractStream<T> owner, final ObjIteratorEx<T> input, final T first, final long rounds, final long skipped,
            final long cap, final boolean prefix) {
        final ObjIteratorEx<T> rest = ObjIteratorEx.of(Iterators.concat(ObjIterator.of(first), input));
        return owner.countFreshCycle(rounds, skipped, cap, prefix, rest, -1, ObjIteratorEx::next);
    }

    // Binding after construction keeps the compiler from capturing the source in a second, final field.
    private static <T> ObjIteratorEx<T> cycledIterator(final AbstractStream<T> source, final long rounds) {
        return new FiniteCycleIterator<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private ObjIteratorEx<T> iter = null;
            private List<T> list = null;
            private Object[] a = null;
            private int len = 0;
            // During the first round this counts emitted or skipped elements. A failed bulk read
            // leaves the unconsumed suffix in list[cursor..size), ready for the next attempt.
            // Re-wrapping the source on each failure kept old buffers and grew the call stack.
            private int cursor;
            private long m = 0;

            private byte state = CYCLE_NEW;
            private CycleReplay replay;

            @Override
            public boolean hasNext() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return replay.hasNext();
                    }
                    init();
                }

                if (m >= rounds) {
                    return false;
                }

                if (a != null) {
                    // len == 0 means the source produced zero elements; cycling an empty
                    // stream any number of times yields nothing — must short-circuit here,
                    // otherwise rounds >= 3 would have hasNext() return true while next()
                    // throws NoSuchElementException on the exhausted iter.
                    if (len > 0 && (cursor < len || rounds - m > 1)) {
                        return true;
                    }

                    // Exhausted: release the cached round; m == rounds keeps answering false.
                    a = null;
                    len = 0;
                    m = rounds;
                    return false;
                } else if (cursor < list.size() || sourceHasNext()) {
                    return true;
                } else {
                    return finishFirstRound();
                }
            }

            @Override
            public T next() throws NoSuchElementException {
                return len == 0 ? readFirstRound() : readCached();
            }

            private T readCached() {
                if (cursor >= len) {
                    cursor = 0;
                    m++;
                }

                final T ret = (T) a[cursor++];

                // Release the cached round on the final element of the last round (hasNext() would answer false
                // from here on).
                if (cursor >= len && rounds - m <= 1) {
                    a = null;
                    len = 0;
                    m = rounds;
                }

                return ret;
            }

            private T readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (T) replay.next();
                    }
                    init();
                }

                if (m >= rounds) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                if (cursor < list.size()) {
                    return list.get(cursor++);
                }

                // Keep one guard around both calls while the next position is undecided.
                state = CYCLE_READING;
                try {
                    if (iter.hasNext()) {
                        final T value = iter.next();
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
                final Object[] snapshot = list.toArray();
                list = null;
                iter = null;

                if (snapshot.length == 0) {
                    m = rounds;
                    return false;
                }

                a = snapshot;
                len = snapshot.length;

                if (cursor == len) {
                    m++;
                    cursor = 0;
                }

                return true;
            }

            private boolean ensureFirstRoundCached() {
                if (state != CYCLE_READY) {
                    init();
                }

                if (m >= rounds) {
                    return false;
                }

                if (a == null) {
                    state = CYCLE_READING;
                    try {
                        while (iter.hasNext()) {
                            list.add(iter.next());
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    return finishFirstRound();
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
            long remainingForCount() {
                if (replay != null) {
                    return replay.remainingForCount();
                }
                if (a == null) {
                    if (m >= rounds) {
                        return 0;
                    }
                    if (state == CYCLE_READING) {
                        return -1;
                    }
                    final ObjIteratorEx<?> input = src instanceof IteratorStream<?> source ? source.elements : iter;
                    final int cached = list == null ? 0 : list.size();
                    return knownCycleSize(cached == 0 ? input : IteratorStream.directPeriod(input, false), rounds, cached, cursor);
                }

                return boundedCycleSize(rounds - m, len, len - cursor);
            }

            @Override
            BigInteger wideRemainingForCount() {
                final long known = remainingForCount();
                if (known >= 0 && known < Long.MAX_VALUE) {
                    return null;
                }
                if (replay != null) {
                    return replay.remaining();
                }

                if (a == null) {
                    if (state != CYCLE_READY) {
                        init();
                    }
                    // A direct range can itself exceed Long.MAX_VALUE. Include any cached prefix
                    // in every round and subtract only the values actually delivered from it.
                    final ObjIteratorEx<?> input = iter instanceof DirectSelection ? iter : compactPeriod();
                    if (hasDirectPositions(input)) {
                        return directSize(input).add(BigInteger.valueOf(list.size())).multiply(BigInteger.valueOf(rounds)).subtract(BigInteger.valueOf(cursor));
                    }
                    state = CYCLE_READING;
                    try {
                        if (input.supportsFailureAtomicAdvance()) {
                            final long size = input.remainingForCount();
                            if (size >= 0) {
                                // A known, seekable period does not need a replay buffer just to count.
                                final BigInteger wide = size == Long.MAX_VALUE ? input.wideRemainingForCount() : null;
                                final BigInteger length = (wide == null ? BigInteger.valueOf(size) : wide).add(BigInteger.valueOf(list.size()));
                                return length.multiply(BigInteger.valueOf(rounds)).subtract(BigInteger.valueOf(cursor));
                            }
                        }
                    } finally {
                        state = CYCLE_READY;
                    }
                    if (!ensureFirstRoundCached() || remainingForCount() < Long.MAX_VALUE) {
                        return null;
                    }
                }

                return BigInteger.valueOf(rounds - m).multiply(BigInteger.valueOf(len)).subtract(BigInteger.valueOf(cursor));
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return m >= rounds || a != null || replay != null
                        || (state != CYCLE_READING && CycleReplay.canSeek(src, iter, list != null && !list.isEmpty()));
            }

            @Override
            int firstRoundPosition() {
                return cursor;
            }

            @Override
            public void advanceWide(BigInteger count) {
                if (count.bitLength() < Long.SIZE) {
                    advance(count.longValue());
                    return;
                }
                if (replay == null && a == null) {
                    // Complete the first period or switch a large range to compact replay.
                    advance(Long.MAX_VALUE);
                    count = count.subtract(BigInteger.valueOf(Long.MAX_VALUE));
                }
                if (replay != null) {
                    replay.count(count, 0, true);
                } else {
                    final BigInteger[] position = count.add(BigInteger.valueOf(cursor)).divideAndRemainder(BigInteger.valueOf(len));
                    m += position[0].longValueExact();
                    cursor = position[1].intValue();
                    if (m == rounds) {
                        a = null;
                        len = 0;
                    }
                }
            }

            @Override
            public void advance(long n) {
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

                if (m >= rounds) {
                    return;
                }

                if (a == null && n > SCAN_CLOSED_CHECK_INTERVAL) {
                    final ObjIteratorEx<?> input = iter instanceof DirectSelection ? iter : compactPeriod();
                    if (CycleReplay.large(input)) {
                        replay = new CycleReplay(input, rounds, list.isEmpty() ? null : list::get, list.size(), cursor).through(iter);
                        iter = null;
                        list = null;
                        state = CYCLE_REPLAY;
                        replay.advance(n);
                        return;
                    }
                }

                if (a == null && cursor < list.size()) {
                    final int buffered = (int) Math.min(n, list.size() - cursor);
                    cursor += buffered;
                    n -= buffered;
                }

                if (a == null && n > 0) {
                    state = CYCLE_READING;
                    try {
                        while (n > 0 && iter.hasNext()) {
                            list.add(iter.next());
                            cursor++;
                            n--;
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    if (n > 0) {
                        finishFirstRound();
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
            protected long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            protected long tryCountCyclePrefix(final long skipped, final long limit) {
                if (replay != null) {
                    return replay.count(BigInteger.valueOf(skipped), limit, true);
                }
                if (state == CYCLE_NEW && !retained) {
                    return countFresh(skipped, limit, true);
                }
                // Decline destructive fresh counting on retained/shared cursors so LimitIterator
                // uses the replay-preserving count or CycleWindow path instead of setting m = rounds.
                return super.tryCountCyclePrefix(skipped, limit);
            }

            @Override
            long tryCountWithoutCaching(final long skipped, final long cap, final BigInteger wideSkip) {
                // A retained cursor may be traversed by a different stream, whose close the
                // original owner cannot observe. Let that caller walk any unknown first period.
                if (state == CYCLE_NEW && retained && !knownRetainedPeriod(src)) {
                    return -1;
                }

                return state == CYCLE_NEW && wideSkip == null ? countFresh(skipped, cap, false) : tryCountCycleRemainder(skipped, cap, wideSkip);
            }

            private long countFresh(final long skipped, final long cap, final boolean prefix) {
                // A terminal count closes the stream on failure, so there is no replay
                // to preserve. Iterator.count() below remains resumable even if a source read fails.
                final AbstractStream<T> owner = src;
                final ObjIteratorEx<T> input = owner.iteratorForPipeline();
                src = null;
                state = CYCLE_READY;
                m = rounds;
                final long known = input.remainingForCount();
                final boolean large = prefix && skipped > Integer.MAX_VALUE - 8L - cap;
                if (large) {
                    replay = CycleReplay.forPrefix(input, rounds);
                    if (replay != null) {
                        state = CYCLE_REPLAY;
                        return replay.count(BigInteger.valueOf(skipped), cap, true);
                    }
                }
                if (known < 0 && IteratorStream.directPeriod(input, true) != null) {
                    ObjIteratorEx<?> series = IteratorStream.directPeriod(input, false);
                    int cached = 0;
                    if (series == null) {
                        if (!input.hasNext()) {
                            return 0;
                        }
                        final T first = input.next();
                        cached = 1;
                        series = IteratorStream.directPeriod(input, false);
                        if (series == null || owner.isClosed()) {
                            // A close may stop the wrapped source or leave it readable. Resume the
                            // original count including this row and its normal cancellation boundary.
                            return countFromFirst(owner, input, first, rounds, skipped, cap, prefix);
                        }
                        if (large && CycleReplay.supported(series)) {
                            replay = new CycleReplay(series, rounds, i -> first, 1, 0).through(input);
                            state = CYCLE_REPLAY;
                            return replay.count(BigInteger.valueOf(skipped), cap, true);
                        }
                    }
                    return countAfterLargeSkip(series, rounds, cached, 0, BigInteger.valueOf(skipped), cap, prefix);
                }
                return owner.countFreshCycle(rounds, skipped, cap, prefix, input, known, ObjIteratorEx::next);
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                final long result = state == CYCLE_NEW ? countFresh(skipped, cap, false) : tryCountCycleRemainder(skipped, cap, null);
                if (result >= 0) {
                    return result;
                }

                if (!ensureFirstRoundCached()) {
                    return 0;
                }
                advance(skipped);
                if (cap == Long.MAX_VALUE) {
                    return countCached();
                }
                final long total = Math.min(cap, remainingForCount());
                a = null;
                len = 0;
                m = rounds;
                return total;
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                if (replay != null) {
                    return replay.remainingForCount() >= length;
                }
                if (a == null) {
                    final long known = remainingForCount();
                    if (known >= 0) {
                        // Answer in O(1) for any known DirectSelection cycle size (including length == 0
                        // from preservesCallbacksOnCount()) without materializing the first round.
                        return known >= length;
                    }
                }
                // Snapshotting the first round also enables bulk counting when the range exceeds the source.
                return ensureFirstRoundCached() && remainingForCount() >= length;
            }

            @Override
            protected boolean preservesCallbacksOnCount() {
                // Asking about callbacks must not force the replay cache before a skipLast count.
                return true;
            }

            @Override
            boolean canCountWideCycle() {
                if (super.canCountWideCycle()) {
                    return true;
                }
                if (state == CYCLE_READING) {
                    return false;
                }
                final byte before = state;
                state = CYCLE_READING;
                try {
                    final ObjIteratorEx<?> input = src instanceof IteratorStream<?> source ? source.elements : iter;
                    return IteratorStream.directPeriod(input, true) != null;
                } finally {
                    state = before;
                }
            }

            // Preserve the transformed value for a retry if the size check overflows.
            private ObjIteratorEx<?> compactPeriod() {
                state = CYCLE_READING;
                try {
                    ObjIteratorEx<?> series = IteratorStream.directPeriod(iter, false);
                    if (series == null && IteratorStream.directPeriod(iter, true) != null && iter.hasNext()) {
                        list.add(iter.next());
                        series = IteratorStream.directPeriod(iter, false);
                    }
                    return series == null ? iter : series;
                } finally {
                    state = CYCLE_READY;
                }
            }

            @Override
            long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final CycleWindow window) {
                if (replay != null) {
                    return replay.count(wideSkip == null ? BigInteger.valueOf(skipped) : wideSkip, cap, window != null);
                }
                if (state != CYCLE_READY) {
                    init();
                }
                final int cached = list == null ? 0 : list.size();
                final ObjIteratorEx<?> input = iter == null || iter instanceof DirectSelection ? iter : compactPeriod();
                if (window != null) {
                    if (m >= rounds) {
                        return 0;
                    }
                    if (list != null && list.size() != cached && window.owner() != null && window.owner().isClosed()) {
                        // A close from the first mapper retires its in-flight row.
                        cursor++;
                        return 0;
                    }
                    if (a == null && !(input instanceof DirectSelection) && !sourceHasNext() && !finishFirstRound()) {
                        return 0;
                    }
                    if (a != null || (retained ? new CycleWindow(null) : window).needsReplay(input, rounds, list.size(), cursor, wideSkip, cap)) {
                        return countCycleWindow(this, wideSkip, cap);
                    }
                }
                if (a != null || m >= rounds) {
                    return -1;
                }

                // A size or capability check can itself initialize a lazy source.
                state = CYCLE_READING;
                try {
                    final long total = tryCountFirstRound(input, rounds, list.size(), cursor, skipped, cap, wideSkip, window);
                    if (total >= 0) {
                        list = null;
                        iter = null;
                        m = rounds;
                    }
                    return total;
                } finally {
                    state = CYCLE_READY;
                }
            }

            @Override
            public long count() {
                final long result = tryCountCycleRemainder(0, Long.MAX_VALUE, null);
                return result >= 0 ? result : countCached();
            }

            private long countCached() {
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

            private boolean prepareForArray() {
                if (state != CYCLE_READY) {
                    init();
                }

                // Reject an impossible result before trying to cache billions of source elements.
                // A failed size check leaves this iterator available for normal traversal.
                if (a == null && m < rounds) {
                    state = CYCLE_READING;
                    try {
                        checkFirstRoundSize(rounds, list.size(), cursor, iter.remainingForCount());
                    } finally {
                        state = CYCLE_READY;
                    }
                }

                return ensureFirstRoundCached();
            }

            private int remainingSize() {
                return checkedCycleArraySize(len - cursor, rounds - m - 1, len);
            }

            private void releaseCycle() {
                a = null;
                len = 0;
                m = rounds;
            }

            @Override
            public Object[] toArray() {
                return toArray(N.EMPTY_OBJECT_ARRAY);
            }

            @Override
            public <A> A[] fillArray(final IntFunction<A[]> generator) {
                if (replay != null) {
                    final Object[] values = toArray();
                    final A[] result = InternalUtil.generateArray(generator, values.length, null);
                    System.arraycopy(values, 0, result, 0, values.length);
                    return result;
                }
                if (!prepareForArray()) {
                    return InternalUtil.generateArray(generator, 0, null);
                }

                final Object[] round = a;
                final int start = cursor;
                final int total = remainingSize();
                // Preserve the terminal operation's order. The generator runs after the input is exhausted.
                releaseCycle();

                final A[] result = InternalUtil.generateArray(generator, total, null);
                copyCycle(round, 0, start, round.length, result, total);
                return result;
            }

            @Override
            public <A> A[] toArray(final A[] target) {
                N.requireNonNull(target, cs.a);
                if (replay != null) {
                    final int size = replay.arraySize();
                    final A[] result = arrayTarget(target, size);
                    replay.copyTo(result, size);
                    return nullTerminate(result, size);
                }

                if (!prepareForArray()) {
                    return nullTerminate(target, 0);
                }

                final int total = remainingSize();
                final A[] out = arrayTarget(target, total);

                copyCycle(a, 0, cursor, len, out, total);

                releaseCycle();
                return nullTerminate(out, total);
            }

            // deep review 2026-11-30 G13 (as ArrayStream.cycled(rounds), G14): fills a presized list block by block instead
            // of building the whole result as an Object[] first and copying it into the list (two arrays of the full
            // size). ArrayList.addAll reads a ReadOnlyArraySource's array in place, so a whole round (or, for a short
            // round, a block of about 1024 elements holding whole rounds) is appended with one arraycopy and no
            // temporary; an element-wise add loop was measured several times slower.
            @Override
            public List<T> toList() {
                if (replay != null) {
                    final ArrayList<T> result = new ArrayList<>(replay.arraySize());
                    while (replay.hasNext()) {
                        result.add((T) replay.next());
                    }
                    return result;
                }
                if (!prepareForArray()) {
                    return new ArrayList<>(0);
                }

                final ArrayList<T> result = new ArrayList<>(remainingSize());
                long fullRounds = rounds - m - 1;

                if (cursor == 0) {
                    fullRounds++;
                } else {
                    result.addAll(new ReadOnlyArraySource<>(Arrays.copyOfRange(a, cursor, len)));
                }

                if (fullRounds > 0) {
                    final int roundsPerBlock = (int) Math.min(fullRounds, Math.max(1, 1024 / len));
                    final Object[] block;

                    if (roundsPerBlock == 1) {
                        // The cached round itself: it is private to this iterator and only read here.
                        block = a;
                    } else {
                        block = new Object[roundsPerBlock * len];
                        System.arraycopy(a, 0, block, 0, len);

                        for (int copied = len; copied < block.length;) {
                            final int chunk = Math.min(copied, block.length - copied);
                            System.arraycopy(block, 0, block, copied, chunk);
                            copied += chunk;
                        }
                    }

                    final ReadOnlyArraySource<T> blockSource = new ReadOnlyArraySource<>(block);

                    for (long i = fullRounds / roundsPerBlock; i > 0; i--) {
                        result.addAll(blockSource);
                    }

                    final int restRounds = (int) (fullRounds % roundsPerBlock);

                    if (restRounds > 0) {
                        result.addAll(new ReadOnlyArraySource<>(Arrays.copyOf(block, restRounds * len)));
                    }
                }

                releaseCycle();
                return result;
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
                list = new ArrayList<>();
                state = CYCLE_READY;
                src = null;
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26 nit I4g).
            ObjIteratorEx<T> bind(final AbstractStream<T> s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * A read-only {@code Collection} view of a whole array whose {@link #toArray()} returns that array itself, not a
     * copy. It exists only as the argument of {@code ArrayList.addAll}, which takes the elements of its argument from
     * {@code toArray()} and only reads that array: the elements then go into the list with one {@code arraycopy} and
     * without the intermediate copy that {@code Arrays.asList(a)} would make. Never hand an instance to code that may
     * keep or modify the array returned by {@code toArray()}.
     *
     * @param <E> the element type
     */
    private static final class ReadOnlyArraySource<E> extends java.util.AbstractCollection<E> {
        private final Object[] array;

        ReadOnlyArraySource(final Object[] array) {
            this.array = array;
        }

        @Override
        public int size() {
            return array.length;
        }

        @Override
        public Object[] toArray() {
            return array; // NOSONAR: deliberately not a copy, see the class comment
        }

        @SuppressWarnings("unchecked")
        @Override
        public Iterator<E> iterator() {
            return (Iterator<E>) Arrays.asList(array).iterator();
        }
    }

    @Override
    public Stream<List<T>> rollup() throws IllegalStateException {
        assertNotClosed();

        final RollupIterator<T> iter = new RollupIterator<>(this);
        return newStream(iter, false, null, mergeCloseHandlers(iter, closeHandlers(), true));
    }

    private static final class RollupIterator<T> extends SnapshotListIterator<T> {
        private AbstractStream<T> source;
        private List<T> elements;

        RollupIterator(final AbstractStream<T> source) {
            this.source = source;
        }

        @Override
        int load() {
            final AbstractStream<T> input = source;
            if (input == null) {
                return 0;
            }

            // Immutable prefix views share this single copy without aliasing the caller's array.
            final List<T> snapshot = ImmutableList.wrap(Arrays.asList(input.toArrayWithoutClosing()));
            source = null;
            elements = snapshot;
            return snapshot.size() + 1;
        }

        @Override
        List<T> read(final int index) {
            final List<T> snapshot = elements;
            if (closed) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return snapshot.subList(0, index);
        }

        @Override
        void release() {
            source = null;
            elements = null;
        }
    }

    @Override
    public Stream<T> buffered() throws IllegalStateException {
        return buffered(DEFAULT_BUFFERED_SIZE_PER_ITERATOR);
    }

    @Override
    public Stream<T> buffered(final int bufferSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(bufferSize, cs.bufferSize);

        final BlockingQueue<T> queueToBuffer;

        try {
            queueToBuffer = newBoundedQueue(bufferSize);
        } catch (final Throwable e) {
            // No stream owns this one yet: release it (and any file/JDBC handle behind it) before the failure propagates.
            closeAfterFailure(e);
            throw e;
        }

        return bufferedStage(queueToBuffer, true);
    }

    @Override
    public Stream<T> buffered(final BlockingQueue<T> queueToBuffer) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(queueToBuffer, cs.queueToBuffer);
        final boolean empty;
        try {
            empty = queueToBuffer.isEmpty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        checkArgument(empty, "'queueToBuffer' must be empty");
        return bufferedStage(queueToBuffer, false);
    }

    private Stream<T> bufferedStage(final BlockingQueue<T> queueToBuffer, final boolean ownsQueue) {
        if (ownsQueue && this instanceof IteratorStream<T> input && hasSplitParts(input.elements)) {
            final BufferedParts<T> parts = new BufferedParts<>(this, queueToBuffer);
            return newStream(parts, isSorted(), comparator(), mergeCloseHandlers(parts, closeHandlers(), true));
        }

        final BufferedStage<T> stage = new BufferedStage<>(this, queueToBuffer, ownsQueue);
        return newStream(stage, isSorted(), comparator(), mergeCloseHandlers(stage, closeHandlers(), true));
    }

    // A held closed stage must not pin the original queue, its backing array or a failed worker.
    // Use constructor arguments rather than final captures that cannot be cleared.
    private static class BufferedStage<T> extends ObjIteratorEx<T> implements LocalRunnable {
        private final boolean ownsQueue;
        private AbstractStream<T> source;
        private BlockingQueue<T> initialQueue;
        private volatile BufferedIterator<T> delegate;
        private volatile boolean closed;
        private boolean starting;

        BufferedStage(final AbstractStream<T> source, final BlockingQueue<T> queue, final boolean ownsQueue) {
            this.source = source;
            initialQueue = queue;
            this.ownsQueue = ownsQueue;
        }

        Iterator<T> producer(final ObjIteratorEx<T> input) {
            return input;
        }

        private BufferedIterator<T> getDelegate() {
            final BufferedIterator<T> current = delegate;
            if (current != null) {
                return current;
            }

            final AbstractStream<T> owner = source;
            final BlockingQueue<T> queue = initialQueue;
            if (closed || owner == null || queue == null) {
                return BufferedIterator.empty();
            }
            if (starting) {
                throw new IllegalStateException("Recursive buffered stream initialization");
            }

            // One reader starts the task. Never hold a lock over queue or executor callbacks.
            // A failed start is retryable. Publish before checking closed so either the reader
            // or a concurrent close will release a late producer.
            starting = true;
            try {
                final BufferedIterator<T> started = startBuffered(Arrays.<Iterator<? extends T>> asList(producer(owner.iteratorEx())), 1, queue, false, null,
                        null, ownsQueue, () -> closed);
                delegate = started;
                initialQueue = null;
                if (closed) {
                    delegate = null;
                    started.closeResource();
                    return BufferedIterator.empty();
                }
                return started;
            } finally {
                starting = false;
            }
        }

        @Override
        public boolean hasNext() {
            final AbstractStream<T> owner = source;
            if (closed || owner == null) {
                return false;
            }
            if (getDelegate().hasNext()) {
                return !closed;
            }

            // A caller consuming only through the iterator can exhaust the input without
            // ever explicitly closing the pipeline.
            closeResource();
            owner.close();
            return false;
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return getDelegate().next();
        }

        @Override
        public void closeResource() {
            closed = true;
            final BufferedIterator<T> current = delegate;
            delegate = null;
            initialQueue = null;
            source = null;
            if (current != null) {
                current.closeResource();
            }
        }

        @Override
        public void run() {
            closeResource();
        }
    }

    // Only an internal split and an internal queue leave the children unobserved. A supplied
    // queue or a user stage before buffering can retain a reference when the producer publishes it.
    private static final class BufferedParts<E> extends HeldParts<E> {
        private final BufferedStage<E> stage;
        private int remaining;
        private E reserved;

        BufferedParts(final AbstractStream<E> source, final BlockingQueue<E> queue) {
            stage = new BufferedStage<>(source, queue, true) {
                @Override
                Iterator<E> producer(final ObjIteratorEx<E> input) {
                    return publishing(input);
                }
            };
        }

        private Iterator<E> publishing(final ObjIteratorEx<E> input) {
            return new Iterator<>() {
                private boolean started;

                @Override
                public boolean hasNext() {
                    return !closed && input.hasNext();
                }

                @Override
                public E next() {
                    if (!started) {
                        // Read the live position on the producer. The first queue offer publishes
                        // this count to the consumer, which alone updates it thereafter.
                        remaining = (int) input.remainingForCount();
                        started = true;
                    }

                    final E value = input.next();
                    final Stream<?> child = (Stream<?>) value;
                    final boolean owned = ownsSplitParts(input);
                    synchronized (BufferedParts.this) {
                        if (!owned) {
                            markObserved();
                            return value;
                        }
                        if (!closed) {
                            hold(child);
                            return value;
                        }
                    }
                    child.close();
                    return value;
                }
            };
        }

        @Override
        long remainingForCount() {
            return hasNext() ? remaining : 0;
        }

        @Override
        public boolean hasNext() {
            return !closed && (reserved != null || stage.hasNext());
        }

        @Override
        public E next() {
            final E saved = reserved;
            final E value = saved == null ? stage.next() : saved;
            synchronized (this) {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                deliver(value);
                reserved = null;
                remaining--;
            }
            return value;
        }

        @Override
        public void advance(final long distance) {
            if (distance <= 0 || !hasNext()) {
                return;
            }

            // An interrupted second poll must leave the first part available for a retry.
            if (reserved == null) {
                final E value = stage.next();
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    reserved = value;
                }
            }

            if (distance > 1 && remaining > 1 && stage.hasNext()) {
                stage.next();
                remaining--;
            }
            reserved = null;
            remaining--;
        }

        @Override
        public long count() {
            long count = 0;
            while (hasNext()) {
                advance(1);
                count++;
            }
            return count;
        }

        @Override
        void detach() {
            reserved = null;
        }

        @Override
        void stop() {
            stage.closeResource();
        }
    }

    @Override
    public Stream<T> append(final Stream<T> stream) throws IllegalStateException {
        assertNotClosed();

        return Stream.concat(this, stream);
    }

    @Override
    public Stream<T> append(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        final Stream<T> s;

        try {
            if (N.isEmpty(c)) {
                // deep review 2026-11-30 G13: nothing to append. Return this stream itself, as append(Optional.empty())
                // and the primitive streams' append(x...) do: it keeps the sorted state and the array-backed fast paths
                // that a concatenation with an empty stream dropped. Stream.of(c) made the same isEmpty() call.
                return this;
            }

            s = Stream.of(ObjIteratorEx.ofNonEmpty(c));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return append(s);
    }

    @Override
    public Stream<T> append(final Optional<T> optional) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : append(optional.orElseThrow());
    }

    @Override
    public Stream<T> prepend(final Stream<T> stream) throws IllegalStateException {
        assertNotClosed();

        return Stream.concat(stream, this);
    }

    @Override
    public Stream<T> prepend(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        final Stream<T> s;

        try {
            if (N.isEmpty(c)) {
                // deep review 2026-11-30 G13: nothing to prepend; see append(Collection).
                return this;
            }

            s = Stream.of(ObjIteratorEx.ofNonEmpty(c));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return prepend(s);
    }

    @Override
    public Stream<T> prepend(final Optional<T> optional) throws IllegalStateException, IllegalArgumentException { //NOSONAR
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : prepend(optional.orElseThrow());
    }

    @Override
    public Stream<T> mergeWith(final Collection<? extends T> b, final BiFunction<? super T, ? super T, MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        final Iterator<? extends T> iterB;

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // Collection merge and zip consume the cursor internally. Acquiring it here must
        // preserve existing aliases without marking a private upstream cycle as retained.
        return Stream.merge(iteratorForPipeline(), iterB, nextSelector).onClose(newCloseHandler(this));
    }

    @Override
    public Stream<T> mergeWith(final Stream<? extends T> b, final BiFunction<? super T, ? super T, MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        return Stream.merge(this, b, nextSelector);
    }

    @Override
    public <T2, R> Stream<R> zipWith(final Collection<T2> b, final BiFunction<? super T, ? super T2, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return Stream.<T, T2, R> zip(iteratorForPipeline(), iterB, zipFunction).onClose(newCloseHandler(this));
    }

    @Override
    public <T2, R> Stream<R> zipWith(final Collection<T2> b, final T valueForNoneA, final T2 valueForNoneB,
            final BiFunction<? super T, ? super T2, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return Stream.<T, T2, R> zip(iteratorForPipeline(), iterB, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(this));
    }

    @Override
    public <T2, T3, R> Stream<R> zipWith(final Collection<T2> b, final Collection<T3> c,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final Iterator<T3> iterC;

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return Stream.<T, T2, T3, R> zip(iteratorForPipeline(), iterB, iterC, zipFunction).onClose(newCloseHandler(this));
    }

    @Override
    public <T2, T3, R> Stream<R> zipWith(final Collection<T2> b, final Collection<T3> c, final T valueForNoneA, final T2 valueForNoneB, final T3 valueForNoneC,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final Iterator<T3> iterC;

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return Stream.<T, T2, T3, R> zip(iteratorForPipeline(), iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction)
                .onClose(newCloseHandler(this));
    }

    @Override
    public <T2, R> Stream<R> zipWith(final Stream<T2> b, final BiFunction<? super T, ? super T2, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return Stream.zip(this, b, zipFunction);
    }

    @Override
    public <T2, R> Stream<R> zipWith(final Stream<T2> b, final T valueForNoneA, final T2 valueForNoneB,
            final BiFunction<? super T, ? super T2, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return Stream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction);
    }

    @Override
    public <T2, T3, R> Stream<R> zipWith(final Stream<T2> b, final Stream<T3> c, final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return Stream.zip(this, b, c, zipFunction);
    }

    @Override
    public <T2, T3, R> Stream<R> zipWith(final Stream<T2> b, final Stream<T3> c, final T valueForNoneA, final T2 valueForNoneB, final T3 valueForNoneC,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return Stream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction);
    }

    private static final Function<Object, String> TO_LINE_OF_STRING = N::stringOf;

    @Override
    public Stream<T> onEachSave(final File output) throws IllegalStateException {
        assertNotClosed();

        return onEachSave(TO_LINE_OF_STRING, output);
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final File output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        return saveLines(new LineSavingIterator<>(iteratorEx(), toLine, null, output));
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final OutputStream output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        return saveLines(new LineSavingIterator<>(iteratorEx(), toLine, output));
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final Writer output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        return saveLines(new LineSavingIterator<>(iteratorEx(), toLine, null, output));
    }

    @Override
    public Stream<T> onEachSave(final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        return saveLines(new LineSavingIterator<>(iteratorEx(), null, write, output));
    }

    @Override
    public Stream<T> onEachSave(final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        return saveLines(new LineSavingIterator<>(iteratorEx(), null, write, output));
    }

    private Stream<T> saveLines(final LineSavingIterator<T> iter) {
        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter.closeRow, closeHandlers(), true));
    }

    // Writer callbacks can close this stage, just as a JDBC setter can close the stream in the
    // middle of a row. Use the same close gate so a pooled writer stays valid through the callback.
    private static final class LineSavingIterator<E> extends ObjIteratorEx<E> {
        private final JdbcRowClose closeRow = new JdbcRowClose(this::releaseResources);
        private final OutputBatch batch = new OutputBatch();
        private final boolean fileTarget;
        private final boolean byteTarget;
        private Iterator<E> source;
        private Function<? super E, String> toLine;
        private Throwables.BiConsumer<? super E, Writer, IOException> write;
        private File file;
        private OutputStream bytes;
        private Writer output;
        private BufferedWriter writer;
        private boolean opening;
        private boolean recycle;

        LineSavingIterator(final Iterator<E> source, final Function<? super E, String> toLine,
                final Throwables.BiConsumer<? super E, Writer, IOException> write, final File file) {
            this.source = source;
            this.toLine = toLine;
            this.write = write;
            this.file = file;
            fileTarget = true;
            byteTarget = false;
        }

        LineSavingIterator(final Iterator<E> source, final Function<? super E, String> toLine,
                final Throwables.BiConsumer<? super E, Writer, IOException> write, final Writer output) {
            this.source = source;
            this.toLine = toLine;
            this.write = write;
            this.output = output;
            fileTarget = false;
            byteTarget = false;
        }

        LineSavingIterator(final Iterator<E> source, final Function<? super E, String> toLine, final OutputStream output) {
            this.source = source;
            this.toLine = toLine;
            bytes = output;
            fileTarget = false;
            byteTarget = true;
        }

        @Override
        public boolean hasNext() {
            final Iterator<E> input = source;
            if (closeRow.isClosed() || input == null || (fileTarget && writer == null && !open())) {
                return false;
            }

            // An upstream read may block until its own close handler runs.
            return input.hasNext() && !closeRow.isClosed();
        }

        @Override
        public E next() {
            final Iterator<E> input = source;
            final Function<? super E, String> formatter = toLine;
            if (closeRow.isClosed() || input == null || (fileTarget && writer == null && !open())) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // File traversal creates or truncates even an empty output. Caller-owned destinations
            // are validated only on the first element, before its formatter runs.
            final E value = input.next();
            if (closeRow.isClosed() || (writer == null && !open())) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Formatters, like the source itself, may wait for a close handler.
            final String line = formatter == null ? null : formatter.apply(value);
            closeRow.begin();
            Throwable failure = null;
            try {
                // A manual iterator can resume with more rows after a failed periodic flush.
                batch.flushFailed = false;
                if (formatter == null) {
                    write.accept(value, writer);
                } else {
                    writer.write(line == null ? Strings.NULL : line);
                }

                if (!closeRow.closedByOwner()) {
                    writer.write(IOUtil.LINE_SEPARATOR_UNIX);
                    batch.rowWritten(writer);
                }
            } catch (final IOException e) {
                final RuntimeException wrapped = toRuntimeException(e);
                failure = wrapped;
                throw wrapped;
            } catch (final Throwable e) {
                failure = e;
                throw e;
            } finally {
                closeRow.end(failure);
            }

            return value;
        }

        private boolean open() {
            checkSelection(opening);
            if (!closeRow.tryBegin()) {
                return false;
            }

            opening = true;
            Throwable failure = null;
            try {
                // An open failure is retryable. Keep a file writer that opened successfully if
                // obtaining its buffer fails, so retry or close still owns that file handle.
                if (fileTarget && output == null) {
                    output = IOUtil.newFileWriter(file);
                    file = null;
                }

                writer = byteTarget ? Objectory.createBufferedWriter(InternalUtil.checkedOutput(bytes))
                        : Objectory.createBufferedWriter(InternalUtil.checkedOutput(output));
                recycle = writer != output;
                bytes = null;
                if (!fileTarget) {
                    output = null;
                }
            } catch (final Throwable e) {
                failure = e;
                throw e;
            } finally {
                opening = false;
                closeRow.end(failure);
            }

            return !closeRow.isClosed();
        }

        @Override
        public void closeResource() {
            closeRow.run();
        }

        private void releaseResources() {
            final BufferedWriter buffered = writer;
            final Writer owned = fileTarget ? output : null;
            writer = null;
            output = null;
            bytes = null;
            file = null;
            source = null;
            toLine = null;
            write = null;

            // Only file destinations belong to this stage. Keep a failed flush primary if closing
            // the file also fails, and never recycle an existing writer supplied by the caller.
            try (owned) {
                if (buffered != null) {
                    try {
                        batch.finish(buffered, recycle, null);
                    } catch (final IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /**
     * The pass-through iterator of the JDBC {@code onEachSave(..)} overloads. Each element is pulled from {@code source}
     * outside any lock (a blocked upstream can then be released by its close handler) and saved inside the
     * {@code JdbcRowClose} gate, which makes a concurrent {@code close()} wait for the row in flight before
     * {@code releaseResources()} flushes the pending batch and releases the statement/connection.
     *
     * @param <E> the element type
     */
    private abstract static class JdbcSavingIterator<E> extends ObjIteratorEx<E> {
        private final Iterator<E> source;
        final JdbcRowClose closeRow = new JdbcRowClose(this::releaseResources);

        JdbcSavingIterator(final Iterator<E> source) {
            this.source = source;
        }

        abstract void save(E value) throws SQLException;

        abstract void releaseResources();

        @Override
        public boolean hasNext() {
            return !closeRow.isClosed() && source.hasNext() && !closeRow.isClosed();
        }

        @Override
        public E next() {
            if (closeRow.isClosed()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Pull outside the lock so a blocked upstream can be released by its close handler.
            final E next = source.next();
            synchronized (this) {
                closeRow.begin();
                Throwable failure = null;
                try {
                    save(next);
                } catch (final SQLException e) {
                    final RuntimeException wrapped = ExceptionUtil.toRuntimeException(e, true);
                    failure = wrapped;
                    throw wrapped;
                } catch (final Throwable e) {
                    failure = e;
                    throw e;
                } finally {
                    closeRow.end(failure);
                }
            }
            return next;
        }

        @Override
        public void closeResource() {
            closeRow.run();
        }
    }

    @Override
    public Stream<T> onEachSave(final PreparedStatement statement, final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return onEachSave(statement, 1, 0, stmtSetter);
    }

    @Override
    public Stream<T> onEachSave(final PreparedStatement statement, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(statement, cs.statement);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        final JdbcSavingIterator<T> iter = new JdbcSavingIterator<>(iteratorEx()) {
            private final boolean isBatchUsed = batchSize > 1;
            long cnt = 0;

            @Override
            void save(final T next) throws SQLException {
                stmtSetter.accept(next, statement);

                if (isBatchUsed) {
                    statement.addBatch();

                    // A rejected add must not hide earlier queued rows from the partial-batch flush on close.
                    if (++cnt % batchSize == 0) {
                        DataSourceUtil.executeBatch(statement);

                        if (batchIntervalInMillis > 0) {
                            N.sleepUninterruptibly(batchIntervalInMillis);
                        }
                    }
                } else {
                    statement.execute();
                }
            }

            @Override
            void releaseResources() {
                if (isBatchUsed && (cnt % batchSize) > 0) {
                    cnt = 0;
                    try {
                        DataSourceUtil.executeBatch(statement);
                    } catch (final SQLException e) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    }
                }
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter.closeRow, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final Connection connection, final String insertSQL,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return onEachSave(connection, insertSQL, 1, 0, stmtSetter);
    }

    @Override
    public Stream<T> onEachSave(final Connection connection, final String insertSQL, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(connection, cs.connection);
        checkArgNotNull(insertSQL, cs.insertSQL);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        final JdbcSavingIterator<T> iter = new JdbcSavingIterator<>(iteratorEx()) {
            private PreparedStatement stmt = null;
            private boolean initialized = false;
            private final boolean isBatchUsed = batchSize > 1;
            long cnt = 0;

            @Override
            void save(final T next) throws SQLException {
                if (!initialized) {
                    init();
                }

                stmtSetter.accept(next, stmt);

                if (isBatchUsed) {
                    stmt.addBatch();

                    // Count only successful adds so close still flushes the pending rows after a failed add.
                    if (++cnt % batchSize == 0) {
                        DataSourceUtil.executeBatch(stmt);

                        if (batchIntervalInMillis > 0) {
                            N.sleepUninterruptibly(batchIntervalInMillis);
                        }
                    }
                } else {
                    stmt.execute();
                }
            }

            @Override
            void releaseResources() {
                final PreparedStatement toClose = stmt;
                final long pendingCount = cnt;
                stmt = null;
                cnt = 0;

                if (toClose != null) {
                    try {
                        if (isBatchUsed && (pendingCount % batchSize) > 0) {
                            DataSourceUtil.executeBatch(toClose);
                        }
                    } catch (final SQLException e) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    } finally {
                        DataSourceUtil.closeQuietly(toClose);
                    }
                }
            }

            private void init() {
                // Mark initialized only once the statement is prepared: after a failed prepareStatement a later
                // next() retries - and fails again with the SQL failure - instead of passing a null statement on.
                try {
                    stmt = connection.prepareStatement(insertSQL);
                } catch (final SQLException e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }

                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter.closeRow, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final javax.sql.DataSource dataSource, final String insertSQL,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return onEachSave(dataSource, insertSQL, 1, 0, stmtSetter);
    }

    @Override
    public Stream<T> onEachSave(final javax.sql.DataSource dataSource, final String insertSQL, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(dataSource, cs.dataSource);
        checkArgNotNull(insertSQL, cs.insertSQL);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        final JdbcSavingIterator<T> iter = new JdbcSavingIterator<>(iteratorEx()) {
            private Connection conn = null;
            private PreparedStatement stmt = null;
            private boolean initialized = false;
            private final boolean isBatchUsed = batchSize > 1;
            long cnt = 0;

            @Override
            void save(final T next) throws SQLException {
                if (!initialized) {
                    init();
                }

                stmtSetter.accept(next, stmt);

                if (isBatchUsed) {
                    stmt.addBatch();

                    // Count only successful adds so close still flushes the pending rows after a failed add.
                    if (++cnt % batchSize == 0) {
                        DataSourceUtil.executeBatch(stmt);

                        if (batchIntervalInMillis > 0) {
                            N.sleepUninterruptibly(batchIntervalInMillis);
                        }
                    }
                } else {
                    stmt.execute();
                }
            }

            @Override
            void releaseResources() {
                final PreparedStatement toCloseStmt = stmt;
                final Connection toReleaseConn = conn;
                final long pendingCount = cnt;
                stmt = null;
                conn = null;
                cnt = 0;

                try {
                    if (toCloseStmt != null) {
                        try {
                            if (isBatchUsed && (pendingCount % batchSize) > 0) {
                                DataSourceUtil.executeBatch(toCloseStmt);
                            }
                        } catch (final SQLException e) {
                            throw ExceptionUtil.toRuntimeException(e, true);
                        } finally {
                            DataSourceUtil.closeQuietly(toCloseStmt);
                        }
                    }
                } finally {
                    DataSourceUtil.releaseConnection(toReleaseConn, dataSource);
                }
            }

            private void init() {
                // Mark initialized only once the statement is prepared (see the Connection overload): a failed
                // getConnection/prepareStatement is retried by a later next() instead of using a null statement. A
                // connection kept after an unchecked prepareStatement failure is reused, not replaced and leaked.
                try {
                    if (conn == null) {
                        conn = dataSource.getConnection();
                    }

                    stmt = conn.prepareStatement(insertSQL);
                } catch (final SQLException e) {
                    final Connection failedConnection = conn;
                    conn = null;
                    try {
                        if (stmt != null) {
                            DataSourceUtil.closeQuietly(stmt);
                        }
                    } finally {
                        DataSourceUtil.releaseConnection(failedConnection, dataSource);
                    }

                    throw ExceptionUtil.toRuntimeException(e, true);
                }

                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter.closeRow, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public long persist(final File output) throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        return persist(null, null, TO_LINE_OF_STRING, output);
    }

    @Override
    public long persist(final String header, final String tail, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        return persist(header, tail, TO_LINE_OF_STRING, output);
    }

    @Override
    public long persist(final Function<? super T, String> toLine, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);
        return persistFile(output, writer -> persistLines(header, tail, toLine, null, writer));
    }

    @Override
    public long persist(final Function<? super T, String> toLine, final OutputStream output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final OutputStream output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);
        return persistBuffered(output, Objectory::createBufferedWriter, writer -> persistLines(header, tail, toLine, null, writer));
    }

    @Override
    public long persist(final Function<? super T, String> toLine, final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);
        return persistLines(header, tail, toLine, null, output);
    }

    @Override
    public long persist(final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        return persist(null, null, write, output);
    }

    @Override
    public long persist(final String header, final String tail, final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);
        return persistFile(output, writer -> persistLines(header, tail, null, write, writer));
    }

    @Override
    public long persist(final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        return persist(null, null, write, output);
    }

    @Override
    public long persist(final String header, final String tail, final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);
        return persistLines(header, tail, null, write, output);
    }

    // All file terminals own their writer. Open failures must close the stream, and an additional
    // close failure must be suppressed on the original write or traversal failure.
    private long persistFile(final File output, final Throwables.ToLongFunction<Writer, IOException> sink) throws IOException {
        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return sink.applyAsLong(writer);
        } catch (final Throwable e) {
            final Writer toClose = writer;
            writer = null;
            closeAfterFailure(toClose, e);
            throw e;
        } finally {
            try {
                IOUtil.close(writer);
            } finally {
                close();
            }
        }
    }

    // The caller owns the byte stream. The sink flushes the wrapper and this method returns
    // it to its pool even on failure, without closing the destination.
    private long persistBuffered(final OutputStream output, final Function<OutputStream, ? extends BufferedWriter> wrap,
            final Throwables.ToLongFunction<Writer, IOException> sink) throws IOException {
        BufferedWriter writer = null;

        try {
            writer = wrap.apply(InternalUtil.checkedOutput(output));
            return sink.applyAsLong(writer);
        } catch (final Throwable e) {
            final BufferedWriter toRecycle = writer;
            writer = null;
            recycleAfterFailure(toRecycle, e);
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                if (writer != null) {
                    Objectory.recycle(writer);
                }
            } finally {
                close();
            }
        }
    }

    private long persistLines(final String header, final String tail, final Function<? super T, String> toLine,
            final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output) throws IOException {
        try {
            final BufferedWriter bw = Objectory.createBufferedWriter(InternalUtil.checkedOutput(output));
            final OutputBatch batch = new OutputBatch();
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                if (header != null) {
                    bw.write(header);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }

                while (iter.hasNext()) {
                    if (write != null) {
                        write.accept(iter.next(), bw);
                    } else {
                        final String line = toLine.apply(iter.next());
                        bw.write(line == null ? Strings.NULL : line);
                    }
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    batch.rowWritten(bw);
                }

                if (tail != null) {
                    bw.write(tail);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                batch.finish(bw, bw != output, primaryFailure);
            }

            return batch.count;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long persist(final PreparedStatement statement, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter)
            throws IllegalStateException, IllegalArgumentException, SQLException {
        assertNotClosed();

        checkArgNotNull(statement, cs.statement);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        final boolean isBatchUsed = batchSize > 1;

        try {
            @SuppressWarnings("resource")
            final Iterator<T> iter = iteratorEx();
            long cnt = 0;

            while (iter.hasNext()) {
                stmtSetter.accept(iter.next(), statement);
                cnt++;

                if (isBatchUsed) {
                    statement.addBatch();

                    if (cnt % batchSize == 0) {
                        DataSourceUtil.executeBatch(statement);

                        // deep review 2026-11-30 (round 2): the interval throttles the database between batches, so there
                        // is no pause after the last one (the call used to return batchIntervalInMillis late whenever the
                        // element count was a multiple of batchSize). Whether a batch is the last one is only known from
                        // hasNext(), which may itself wait for an upstream that produces asynchronously (buffered(), a
                        // queue): that wait is part of the pause, as it was when the pause came first, so only the rest
                        // of the interval is slept.
                        if (batchIntervalInMillis > 0) {
                            final long batchDoneAt = System.nanoTime();

                            if (!iter.hasNext()) {
                                break; // The final full batch already probed the source to its end.
                            }

                            final long remainingMillis = batchIntervalInMillis - (System.nanoTime() - batchDoneAt) / 1_000_000L;

                            if (remainingMillis > 0) {
                                N.sleepUninterruptibly(remainingMillis);
                            }
                        }
                    }
                } else {
                    statement.execute();
                }
            }

            if (isBatchUsed && cnt % batchSize > 0) {
                DataSourceUtil.executeBatch(statement);
            }

            return cnt;
        } catch (final Throwable e) {
            if (isBatchUsed) {
                // The statement belongs to the caller: rows added by addBatch() but not yet executed would otherwise be
                // inserted by the caller's next executeBatch() (e.g. on a retry). DataSourceUtil.executeBatch clears the
                // batch on its own failure path for the same reason.
                try {
                    statement.clearBatch();
                } catch (final Throwable e2) {
                    // A JDBC driver may reuse its failure instance when clearing the failed batch.
                    addSuppressedIfDistinct(e, e2);
                }
            }

            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long persist(final Connection connection, final String insertSQL, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter)
            throws IllegalStateException, IllegalArgumentException, SQLException {
        assertNotClosed();

        checkArgNotNull(connection, cs.connection);
        checkArgNotNull(insertSQL, cs.insertSQL);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        PreparedStatement stmt = null;

        try {
            stmt = connection.prepareStatement(insertSQL);

            return persist(stmt, batchSize, batchIntervalInMillis, stmtSetter);
        } catch (final Throwable e) {
            // prepareStatement can fail before persist(PreparedStatement, ...) owns (and closes) this stream.
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                DataSourceUtil.closeQuietly(stmt);
            } finally {
                close();
            }
        }
    }

    @Override
    public long persist(final javax.sql.DataSource dataSource, final String insertSQL, final int batchSize, final long batchIntervalInMillis,
            final Throwables.BiConsumer<? super T, ? super PreparedStatement, SQLException> stmtSetter)
            throws IllegalStateException, IllegalArgumentException, SQLException {
        assertNotClosed();

        checkArgNotNull(dataSource, cs.dataSource);
        checkArgNotNull(insertSQL, cs.insertSQL);
        checkArgNotNegative(batchSize, cs.batchSize);
        checkArgNotNegative(batchIntervalInMillis, cs.batchIntervalInMillis);
        checkArgNotNull(stmtSetter, cs.stmtSetter);

        Connection conn = null;
        PreparedStatement stmt = null;

        try {
            conn = dataSource.getConnection();
            stmt = conn.prepareStatement(insertSQL);

            return persist(stmt, batchSize, batchIntervalInMillis, stmtSetter);
        } catch (final Throwable e) {
            // getConnection/prepareStatement can fail before persist(PreparedStatement, ...) owns (and closes) this stream.
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                DataSourceUtil.closeQuietly(stmt);
            } finally {
                try {
                    DataSourceUtil.releaseConnection(conn, dataSource);
                } finally {
                    close();
                }
            }
        }
    }

    @Override
    public long persistToCsv(final File output) throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);
        return persistFile(output, writer -> persistCsvRows(null, writer));
    }

    @Override
    public long persistToCsv(final Collection<String> headers, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();
        final List<Object> snapshot = snapshotCsvHeaders(headers, output);
        return persistFile(output, writer -> persistCsvRows(snapshot, writer));
    }

    @Override
    public long persistToCsv(final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);
        return persistBuffered(output, Objectory::createBufferedCsvWriter, writer -> persistCsvRows(null, writer));
    }

    @Override
    public long persistToCsv(final Collection<String> headers, final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();
        final List<Object> snapshot = snapshotCsvHeaders(headers, output);
        return persistBuffered(output, Objectory::createBufferedCsvWriter, writer -> persistCsvRows(snapshot, writer));
    }

    @Override
    public long persistToCsv(final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();
        checkArgNotNull(output, cs.output);
        return persistCsvRows(null, output);
    }

    @Override
    public long persistToCsv(final Collection<String> csvHeaders, final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();
        return persistCsvRows(snapshotCsvHeaders(csvHeaders, output), output);
    }

    private List<Object> snapshotCsvHeaders(final Collection<String> headers, final Object output) {
        checkArgNotEmpty(headers, cs.csvHeaders);
        checkArgNotNull(output, cs.output);

        // Even a nonempty collection can fail while being copied. Finish reading the caller's
        // headers before opening a file for writing, which would truncate an existing export.
        try {
            final List<Object> snapshot = new ArrayList<>(headers);
            N.checkArgNotEmpty(snapshot, cs.csvHeaders);
            return snapshot;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    private static void writeCsvHeaders(final BufferedCsvWriter writer, final List<Object> headers) throws IOException {
        for (int i = 0, size = headers.size(); i < size; i++) {
            if (i > 0) {
                writer.write(SK._COMMA);
            }

            CsvUtil.writeField(writer, null, headers.get(i));
        }
    }

    private long persistCsvRows(final List<Object> csvHeaders, final Writer output) throws IOException {
        try {
            final List<Object> headers = csvHeaders == null ? new ArrayList<>() : csvHeaders;
            final boolean isBufferedWriter = output instanceof BufferedCsvWriter;
            final BufferedCsvWriter bw = isBufferedWriter ? (BufferedCsvWriter) output : Objectory.createBufferedCsvWriter(InternalUtil.checkedOutput(output));

            final char separator = SK._COMMA;
            final OutputBatch batch = new OutputBatch();
            T next = null;
            Class<?> cls = null;
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                if (iter.hasNext()) {
                    next = iter.next();

                    if (next == null) {
                        throw new IllegalArgumentException(
                                "null is not supported for CSV format. Use bean/Map rows, or Collection/Object[] rows with explicit headers");
                    }

                    cls = next.getClass();

                    if (Beans.isBeanClass(cls)) {
                        final BeanInfo beanInfo = ParserUtil.getBeanInfo(cls);

                        if (N.isEmpty(headers)) {
                            headers.addAll(beanInfo.propNameList);
                        }

                        final int headSize = headers.size();
                        final PropInfo[] propInfos = new PropInfo[headSize];
                        PropInfo propInfo = null;

                        for (int i = 0; i < headSize; i++) {
                            final Object header = headers.get(i);
                            propInfos[i] = header == null ? null : beanInfo.getPropInfo(header.toString());

                            if (propInfos[i] == null) {
                                throw new IllegalArgumentException("Property '" + header + "' is not found in " + cls);
                            }
                        }

                        writeCsvHeaders(bw, headers);

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            propInfo = propInfos[i];

                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, propInfo.jsonXmlType, propInfo.getPropValue(next));
                        }

                        batch.rowWritten(bw);

                        // A later row may be of another bean class (e.g. sibling subclasses in a Stream<Animal>), so the
                        // header properties are resolved per row class - each row is read through its own class's
                        // accessors - and a row is rejected only if its class lacks a header property.
                        final Class<?> firstCls = cls;
                        Map<Class<?>, PropInfo[]> propInfosByClass = null;
                        Class<?> rowCls = cls;
                        PropInfo[] rowPropInfos = propInfos;

                        while (iter.hasNext()) {
                            next = checkCsvRowType(iter.next(), Object.class, batch.count + 1);

                            if (next.getClass() != rowCls) {
                                rowCls = next.getClass();

                                if (propInfosByClass == null) {
                                    propInfosByClass = new HashMap<>();
                                    propInfosByClass.put(firstCls, propInfos);
                                }

                                rowPropInfos = propInfosByClass.get(rowCls);

                                if (rowPropInfos == null) {
                                    rowPropInfos = getCsvBeanRowPropInfos(rowCls, headers, firstCls, batch.count + 1);
                                    propInfosByClass.put(rowCls, rowPropInfos);
                                }
                            }

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                propInfo = rowPropInfos[i];

                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, propInfo.jsonXmlType, propInfo.getPropValue(next));
                            }

                            batch.rowWritten(bw);
                        }
                    } else if (next instanceof Map) {
                        Map<Object, Object> row = (Map<Object, Object>) next;

                        if (N.isEmpty(headers)) {
                            headers.addAll(row.keySet());
                        }

                        final int headSize = headers.size();

                        writeCsvHeaders(bw, headers);

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, row.get(headers.get(i)));
                        }

                        batch.rowWritten(bw);

                        while (iter.hasNext()) {
                            row = (Map<Object, Object>) checkCsvRowType(iter.next(), Map.class, batch.count + 1);

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, row.get(headers.get(i)));
                            }

                            batch.rowWritten(bw);
                        }
                    } else if (N.notEmpty(headers) && next instanceof Collection) {
                        final int headSize = headers.size();
                        Collection<Object> row = (Collection<Object>) next;

                        checkCsvRowSize(row.size(), headSize, 1);

                        writeCsvHeaders(bw, headers);

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        Iterator<Object> rowIter = row.iterator();

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, rowIter.next());
                        }

                        batch.rowWritten(bw);

                        while (iter.hasNext()) {
                            row = (Collection<Object>) checkCsvRowType(iter.next(), Collection.class, batch.count + 1);
                            checkCsvRowSize(row.size(), headSize, batch.count + 1);
                            rowIter = row.iterator();

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, rowIter.next());
                            }

                            batch.rowWritten(bw);
                        }
                    } else if (N.notEmpty(headers) && next instanceof Object[] row) {
                        final int headSize = headers.size();
                        checkCsvRowSize(row.length, headSize, 1);

                        writeCsvHeaders(bw, headers);

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, row[i]);
                        }

                        batch.rowWritten(bw);

                        while (iter.hasNext()) {
                            row = (Object[]) checkCsvRowType(iter.next(), Object[].class, batch.count + 1);
                            checkCsvRowSize(row.length, headSize, batch.count + 1);

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, row[i]);
                            }

                            batch.rowWritten(bw);
                        }
                    } else {
                        throw new IllegalArgumentException(
                                cls + " is not supported for CSV format. Use bean/Map rows, or Collection/Object[] rows with explicit headers");
                    }
                } else if (N.notEmpty(headers)) {
                    writeCsvHeaders(bw, headers);
                }
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                batch.finish(bw, !isBufferedWriter, primaryFailure);
            }

            return batch.count;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Resolves the header properties for a bean CSV row whose class differs from the first row's.
     *
     * @param rowCls the class of the row
     * @param headers the CSV headers (property names)
     * @param firstCls the class of the first row, for the message
     * @param rowNum the 1-based position of the row among the data rows
     * @return the property of {@code rowCls} for each header, in header order
     * @throws IllegalArgumentException if {@code rowCls} is not a bean class or lacks a header property
     */
    private static PropInfo[] getCsvBeanRowPropInfos(final Class<?> rowCls, final List<Object> headers, final Class<?> firstCls, final long rowNum)
            throws IllegalArgumentException {
        if (!Beans.isBeanClass(rowCls)) {
            throw new IllegalArgumentException("CSV row " + rowNum + " is a " + ClassUtil.getCanonicalClassName(rowCls) + ", but the first row is a bean ("
                    + ClassUtil.getCanonicalClassName(firstCls) + "); every row must be a bean that has all header properties");
        }

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowCls);
        final int headSize = headers.size();
        final PropInfo[] propInfos = new PropInfo[headSize];

        for (int i = 0; i < headSize; i++) {
            final Object header = headers.get(i);
            propInfos[i] = header == null ? null : beanInfo.getPropInfo(header.toString());

            if (propInfos[i] == null) {
                throw new IllegalArgumentException(
                        "CSV row " + rowNum + " is a " + ClassUtil.getCanonicalClassName(rowCls) + ", which has no property '" + header + "' (a CSV header)");
            }
        }

        return propInfos;
    }

    /**
     * Validates a CSV data row after the first one: it must be non-null and of the same kind as the first row
     * (the header row and the column extraction are derived from the first row). Bean rows are only checked for
     * {@code null} here ({@code expectedType} {@code Object}); their properties are checked per row class.
     *
     * @param <R> the type of the row
     * @param row the row
     * @param expectedType {@code Map}/{@code Collection}/{@code Object[]}, or {@code Object} for bean rows
     * @param rowNum the 1-based position of the row among the data rows
     * @return {@code row}
     * @throws IllegalArgumentException if {@code row} is {@code null} or not an instance of {@code expectedType}
     */
    private static <R> R checkCsvRowType(final R row, final Class<?> expectedType, final long rowNum) throws IllegalArgumentException {
        if (row == null) {
            throw new IllegalArgumentException("CSV row " + rowNum + " is null; null rows are not supported for CSV format");
        } else if (!expectedType.isInstance(row)) {
            throw new IllegalArgumentException("CSV row " + rowNum + " is a " + ClassUtil.getCanonicalClassName(row.getClass()) + ", but the first row is a "
                    + ClassUtil.getCanonicalClassName(expectedType) + "; all rows must be of the same kind");
        }

        return row;
    }

    /**
     * Validates that a {@code Collection}/{@code Object[]} CSV row has exactly one field per header, so that a
     * longer row is not silently truncated and a shorter one does not fail with a raw iterator/index exception.
     *
     * @param rowSize the number of fields in the row
     * @param headSize the number of headers
     * @param rowNum the 1-based position of the row among the data rows
     * @throws IllegalArgumentException if {@code rowSize != headSize}
     */
    private static void checkCsvRowSize(final int rowSize, final int headSize, final long rowNum) throws IllegalArgumentException {
        if (rowSize != headSize) {
            throw new IllegalArgumentException("CSV row " + rowNum + " has " + rowSize + " field(s), but there are " + headSize + " header(s)");
        }
    }

    @Override
    public long persistToJson(final File output) throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);
        return persistFile(output, this::persistToJson);
    }

    @Override
    public long persistToJson(final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);
        return persistBuffered(output, Objectory::createBufferedJsonWriter, this::persistToJson);
    }

    @Override
    public long persistToJson(final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        try {
            final boolean isBufferedWriter = output instanceof BufferedJsonWriter;
            final BufferedJsonWriter bw = isBufferedWriter ? (BufferedJsonWriter) output
                    : Objectory.createBufferedJsonWriter(InternalUtil.checkedOutput(output));

            final OutputBatch batch = new OutputBatch();
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                bw.write("[");

                while (iter.hasNext()) {
                    if (batch.count > 0) {
                        bw.write(SK._COMMA);
                    }

                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    // A nested value must be quoted as part of this array and must not flush a
                    // complete document after every structured element.
                    ParserUtil.writeJsonValue(bw, iter.next(), null);

                    batch.rowWritten(bw);
                }

                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write("]");
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                batch.finish(bw, !isBufferedWriter, primaryFailure);
            }

            return batch.count;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    // A failed flush may already have exposed data to the destination. Never repeat that
    // flush during cleanup. A mapper or traversal failure still leaves pending rows to flush.
    private static final class OutputBatch {
        private long count;
        private boolean flushFailed;

        void rowWritten(final BufferedWriter writer) throws IOException {
            if (++count % BATCH_SIZE_FOR_FLUSH == 0) {
                flushFailed = true;
                writer.flush();
                flushFailed = false;
            }
        }

        void finish(final BufferedWriter writer, final boolean recycle, final Throwable primaryFailure) throws IOException {
            if (!flushFailed) {
                try {
                    writer.flush();
                } catch (final Throwable flushFailure) {
                    if (primaryFailure == null) {
                        if (recycle) {
                            recycleAfterFailure(writer, flushFailure);
                        }

                        throw flushFailure;
                    }

                    addSuppressedIfDistinct(primaryFailure, flushFailure);
                }
            }

            if (recycle) {
                if (primaryFailure == null) {
                    Objectory.recycle(writer);
                } else {
                    recycleAfterFailure(writer, primaryFailure);
                }
            }
        }
    }

    private static void recycleAfterFailure(final BufferedWriter writer, final Throwable primaryFailure) {
        if (writer != null) {
            try {
                Objectory.recycle(writer);
            } catch (final Throwable recycleFailure) { // NOSONAR
                addSuppressedIfDistinct(primaryFailure, recycleFailure);
            }
        }
    }

    @Override
    public <U> Stream<Pair<T, U>> crossJoin(final Collection<? extends U> b) throws IllegalStateException, IllegalArgumentException {
        return crossJoin(b, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> crossJoin(final Collection<? extends U> b, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(function, cs.function);

        // The right side is replayable. A single match cursor per left row avoids a source and map pipeline for every row.
        return flatMapInEncounterOrder(left -> N.isEmpty(b) ? null : joinMatches(left, b, function));
    }

    /**
     * Returns the sequential view that {@link #sequential()} has created and cached on this parallel stream, or
     * {@code null} (always {@code null} for a sequential stream). The view reads the same source and shares this stream's
     * close handlers: it is the same stream switched to sequential mode.
     *
     * @return the cached sequential view, or {@code null}
     */
    AbstractStream<T> cachedSequentialView() {
        return null;
    }

    /**
     * Checks the (non-null) right-hand stream of a {@code *Join(Stream, ...)} call after the argument null checks: rejects a
     * self-join and an already-closed partner eagerly (even when {@code this} is empty), closing only {@code this} on
     * failure; the partner is left as it is, like any other argument-validation failure of a join. A parallel stream and
     * the view its {@code sequential()} returned are the same stream, in either order (review 2026-11-27): joining them
     * read the shared source twice (a partial result for an iterator source) and closed the shared handlers early.
     */
    private void checkJoinPartner(final Stream<?> b) {
        final AbstractStream<T> view = cachedSequentialView();

        if (b == this || (view != null && b == view) || (b instanceof AbstractStream<?> other && other.cachedSequentialView() == this)) {
            final IllegalArgumentException e = new IllegalArgumentException("Cannot join a stream with itself");
            closeAfterFailure(e);
            throw e;
        }

        try {
            b.assertNotClosed();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    // One worker builds the right index on demand. A right-side callback can close the join,
    // even from another thread, so run callbacks outside the lock and wake waiters on close.
    private static final class JoinIndex<V> implements LocalRunnable {
        private final boolean retryable;
        private Function<JoinIndex<V>, V> loader;
        private Thread owner;
        private boolean waiting;
        private Throwable failure;
        private volatile V value;
        private volatile boolean closed;

        static <V> JoinIndex<V> oneShot(final Function<JoinIndex<V>, V> loader) {
            return new JoinIndex<>(false, loader);
        }

        static <V> JoinIndex<V> repeatable(final Function<JoinIndex<V>, V> loader) {
            return new JoinIndex<>(true, loader);
        }

        private JoinIndex(final boolean retryable, final Function<JoinIndex<V>, V> loader) {
            this.retryable = retryable;
            this.loader = loader;
        }

        V get() {
            final V current = value;
            return current != null ? current : load();
        }

        V require() {
            final V current = get();
            if (current == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return current;
        }

        private V load() {
            final Function<JoinIndex<V>, V> task;
            synchronized (this) {
                while (owner != null && !closed) {
                    if (owner == Thread.currentThread()) {
                        throw new IllegalStateException("Recursive join index construction");
                    }
                    try {
                        waiting = true;
                        wait();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw toRuntimeException(e);
                    }
                }

                if (closed || value != null) {
                    return value;
                }
                if (failure != null) {
                    throw rethrowCachedFailure(failure);
                }

                owner = Thread.currentThread();
                task = loader;
            }

            final V loaded;
            try {
                loaded = task.apply(this);
            } catch (final Throwable e) {
                publish(null, e);
                throw e;
            }
            return publish(loaded, null);
        }

        private synchronized V publish(final V result, final Throwable error) {
            // Only a collection or a completed snapshot can be read again. A one-shot
            // right stream has already been closed, so preserve the actual failure.
            if (!closed && (error == null || !retryable)) {
                value = result;
                failure = error;
                loader = null;
            }
            owner = null;
            signalWaiters();
            return value;
        }

        // The unmatched tail must neither start a new snapshot nor reopen one that failed.
        synchronized V completed() {
            if (failure != null) {
                throw rethrowCachedFailure(failure);
            }
            return value;
        }

        @Override
        public synchronized void run() {
            closed = true;
            owner = null;
            value = null;
            loader = null;
            failure = null;
            signalWaiters();
        }

        private void signalWaiters() {
            if (waiting) {
                waiting = false;
                notifyAll();
            }
        }

        boolean hasNext(final Iterator<?> source) {
            return !closed && source.hasNext() && !closed;
        }

        void checkOpen() {
            if (closed) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
        }
    }

    // Preserve direct copies and exact-size overflow checks on arrays and generated finite series.
    // An ordinary iterator can keep yielding elements after close, including unbounded generators.
    private static <U> List<U> joinSnapshot(final Stream<? extends U> source, final JoinIndex<?> index) {
        if (source instanceof ArrayStream<?>
                || source instanceof IteratorStream<?> iter && (iter.elements instanceof DirectSelection || ObjIteratorEx.canCopyListForJoin(iter.elements))) {
            return (List<U>) source.toList();
        }

        return readJoinStream(source, input -> {
            final List<U> result = new ArrayList<>();
            while (index.hasNext(input)) {
                result.add(input.next());
            }
            return index.closed ? List.of() : result;
        });
    }

    private static <U, K> Map<K, List<U>> joinLists(final Iterator<? extends U> input, final Function<? super U, ? extends K> keyExtractor,
            final JoinIndex<?> index) {
        final Map<K, List<U>> groups = new HashMap<>();

        while (index.hasNext(input)) {
            final U row = input.next();
            if (index.closed) {
                break;
            }

            final K key = keyExtractor.apply(row);
            if (index.closed) {
                break;
            }

            // A unique key needs only one slot. Grow the list only on an actual duplicate.
            groups.computeIfAbsent(key, k -> new ArrayList<>(1)).add(row);
        }

        return groups;
    }

    private static <U, K> Map<K, U> mergeJoinRows(final Iterator<? extends U> input, final Function<? super U, ? extends K> keyExtractor,
            final BinaryOperator<U> mergeFunction, final JoinIndex<?> index) {
        final Map<K, U> groups = new HashMap<>();
        while (index.hasNext(input)) {
            final U row = input.next();
            if (index.closed) {
                break;
            }
            final K key = keyExtractor.apply(row);
            if (index.closed) {
                // keyExtractor may close the join stream; skip mergeFunction on duplicate keys.
                break;
            }
            Collectors.merge(groups, key, row, mergeFunction);
        }

        return groups;
    }

    // A right-side indexing failure takes priority over cleanup. This includes user keys,
    // collectors and right inputs whose iterator cannot be acquired.
    private static <U, R> R readJoinStream(final Stream<? extends U> source, final Function<Iterator<? extends U>, R> reader) {
        try {
            return reader.apply(source.iteratorForPipeline());
        } catch (final Throwable failure) {
            source.closeAfterFailure(failure);
            throw failure;
        } finally {
            source.close();
        }
    }

    // The current mapped iterator can outlive its parent after a partial read. Release its
    // reference to a potentially large match list on close as well as the main join index.
    private static final class JoinMatches<L, U, R> extends ObjIteratorEx<R> implements LocalRunnable {
        private final L left;
        private final BiFunction<? super L, ? super U, ? extends R> function;
        private volatile Iterator<? extends U> input;

        JoinMatches(final L left, final Collection<? extends U> values, final BiFunction<? super L, ? super U, ? extends R> function) {
            this.left = left;
            this.function = function;
            input = values.iterator();
        }

        @Override
        public boolean hasNext() {
            final Iterator<? extends U> current = input;
            return current != null && current.hasNext();
        }

        @Override
        public R next() {
            final Iterator<? extends U> current = input;
            if (current == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return function.apply(left, current.next());
        }

        @Override
        public void run() {
            input = null;
        }
    }

    private static <L, U, R> Stream<R> joinMatches(final L left, final Collection<? extends U> values,
            final BiFunction<? super L, ? super U, ? extends R> function) {
        final JoinMatches<L, U, R> matches = new JoinMatches<>(left, values, function);
        return new IteratorStream<>(matches, mergeCloseHandlers(matches, null));
    }

    private <U, K, R> Stream<R> joinByKey(final JoinIndex<Map<K, List<U>>> index, final Function<? super T, ? extends K> leftKeyExtractor,
            final BiFunction<? super T, ? super U, ? extends R> function, final boolean includeUnmatched) {
        return this.<R> flatMap(left -> {
            final Map<K, List<U>> groups = index.get();
            if (groups == null) {
                return null;
            }
            final List<U> values = groups.get(leftKeyExtractor.apply(left));
            if (N.isEmpty(values)) {
                return includeUnmatched ? Stream.of(function.apply(left, null)) : null;
            }
            return joinMatches(left, values, function);
        }).onClose(index);
    }

    private record CollectedGroups<K, D>(Map<K, D> groups, Supplier<D> empty) {
        D resolve(final K key) {
            final D value = groups.get(key);
            // A collector may finish a real group with null. Only an absent key needs a fresh fallback.
            return value != null || groups.containsKey(key) ? value : empty.get();
        }
    }

    private static <K, D> CollectedGroups<K, D> collectedGroups(final Map<K, D> groups, final Collector<?, ?, D> downstream, final JoinIndex<?> index) {
        index.checkOpen();
        final Supplier<Object> supplier = (Supplier<Object>) downstream.supplier();
        if (isIdentityFinish(downstream)) {
            return new CollectedGroups<>(groups, (Supplier<D>) supplier);
        }
        final Function<Object, D> finisher = (Function<Object, D>) downstream.finisher();
        return new CollectedGroups<>(groups, () -> finisher.apply(supplier.get()));
    }

    @Override
    public <U, R> Stream<R> crossJoin(final Stream<? extends U> b, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<List<U>> rows = JoinIndex.oneShot(state -> joinSnapshot(b, state));

        return this.<R> flatMapInEncounterOrder(left -> {
            final List<U> values = rows.get();
            return values == null ? null : joinMatches(left, values, function);
        }).onClose(rows).onClose(newCloseHandler(b));
    }

    /**
     * {@code flatMap} for the sequential-only {@code crossJoin} overloads. A parallel {@code flatMap} can change
     * encounter order, so on a parallel stream the flattening runs on the sequential view and this
     * stream's parallel settings are restored for the downstream stages, as {@code skipNulls} and {@code rateLimited} do.
     *
     * @param <R> the element type of the returned stream
     * @param mapper the per-element mapper
     * @return the flattened stream, in encounter order
     */
    private <R> Stream<R> flatMapInEncounterOrder(final Function<? super T, ? extends Stream<? extends R>> mapper) {
        if (isParallel()) {
            //noinspection resource
            return sequential().<R> flatMap(mapper).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return flatMap(mapper);
        }
    }

    @Override
    public <U, K> Stream<Pair<T, U>> innerJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        return innerJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> innerJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        return innerJoin(b, keyMapper, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> innerJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.repeatable(state -> joinLists(b.iterator(), rightKeyExtractor, state));

        return this.<U, K, R> joinByKey(index, leftKeyExtractor, function, false);
    }

    @Override
    public <K, R> Stream<R> innerJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final BiFunction<? super T, ? super T, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(function, cs.function);

        return innerJoin(b, keyMapper, keyMapper, function);
    }

    @Override
    public <U, K, R> Stream<R> innerJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.oneShot(state -> readJoinStream(b, input -> joinLists(input, rightKeyExtractor, state)));

        return this.<U, K, R> joinByKey(index, leftKeyExtractor, function, false).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> innerJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        return innerJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> innerJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        return flatMap(t -> Stream.of(b).filter(u -> predicate.test(t, u)).map(u -> function.apply(t, u)));
    }

    @Override
    public <U, K> Stream<Pair<T, U>> fullJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        return fullJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> fullJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        return fullJoin(b, keyMapper, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> fullJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);

        return keyedOuterJoin(joinRows(b), () -> Stream.of(b), leftKeyExtractor, rightKeyExtractor, function, true);
    }

    @Override
    public <K, R> Stream<R> fullJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final BiFunction<? super T, ? super T, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(function, cs.function);

        return fullJoin(b, keyMapper, keyMapper, function);
    }

    @Override
    public <U, K, R> Stream<R> fullJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        //noinspection resource
        return this.<U, K, R> keyedOuterJoin(joinRows(b), b::sequential, leftKeyExtractor, rightKeyExtractor, function, true).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> fullJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        return fullJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> fullJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        return predicateOuterJoin(b, predicate, function, true);
    }

    @Override
    public <U, K> Stream<Pair<T, U>> leftJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        return leftJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> leftJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        return leftJoin(b, keyMapper, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> leftJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.repeatable(state -> joinLists(b.iterator(), rightKeyExtractor, state));

        return this.<U, K, R> joinByKey(index, leftKeyExtractor, function, true);
    }

    @Override
    public <K, R> Stream<R> leftJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final BiFunction<? super T, ? super T, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(function, cs.function);

        return leftJoin(b, keyMapper, keyMapper, function);
    }

    @Override
    public <U, K, R> Stream<R> leftJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.oneShot(state -> readJoinStream(b, input -> joinLists(input, rightKeyExtractor, state)));

        return this.<U, K, R> joinByKey(index, leftKeyExtractor, function, true).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> leftJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        return leftJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> leftJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        return flatMap(t -> Stream.of(b)
                .filter(u -> predicate.test(t, u))
                .map(u -> (R) function.apply(t, u))
                .appendIfEmpty(() -> Stream.of(t).map(tt -> function.apply(t, null))));
    }

    @Override
    public <U, K> Stream<Pair<T, U>> rightJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        return rightJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> rightJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        return rightJoin(b, keyMapper, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> rightJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);

        return keyedOuterJoin(joinRows(b), () -> Stream.of(b), leftKeyExtractor, rightKeyExtractor, function, false);
    }

    @Override
    public <K, R> Stream<R> rightJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final BiFunction<? super T, ? super T, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(function, cs.function);

        return rightJoin(b, keyMapper, keyMapper, function);
    }

    @Override
    public <U, K, R> Stream<R> rightJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        //noinspection resource
        return this.<U, K, R> keyedOuterJoin(joinRows(b), b::sequential, leftKeyExtractor, rightKeyExtractor, function, false).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> rightJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        return rightJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> rightJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        return predicateOuterJoin(b, predicate, function, false);
    }

    @Override
    public <U, K> Stream<Pair<T, List<U>>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        return groupJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, List<T>>> groupJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        return groupJoin(b, keyMapper, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super List<U>, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.repeatable(state -> joinLists(b.iterator(), rightKeyExtractor, state));

        return this.<R> map(t -> function.apply(t, Objects.requireNonNullElseGet(index.require().get(leftKeyExtractor.apply(t)), Suppliers.ofList())))
                .onClose(index);
    }

    @Override
    public <K, R> Stream<R> groupJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final BiFunction<? super T, ? super List<T>, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(function, cs.function);

        return groupJoin(b, keyMapper, keyMapper, function);
    }

    @Override
    public <U, K, R> Stream<R> groupJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BiFunction<? super T, ? super List<U>, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<Map<K, List<U>>> index = JoinIndex.oneShot(state -> readJoinStream(b, input -> joinLists(input, rightKeyExtractor, state)));

        return this.<R> map(t -> function.apply(t, Objects.requireNonNullElseGet(index.require().get(leftKeyExtractor.apply(t)), Suppliers.ofList())))
                .onClose(index)
                .onClose(newCloseHandler(b));
    }

    @Override
    public <U, K> Stream<Pair<T, U>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BinaryOperator<U> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        return groupJoin(b, leftKeyExtractor, rightKeyExtractor, mergeFunction, Fn.pair());
    }

    @Override
    public <U, K, R> Stream<R> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BinaryOperator<U> mergeFunction,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(function, cs.function);

        final JoinIndex<Map<K, U>> index = JoinIndex.repeatable(state -> mergeJoinRows(b.iterator(), rightKeyExtractor, mergeFunction, state));

        return this.<R> map(t -> function.apply(t, index.require().get(leftKeyExtractor.apply(t)))).onClose(index);
    }

    @Override
    public <U, K, R> Stream<R> groupJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BinaryOperator<U> mergeFunction,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<Map<K, U>> index = JoinIndex
                .oneShot(state -> readJoinStream(b, input -> mergeJoinRows(input, rightKeyExtractor, mergeFunction, state)));

        return this.<R> map(t -> function.apply(t, index.require().get(leftKeyExtractor.apply(t)))).onClose(index).onClose(newCloseHandler(b));
    }

    @Override
    public <U, K, D> Stream<Pair<T, D>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final Collector<? super U, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        return groupJoin(b, leftKeyExtractor, rightKeyExtractor, downstream, Fn.pair());
    }

    @Override
    public <U, K, D, R> Stream<R> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final Collector<? super U, ?, D> downstream,
            final BiFunction<? super T, ? super D, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(function, cs.function);

        final JoinIndex<CollectedGroups<K, D>> index = JoinIndex
                .repeatable(state -> collectedGroups(groupRightSide(b.iterator(), rightKeyExtractor, downstream, state), downstream, state));

        return this.<R> map(t -> function.apply(t, index.require().resolve(leftKeyExtractor.apply(t)))).onClose(index);
    }

    @Override
    public <K, D> Stream<Pair<T, D>> groupJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, ?, D> downstream) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

        return groupJoin(b, keyMapper, keyMapper, downstream);
    }

    @Override
    public <K, D, R> Stream<R> groupJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper,
            final Collector<? super T, ?, D> downstream, final BiFunction<? super T, ? super D, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

        return groupJoin(b, keyMapper, keyMapper, downstream, function);
    }

    @Override
    public <U, K, D, R> Stream<R> groupJoin(final Stream<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final Collector<? super U, ?, D> downstream,
            final BiFunction<? super T, ? super D, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        final JoinIndex<CollectedGroups<K, D>> index = JoinIndex
                .oneShot(state -> collectedGroups(readJoinStream(b, input -> groupRightSide(input, rightKeyExtractor, downstream, state)), downstream, state));

        return this.<R> map(t -> function.apply(t, index.require().resolve(leftKeyExtractor.apply(t)))).onClose(index).onClose(newCloseHandler(b));
    }

    // Match positions, since two occurrences of the same object (including null) are separate right rows.
    // Retaining the rows preserves live entries returned by a collection iterator.
    private static final class OuterJoinRows<U> {
        private static final VarHandle WORD = MethodHandles.arrayElementVarHandle(long[].class);

        final List<U> values;
        private final long[] matched;

        OuterJoinRows(final List<U> values) {
            this.values = values instanceof RandomAccess ? values : new ArrayList<>(values);
            matched = new long[Math.ceilDiv(this.values.size(), Long.SIZE)];
        }

        <T, R> Stream<R> matches(final T left, final IntStream positions, final BiFunction<? super T, ? super U, ? extends R> function) {
            return positions.mapToObj(i -> {
                // Parallel workers may mark different rows in the same word. Bits never clear,
                // so repeated matches can skip the atomic update once the bit is visible.
                final int word = i / Long.SIZE;
                final long bit = 1L << (i % Long.SIZE);
                if (((long) WORD.getOpaque(matched, word) & bit) == 0) {
                    WORD.getAndBitwiseOrRelease(matched, word, bit);
                }

                return function.apply(left, values.get(i));
            });
        }

        <T, R> Stream<R> unmatched(final BiFunction<? super T, ? super U, ? extends R> function) {
            return IntStream.range(0, values.size())
                    .filter(i -> ((long) WORD.getAcquire(matched, i / Long.SIZE) & (1L << (i % Long.SIZE))) == 0)
                    .mapToObj(i -> function.apply(null, values.get(i)));
        }
    }

    private static <U> JoinIndex<OuterJoinRows<U>> joinRows(final Stream<? extends U> source) {
        return JoinIndex.oneShot(state -> new OuterJoinRows<>(joinSnapshot(source, state)));
    }

    private static final int MAX_EAGER_JOIN_ROWS = 1 << 20;
    private static final int MAX_INITIAL_JOIN_ROWS = 8192;
    private static final int JOIN_ROW_GROWTH = 16;

    private static int initialJoinCapacity(final int estimate) {
        if (estimate <= MAX_EAGER_JOIN_ROWS) {
            return estimate;
        }

        // Work back from the estimate so a full snapshot reaches it in one final growth.
        // Otherwise a size just past a growth boundary can force another array copy.
        int initial = estimate;
        do {
            initial = Math.ceilDiv(initial, JOIN_ROW_GROWTH);
        } while (initial > MAX_INITIAL_JOIN_ROWS);
        return initial;
    }

    private static <U> JoinIndex<OuterJoinRows<U>> joinRows(final Collection<? extends U> source) {
        return JoinIndex.repeatable(state -> {
            // Preserve live EnumMap and IdentityHashMap entries. Calling source.toArray()
            // can produce detached copies whose setValue would no longer write through.
            final int estimate = Stream.checkedListSize(source.size());
            if (state.closed) {
                return null;
            }

            final Iterator<? extends U> input = source.iterator();
            if (!state.hasNext(input)) {
                return state.closed ? null : new OuterJoinRows<>(List.of());
            }

            // A virtual collection can report billions of rows before its first read fails.
            // Reserve space only after that read succeeds and grow large estimates in stages.
            final U first = input.next();
            if (state.closed) {
                return null;
            }

            int capacity = initialJoinCapacity(estimate);
            final ArrayList<U> values = new ArrayList<>(capacity);
            values.add(first);
            while (state.hasNext(input)) {
                final U value = input.next();
                if (capacity < estimate && values.size() == capacity) {
                    if (state.closed) {
                        return null;
                    }

                    // Base each reservation on rows already received, even if the size hint is stale.
                    capacity = (int) Math.min(estimate, (long) capacity * JOIN_ROW_GROWTH);
                    values.ensureCapacity(capacity);
                }
                values.add(value);
            }
            return state.closed ? null : new OuterJoinRows<>(values);
        });
    }

    private <U, K, R> Stream<R> keyedOuterJoin(final JoinIndex<OuterJoinRows<U>> rows, final Supplier<? extends Stream<? extends U>> rightInput,
            final Function<? super T, ? extends K> leftKeyExtractor, final Function<? super U, ? extends K> rightKeyExtractor,
            final BiFunction<? super T, ? super U, ? extends R> function, final boolean full) {
        // Keep the completed snapshot available if extracting the keys fails. Taking the snapshot
        // can itself have consumed and closed a one-shot stream.
        final JoinIndex<Map<K, IntList>> index = JoinIndex.repeatable(state -> {
            final OuterJoinRows<U> input = rows.get();
            if (input == null) {
                return null;
            }
            final List<U> values = input.values;
            final Map<K, IntList> positions = new HashMap<>();

            for (int i = 0, size = values.size(); i < size && !state.closed; i++) {
                final K key = rightKeyExtractor.apply(values.get(i));
                if (state.closed) {
                    break;
                }
                positions.computeIfAbsent(key, k -> new IntList(1)).add(i);
            }

            return positions;
        });

        final Stream<R> joined = flatMap(left -> {
            final Map<K, IntList> lookup = index.get();
            final OuterJoinRows<U> current = rows.value;
            if (lookup == null || current == null) {
                return null;
            }
            final IntList positions = lookup.get(leftKeyExtractor.apply(left));

            if (positions == null) {
                return full ? Stream.of(function.apply(left, null)) : null;
            }

            return current.matches(left, positions.stream(), function);
        });

        return appendUnmatched(joined, rows, rightInput, function).onClose(index).onClose(rows);
    }

    private <U, R> Stream<R> predicateOuterJoin(final Collection<? extends U> right, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function, final boolean full) {
        final JoinIndex<OuterJoinRows<U>> rows = joinRows(right);
        final Stream<R> joined = flatMap(left -> {
            final OuterJoinRows<U> input = rows.get();
            if (input == null) {
                return null;
            }
            final IntStream positions = IntStream.range(0, input.values.size()).filter(i -> predicate.test(left, input.values.get(i)));
            final Stream<R> matches = input.matches(left, positions, function);
            return full ? matches.appendIfEmpty(() -> Stream.of(left).map(t -> function.apply(t, null))) : matches;
        });

        return this.<U, R> appendUnmatched(joined, rows, () -> Stream.of(right), function).onClose(rows);
    }

    private <U, R> Stream<R> appendUnmatched(final Stream<R> joined, final JoinIndex<OuterJoinRows<U>> rows,
            final Supplier<? extends Stream<? extends U>> rightInput, final BiFunction<? super T, ? super U, ? extends R> function) {
        return joined.append(deferTail(() -> {
            final OuterJoinRows<U> current = rows.completed();
            if (rows.closed) {
                return Stream.empty();
            }
            // With no left rows, stream the right side on demand, including unbounded inputs.
            return current == null ? rightInput.get().map(u -> function.apply(null, u)) : current.unmatched(function);
        }));
    }

    /**
     * Returns a stream whose elements are those of the stream built by {@code supplier}, built on first traversal.
     * Used for the tails that {@code fullJoin}/{@code rightJoin} (both the {@code Collection} and the {@code Stream}
     * overloads) and {@code joinByRange(.., mapperForUnJoinedElements)} append after the joined elements.
     *
     * <p>Closing this stream never invokes {@code supplier} (as {@link Stream#defer(Supplier)} does not either): the
     * tail suppliers have side effects (they drain the right-hand source, or call the user's unjoined-elements mapper),
     * so closing the join result early, {@code limit(0)}, or a failure of the left stream must not run them - that
     * drained {@code b} for nothing and let a secondary failure replace the real one. The stream built by a traversal is
     * closed with this stream (a mapper-supplied stream may carry close handlers). A tail that is still being built
     * when this stream is closed - a buffered reader racing a short-circuiting terminal - is closed by the thread
     * that built it as soon as it is returned, and contributes no elements. Sources such as {@code b} keep their own
     * close handlers on the join result, so they are closed exactly once either way.
     *
     * @param <R> the element type
     * @param supplier builds the tail stream; may return {@code null} for an empty tail
     * @return a lazily built stream that closes the built stream, if any, when closed
     */
    static <R> Stream<R> deferTail(final Supplier<? extends Stream<? extends R>> supplier) {
        // A buffered reader can still be creating the tail when a short-circuiting terminal closes the join.
        // Closing seals the holder, so a tail returned afterwards is closed by its producer instead of leaked.
        final MappedStreamHolder built = new MappedStreamHolder();

        return Stream.<R> of(ObjIteratorEx.<R> defer(() -> {
            final Stream<? extends R> s = supplier.get();

            return s == null || !built.adoptOrClose(s) ? ObjIteratorEx.<R> empty() : s.iteratorEx();
        })).onClose(built::close);
    }

    /**
     * Groups the right side of a {@code groupJoin} by key. Like {@code groupTo}, this accepts a {@code null} key:
     * every {@code groupJoin} overload documents that keys use ordinary map equality, so a
     * {@code null} right key must match a {@code null} left key (as it does in {@code innerJoin}/{@code leftJoin}).
     *
     * @param <U> the right element type
     * @param <K> the key type
     * @param <D> the downstream result type
     * @param iterator the right-side elements
     * @param keyExtractor extracts the join key of a right element; may return {@code null}
     * @param downstream reduces the right elements sharing a key
     * @return a {@code HashMap} from key to the reduced right elements
     */
    static <U, K, D> Map<K, D> groupRightSide(final Iterator<? extends U> iterator, final Function<? super U, ? extends K> keyExtractor,
            final Collector<? super U, ?, D> downstream) {
        return groupRightSide(iterator, keyExtractor, downstream, null);
    }

    @SuppressWarnings("unchecked")
    private static <U, K, D> Map<K, D> groupRightSide(final Iterator<? extends U> iterator, final Function<? super U, ? extends K> keyExtractor,
            final Collector<? super U, ?, D> downstream, final JoinIndex<?> index) {
        final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
        final BiConsumer<Object, ? super U> downstreamAccumulator = (BiConsumer<Object, ? super U>) downstream.accumulator();
        final Map<K, Object> result = new HashMap<>();
        K key = null;
        Object container = null;
        U next = null;

        while (index == null ? iterator.hasNext() : index.hasNext(iterator)) {
            next = iterator.next();
            if (index != null) {
                index.checkOpen();
            }
            key = keyExtractor.apply(next);
            if (index != null) {
                // keyExtractor may close the join stream; stop before invoking downstream callbacks.
                index.checkOpen();
            }

            if ((container = result.get(key)) == null) {
                container = downstreamSupplier.get();
                if (index != null) {
                    index.checkOpen();
                }
                result.put(key, container);
            }

            downstreamAccumulator.accept(container, next);
        }

        if (index != null) {
            index.checkOpen();
        }

        if (!isIdentityFinish(downstream)) {
            final Function<Object, Object> downstreamFinisher = (Function<Object, Object>) downstream.finisher();

            if (index == null) {
                result.replaceAll((k, v) -> downstreamFinisher.apply(v));
            } else {
                // Check cancellation before each finisher call and after the pass so closing in a
                // finisher or on another thread stops remaining groups and skips collectedGroups().
                for (final Entry<K, Object> entry : result.entrySet()) {
                    index.checkOpen();
                    entry.setValue(downstreamFinisher.apply(entry.getValue()));
                }
                index.checkOpen();
            }
        }

        return (Map<K, D>) result;
    }

    @Override
    public <U> Stream<Pair<T, List<U>>> joinByRange(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Iterator 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);

        return joinByRange(b, predicate, Collectors.<U> toList(), Fn.pair());
    }

    @Override
    public <U, R> Stream<Pair<T, R>> joinByRange(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate,
            final Collector<? super U, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return joinByRange(b, predicate, collector, Fn.pair());
    }

    @Override
    public <U, D, R> Stream<R> joinByRange(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate, final Collector<? super U, ?, D> collector,
            final BiFunction<? super T, ? super D, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Iterator 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(function, cs.function);

        return joinRanges(b, predicate, collector, function, null);
    }

    @Override
    public <U, D, R> Stream<R> joinByRange(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate, final Collector<? super U, ?, D> collector,
            final BiFunction<? super T, ? super D, ? extends R> function, final Function<Iterator<U>, Stream<R>> mapperForUnJoinedElements)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Iterator 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(function, cs.function);
        checkArgNotNull(mapperForUnJoinedElements, cs.mapperForUnJoinedElements);

        return joinRanges(b, predicate, collector, function, mapperForUnJoinedElements);
    }

    private abstract static class RangeJoin<T, R> extends ObjIteratorEx<R> implements MappingCursor {
        private final RangeJoin<?, ?> previous;
        private RangeJoin<?, ?> successor;
        private final ObjIteratorEx<T> left;
        private final ArrayStream<T> array;
        private int cursor;
        boolean reading;

        RangeJoin(final Stream<T> source) {
            source.assertNotClosed();
            if (source instanceof ArrayStream<T> rows) {
                array = rows;
                cursor = rows.fromIndex;
                left = null;
                previous = null;
            } else {
                array = null;
                left = source instanceof IteratorStream<T> stream ? stream.elements : source.iteratorEx();
                previous = IteratorStream.transformInput(left) instanceof RangeJoin<?, ?> join ? join : null;
            }
        }

        @Override
        public final ObjIteratorEx<?> selectedInput() {
            // Expose the upstream link so circular defer/appendIfEmpty detection and stopped-probe
            // fallbacks traverse through joinByRange just as they do through IteratorStream.Transform.
            if (array != null) {
                return cursor < array.toIndex ? ObjIteratorEx.of(array.elements, cursor, array.toIndex) : ObjIteratorEx.empty();
            }
            return left;
        }

        @Override
        final Iterator<?> inputForTailCount() {
            // Let takeLast().count() observe same-thread and concurrent close between range-join rows.
            return this;
        }

        abstract R apply(T value);

        @Override
        public final boolean hasNext() {
            checkSelection(reading);
            if (previous != null) {
                RangeJoin<?, ?> first = previous;
                while (first.previous != null) {
                    checkSelection(first.reading);
                    first = first.previous;
                }
                return first.hasNext();
            }
            if (array != null) {
                return cursor < array.toIndex;
            }

            reading = true;
            try {
                return isLazyInput(left) ? MappingCursor.hasNextThroughMaps(left) : left.hasNext();
            } finally {
                reading = false;
            }
        }

        @Override
        public final R next() {
            checkSelection(reading);
            if (previous != null) {
                return nextLinked();
            }
            if (array != null) {
                if (cursor >= array.toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return apply(array.elements[cursor++]);
            }

            final T value;
            reading = true;
            try {
                value = left.next();
            } finally {
                reading = false;
            }
            return apply(value);
        }

        // Traverse consecutive joins without nesting a Java call for every stage. Each
        // pending join owns its left row until its collector completes. Clear the link
        // before the finisher so it can read this join again, even through an earlier alias.
        private R nextLinked() {
            RangeJoin<?, ?> pending = null;
            try {
                RangeJoin<?, ?> first = this;
                while (first.previous != null) {
                    checkSelection(first.reading);
                    first.reading = true;
                    first.successor = pending;
                    pending = first;
                    first = first.previous;
                }

                Object value = first.next();
                while (pending != null) {
                    final RangeJoin<?, ?> current = pending;
                    pending = current.successor;
                    current.successor = null;
                    try {
                        value = current.applyEarlierResult(value);
                    } finally {
                        current.reading = false;
                    }
                }
                return (R) value;
            } finally {
                while (pending != null) {
                    final RangeJoin<?, ?> current = pending;
                    pending = current.successor;
                    current.successor = null;
                    current.reading = false;
                }
            }
        }

        private R applyEarlierResult(final Object value) {
            return apply(IteratorStream.transformValue(left, value));
        }

        // Preserve ArrayStream.map preallocation. A finisher may read another row,
        // so the initial capacity is only an upper bound.
        @Override
        public final <A> A[] toArray(final A[] a) {
            checkSelection(reading);
            if (array == null) {
                return super.toArray(a);
            }

            N.requireNonNull(a, cs.a);
            final A[] result = arrayTarget(a, array.toIndex - cursor);
            final Object[] buffer = result;
            int size = 0;
            while (cursor < array.toIndex) {
                buffer[size++] = apply(array.elements[cursor++]);
            }
            return ArrayStream.finishToArray(a, result, size);
        }

        @Override
        public final List<R> toList() {
            checkSelection(reading);
            if (array == null) {
                return super.toList();
            }

            final List<R> result = new ArrayList<>(array.toIndex - cursor);
            while (cursor < array.toIndex) {
                result.add(apply(array.elements[cursor++]));
            }
            return result;
        }
    }

    private <U, D, R> Stream<R> joinRanges(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate, final Collector<? super U, ?, D> collector,
            final BiFunction<? super T, ? super D, ? extends R> function, final Function<Iterator<U>, Stream<R>> mapperForUnJoinedElements) {
        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super U> accumulator;
        final Function<Object, D> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super U>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, D>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final GroupScan<Iterator<U>> scan = new GroupScan<>(this, b);
        final class RangeMapper extends RangeJoin<T, R> {
            private U next;
            private boolean pending;

            RangeMapper(final Stream<T> source) {
                super(source);
            }

            @Override
            R apply(final T t) {
                return function.apply(t, collectMatches(t));
            }

            private D collectMatches(final T t) {
                final Object container;
                reading = true;
                try {
                    container = supplier.get();

                    int groupSize = 0;
                    while (pending || (groupSize == 0 ? scan.hasNext() : scan.hasNextInGroup(groupSize))) {
                        if (!pending) {
                            next = scan.input().next();
                            pending = true;
                        }

                        if (!predicate.test(t, next)) {
                            break;
                        }

                        // A failed test or accumulation keeps the lookahead for a retry. Once accepted, release it
                        // before the next source read so a failed read cannot make the next range include it again.
                        accumulator.accept(container, next);
                        groupSize++;
                        pending = false;
                        next = null;
                    }
                } finally {
                    reading = false;
                }

                return identityFinish ? (D) container : finisher.apply(container);
            }

            Stream<R> tail() {
                if (pending) {
                    return mapperForUnJoinedElements.apply(Iterators.concat(ObjIterator.of(next), scan.input()));
                }

                // With an empty left side the right iterator is untouched. Otherwise its end may already be known.
                return scan.hasNext() ? mapperForUnJoinedElements.apply(scan.input()) : Stream.empty();
            }
        }

        final boolean parallel = isParallel();
        final Stream<T> source = parallel ? sequential() : this;
        final RangeMapper mapper = new RangeMapper(source);
        Stream<R> joined = source.newStream(mapper);

        if (mapperForUnJoinedElements != null) {
            joined = joined.append(deferTail(mapper::tail));
        }

        return parallel ? joined.parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads()) : joined;
    }

    @Override
    public <U> Stream<Pair<T, List<U>>> joinByRange(final Stream<U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Stream 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkJoinPartner(b);

        try {
            return joinByRange(b.iteratorForPipeline(), predicate).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail before the joined stream owns the right-hand close handler.
            closeAfterFailure(e);
            closeOpenedSource(b, e);
            throw e;
        }
    }

    @Override
    public <U, R> Stream<Pair<T, R>> joinByRange(final Stream<U> b, final BiPredicate<? super T, ? super U> predicate,
            final Collector<? super U, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return joinByRange(b, predicate, collector, Fn.pair());
    }

    @Override
    public <U, D, R> Stream<R> joinByRange(final Stream<U> b, final BiPredicate<? super T, ? super U> predicate, final Collector<? super U, ?, D> collector,
            final BiFunction<? super T, ? super D, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Stream 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        try {
            return ((Stream<R>) joinByRange(b.iteratorForPipeline(), predicate, collector, function)).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail before the joined stream owns the right-hand close handler.
            closeAfterFailure(e);
            closeOpenedSource(b, e);
            throw e;
        }
    }

    @Override
    public <U, D, R> Stream<R> joinByRange(final Stream<U> b, final BiPredicate<? super T, ? super U> predicate, final Collector<? super U, ?, D> collector,
            final BiFunction<? super T, ? super D, ? extends R> function, final Function<Iterator<U>, Stream<R>> mapperForUnJoinedElements)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Stream 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);
        checkArgNotNull(function, cs.function);
        checkArgNotNull(mapperForUnJoinedElements, cs.mapperForUnJoinedElements);
        checkJoinPartner(b);

        try {
            // The callback can retain the remaining right-hand iterator, so this acquisition is public.
            return joinByRange(b.iteratorEx(), predicate, collector, function, mapperForUnJoinedElements).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail after acquiring b.iteratorEx() before the joined stream owns the right-hand close handler.
            closeAfterFailure(e);
            closeOpenedSource(b, e);
            throw e;
        }
    }

}
