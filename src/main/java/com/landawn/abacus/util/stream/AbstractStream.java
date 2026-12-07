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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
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
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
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

        final long skip = step - 1;
        final ObjIteratorEx<T> iter = iteratorEx();

        // deep review 2026-11-30 (round 10, P12): a named local class (formerly anonymous), so that an in-memory upstream
        // gets the subclass below with a terminal count, and any other upstream exactly this class, as before.
        class StepIterator extends ObjIteratorEx<T> {
            // Same shape as Seq.step: the gap is skipped on the way *in* to the next element, not on the way out of
            // the previous one. Skipping eagerly inside next() made step(n).first() pull n source elements (visible
            // through an upstream peek/onEach, wasteful for resource-backed or generated sources, and able to throw
            // for a gap element that is never needed).
            long remainingGap = 0;
            private final long[] gapLeft = new long[1];
            // deep review 2026-11-30 (round 7, step): see skipGap(); looked up once, it is too slow for the per-gap path.
            private final boolean resumableUpstream = ObjIteratorEx.skipKind(iter) != ObjIteratorEx.SKIP_BY_OWN_ADVANCE;

            @Override
            public boolean hasNext() {
                if (remainingGap != 0 && !skipGap()) {
                    return false;
                }

                return iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (remainingGap != 0 && !skipGap()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = iter.next();
                remainingGap = skip;
                return next;
            }

            // deep review 2026-11-30 (round 7, step): as Seq.step, a call retried after a source failure inside the gap
            // skips the unfinished rest of it. (Formerly the gap was dropped before a non-atomic advance: the retried call
            // skipped nothing more, and every later element came from a shifted stride.) The gap is still skipped by ONE
            // call into the upstream, which reads exactly what its own advance(n) reads and reports how much of the gap
            // is left: a failure-atomic upstream advances in bulk, a plain iterator counts its skipped elements in its
            // wrapper's own loop, map/filter/... keep their next() loop, now counted. An upstream with an advance(n) of
            // its own and no resumable one (split, sliding, cycled, the array-backed mapFirst, Dataset/Sheet/Seq.stream()
            // iterators, ... - see ObjIteratorEx.skipKind) is skipped by that advance exactly as before: one call per gap,
            // a failure drops the gap unless the upstream is failure-atomic. The "is there a gap" test stays here, in the
            // per-element path. gapLeft is written and read only after a failure: a write and read-back on every gap
            // measured ~25% slower for step(2) over an in-memory source in a JVM running only that.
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
                        remainingGap = 0; // a failing non-atomic advance leaves an unknown position: the gap counts as skipped
                    }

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

                    if (AbstractStream.this.isClosed() || !iter.hasNext()) {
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
        }

        // deep review 2026-11-30 (round 10, P12): a terminal count is computed from the upstream's own terminal count, as
        // Seq.step(n).count() does: (remaining - pending gap - 1) / step + 1. The inherited count() took every selected
        // element through next() and skipped every gap through the upstream. Only for an in-memory upstream (a
        // BufferedIterator: an array or a collection) that is failure-atomic (an array: its count() is size arithmetic and
        // runs no callback). Any other upstream is walked as before, by StepIterator itself: its own count() may skip
        // callbacks that the walk runs (a JDK stream's count() skips its peek()). The choice is made here, once: with the
        // override (and a test) in StepIterator itself, step(64).count() over a plain iterator measured up to 3x slower in a
        // JVM running many stream shapes. Only a terminal count, as in skipLast/takeLast: a caller holding the iterator can
        // resume after a failure, so its ordinary count() still goes through hasNext()/next().
        final class InMemoryStepIterator extends StepIterator {
            @Override
            long countForTerminal() {
                if (remainingGap < 0) { // round 21: the stream has ended inside a long gap (see skipLongGap())
                    return 0;
                }

                if (!iter.supportsFailureAtomicAdvance()) {
                    return super.countForTerminal();
                }

                long len = iter.countForTerminal();

                if (remainingGap > 0) {
                    len = len > remainingGap ? len - remainingGap : 0;
                    remainingGap = 0;
                }

                return len == 0 ? 0 : (len - 1) / step + 1;
            }
        }

        final Iterator<T> iterator = iter instanceof ObjIteratorEx.BufferedIterator ? new InMemoryStepIterator() : new StepIterator();

        return newStream(iterator, isSorted(), comparator());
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

    @Override
    public CharStream flatmapToChar(final Function<? super T, ? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMapToChar(t -> CharStream.of(mapper.apply(t)));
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

        return flatMapToByte(t -> ByteStream.of(mapper.apply(t)));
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

        return flatMapToShort(t -> ShortStream.of(mapper.apply(t)));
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

        return flatMapToInt(t -> IntStream.of(mapper.apply(t)));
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

        return flatMapToLong(t -> LongStream.of(mapper.apply(t)));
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

        return flatMapToFloat(t -> FloatStream.of(mapper.apply(t)));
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

        return flatMapToDouble(t -> DoubleStream.of(mapper.apply(t)));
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
            // A FIFO buffer read through a cursor: an ArrayList (not ArrayDeque) so that a mapper emitting a null element
            // does not throw NPE, matching the parallel path above (SpinedBuffer permits null) and JDK Stream.mapMulti,
            // and not a LinkedList, which allocated a node for every emitted element. The pending elements are
            // buffer[cursor, size); a delivered slot is cleared at once, and the drained buffer is reset before the
            // next source element is mapped. As in the primitive mapMulti operations, a mapper that throws exposes none
            // of the elements it emitted in that call, an exceptionally large expansion is not kept for the rest of
            // the pipeline, and closing the stream releases the buffer.
            @SuppressWarnings("resource")
            final ObjIteratorEx<T> iter = iteratorEx();

            final ObjIteratorEx<R> mappedIter = new ObjIteratorEx<>() { //NOSONAR
                // Set by closeResource() so this iterator stops after the stream is closed.
                // Deliberately a plain field (no per-element atomic/volatile access): a close() from another thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G12: also set by closeResource(). Volatile, and read only where fillBuffer() goes on
                // scanning after a mapper call that emitted nothing: that loop never leaves this iterator, so the producer
                // thread of a buffered() pipeline might never see the plain flag set by the closing (consumer) thread.
                private volatile boolean closeRequested = false;
                // One list for the pipeline's lifetime, so the consumer stays a direct method reference; releasing a
                // large expansion trims the list's capacity instead of replacing it.
                private final ArrayList<R> buffer = new ArrayList<>();
                private final Consumer<R> consumer = buffer::add;
                private int cursor = 0;

                private void fillBuffer() {
                    resetBuffer();

                    // deep review 2026-11-30 G12: closed is re-checked after iter.hasNext() and after iter.next(): an upstream
                    // callback may close this stream there, and then no further element is read and the mapper is not called
                    // (as IteratorStream.flatmap stops after its source's hasNext()).
                    while (!closed && iter.hasNext() && !closed) {
                        try {
                            final T element = iter.next();

                            if (closed) {
                                break;
                            }

                            // Complete the mapper before exposing any of its output, as flatMap did.
                            mapper.accept(element, consumer);
                        } catch (final Throwable e) { // NOSONAR: precise rethrow also cleans up a sneaky checked exception from the mapper.
                            resetBuffer(); // A failed mapper must not expose its partially emitted elements on retry.
                            throw e;
                        }

                        if (!buffer.isEmpty()) {
                            break;
                        }

                        if (closeRequested) {
                            closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                            break;
                        }
                    }
                }

                @Override
                public boolean hasNext() {
                    if (!closed && cursor >= buffer.size()) {
                        fillBuffer();
                    }

                    if (closed) {
                        clearBuffer();
                        return false;
                    }

                    return cursor < buffer.size();
                }

                @Override
                public R next() throws NoSuchElementException {
                    if ((closed || cursor >= buffer.size()) && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    try {
                        return buffer.set(cursor++, null);
                    } catch (final IndexOutOfBoundsException e) {
                        // code review 2026-11-30: closeResource() on another thread (the consumer of a buffered() pipeline)
                        // cleared the buffer between the check above and this read. Report the end, as the primitive
                        // mapMulti iterators do, instead of the list's IndexOutOfBoundsException.
                        if (closeRequested) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        throw e;
                    }
                }

                private void resetBuffer() {
                    // Reuse ordinary fan-out buffers without retaining an exceptional large expansion for the whole pipeline.
                    if (!buffer.isEmpty()) {
                        final boolean large = buffer.size() > MAX_BUFFERED_SIZE;
                        buffer.clear();

                        if (large) {
                            buffer.trimToSize();
                        }
                    }

                    cursor = 0;
                }

                private void clearBuffer() {
                    buffer.clear();
                    buffer.trimToSize();
                    cursor = 0;
                }

                @Override
                public void closeResource() {
                    closeRequested = true;
                    closed = true;
                    // deep review 2026-11-30 G12: release the undelivered elements at once (the owner's
                    // UtilStreamPerformanceFixes20261007Test pins that), but only with clear(): no trimToSize() and no
                    // cursor reset here. The close may come from the consumer of a buffered() pipeline while the producer
                    // thread is still inside the mapper, and replacing the backing array under that thread's
                    // ArrayList.add made the mapper's consumer fail with ArrayIndexOutOfBoundsException. clear() only
                    // nulls slots and resets the size, which a concurrent add tolerates (what it adds is discarded with
                    // the rest). The traversing thread trims the list and resets its cursor in hasNext() once it sees the
                    // flag. (Detaching the list instead, as Seq.mapMulti does, was measured: a non-final buffer field
                    // costs an emitting-heavy mapper about 30%.)
                    buffer.clear();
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
        final IntIteratorEx mappedIter = new IntIteratorEx() {
            // Set by closeResource() so this iterator stops after the stream is closed. closeResource() also releases the
            // buffer at once (see there).
            // Deliberately a plain field (no per-element atomic/volatile access): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 G12: set by closeResource() before it detaches the buffer. Volatile, and read only
            // off the per-value path: where fillBuffer() goes on scanning after a mapper call that emitted nothing (that
            // loop never leaves this iterator, so the producer thread of a buffered() pipeline might never see the plain
            // flag set by the closing thread), and where emit() finds the array full or detached.
            private volatile boolean closeRequested = false;
            // The values emitted for one input element are buffer[cursor, size). A plain array, not a primitive list:
            // stale primitive values retain nothing, so a reset forgets the size instead of zero-filling the slots.
            private int[] buffer = N.EMPTY_INT_ARRAY;
            private int size;
            private final IntConsumer consumer = this::emit;
            private int cursor;

            private void emit(final int value) {
                int[] b = buffer;
                final int s = size;

                if (s >= b.length) {
                    // closeRequested is written before the array is detached, so a detached (empty) array seen here
                    // implies that this volatile read sees true: the stale size never indexes a new, shorter array.
                    // s > b.length cannot happen on the traversing thread alone (size never exceeds the array), so it
                    // also identifies a detached array, whatever order the closing thread's writes arrive in.
                    if (closeRequested || s > b.length) {
                        return; // detached by closeResource(): values emitted after a close are dropped
                    }

                    b = growMapMultiBuffer(b);
                    buffer = b;
                }

                b[s] = value;
                size = s + 1;
            }

            private void fillBuffer() {
                resetBuffer();

                // deep review 2026-11-30 G12: closed is re-checked after iter.hasNext() and after iter.next(): an upstream
                // callback may close this stream there, and then no further element is read and the mapper is not called.
                while (!closed && iter.hasNext() && !closed) {
                    try {
                        final T element = iter.next();

                        if (closed) {
                            break;
                        }

                        // Complete the mapper before exposing any of its output, as flatMap did.
                        mapper.accept(element, consumer);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow also cleans up a sneaky checked exception from the mapper.
                        resetBuffer(); // A failed mapper must not expose its partially emitted values on retry.
                        throw e;
                    }

                    if (size > 0) {
                        break;
                    }

                    if (closeRequested) {
                        closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                        break;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                if (!closed && cursor >= size) {
                    fillBuffer();
                }

                if (closed) {
                    clearBuffer();
                    return false;
                }

                return cursor < size;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if ((closed || cursor >= size) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int[] b = buffer;
                final int c = cursor;

                if (c >= b.length) { // closed (the array was detached) between the check above and this read
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;

                return b[c];
            }

            private void resetBuffer() {
                // Reuse ordinary fan-out buffers without retaining an exceptional large expansion for the whole pipeline.
                if (size > MAX_BUFFERED_SIZE) {
                    buffer = N.EMPTY_INT_ARRAY;
                }

                size = 0;
                cursor = 0;
            }

            private void clearBuffer() {
                buffer = N.EMPTY_INT_ARRAY;
                size = 0;
                cursor = 0;
            }

            @Override
            public void closeResource() {
                closeRequested = true; // first: see emit()
                closed = true;
                // deep review 2026-11-30 G12: release the array at once, but leave size and cursor to the traversing
                // thread. Resetting them here raced with a mapper still emitting on the producer thread of a buffered()
                // pipeline (emit() could index the empty array with a stale size). emit() and nextInt() tolerate the
                // detached array, and the traversing thread resets its own state in hasNext() once it sees the flag.
                buffer = N.EMPTY_INT_ARRAY;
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
        final LongIteratorEx mappedIter = new LongIteratorEx() {
            // Set by closeResource() so this iterator stops after the stream is closed. closeResource() also releases the
            // buffer at once (see there).
            // Deliberately a plain field (no per-element atomic/volatile access): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 G12: set by closeResource() before it detaches the buffer. Volatile, and read only
            // off the per-value path: where fillBuffer() goes on scanning after a mapper call that emitted nothing (that
            // loop never leaves this iterator, so the producer thread of a buffered() pipeline might never see the plain
            // flag set by the closing thread), and where emit() finds the array full or detached.
            private volatile boolean closeRequested = false;
            // The values emitted for one input element are buffer[cursor, size). A plain array, not a primitive list:
            // stale primitive values retain nothing, so a reset forgets the size instead of zero-filling the slots.
            private long[] buffer = N.EMPTY_LONG_ARRAY;
            private int size;
            private final LongConsumer consumer = this::emit;
            private int cursor;

            private void emit(final long value) {
                long[] b = buffer;
                final int s = size;

                if (s >= b.length) {
                    // closeRequested is written before the array is detached, so a detached (empty) array seen here
                    // implies that this volatile read sees true: the stale size never indexes a new, shorter array.
                    // s > b.length cannot happen on the traversing thread alone (size never exceeds the array), so it
                    // also identifies a detached array, whatever order the closing thread's writes arrive in.
                    if (closeRequested || s > b.length) {
                        return; // detached by closeResource(): values emitted after a close are dropped
                    }

                    b = growMapMultiBuffer(b);
                    buffer = b;
                }

                b[s] = value;
                size = s + 1;
            }

            private void fillBuffer() {
                resetBuffer();

                // deep review 2026-11-30 G12: closed is re-checked after iter.hasNext() and after iter.next(): an upstream
                // callback may close this stream there, and then no further element is read and the mapper is not called.
                while (!closed && iter.hasNext() && !closed) {
                    try {
                        final T element = iter.next();

                        if (closed) {
                            break;
                        }

                        // Complete the mapper before exposing any of its output, as flatMap did.
                        mapper.accept(element, consumer);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow also cleans up a sneaky checked exception from the mapper.
                        resetBuffer(); // A failed mapper must not expose its partially emitted values on retry.
                        throw e;
                    }

                    if (size > 0) {
                        break;
                    }

                    if (closeRequested) {
                        closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                        break;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                if (!closed && cursor >= size) {
                    fillBuffer();
                }

                if (closed) {
                    clearBuffer();
                    return false;
                }

                return cursor < size;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if ((closed || cursor >= size) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long[] b = buffer;
                final int c = cursor;

                if (c >= b.length) { // closed (the array was detached) between the check above and this read
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;

                return b[c];
            }

            private void resetBuffer() {
                // Reuse ordinary fan-out buffers without retaining an exceptional large expansion for the whole pipeline.
                if (size > MAX_BUFFERED_SIZE) {
                    buffer = N.EMPTY_LONG_ARRAY;
                }

                size = 0;
                cursor = 0;
            }

            private void clearBuffer() {
                buffer = N.EMPTY_LONG_ARRAY;
                size = 0;
                cursor = 0;
            }

            @Override
            public void closeResource() {
                closeRequested = true; // first: see emit()
                closed = true;
                // deep review 2026-11-30 G12: release the array at once, but leave size and cursor to the traversing
                // thread. Resetting them here raced with a mapper still emitting on the producer thread of a buffered()
                // pipeline (emit() could index the empty array with a stale size). emit() and nextLong() tolerate the
                // detached array, and the traversing thread resets its own state in hasNext() once it sees the flag.
                buffer = N.EMPTY_LONG_ARRAY;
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
        final DoubleIteratorEx mappedIter = new DoubleIteratorEx() {
            // Set by closeResource() so this iterator stops after the stream is closed. closeResource() also releases the
            // buffer at once (see there).
            // Deliberately a plain field (no per-element atomic/volatile access): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 G12: set by closeResource() before it detaches the buffer. Volatile, and read only
            // off the per-value path: where fillBuffer() goes on scanning after a mapper call that emitted nothing (that
            // loop never leaves this iterator, so the producer thread of a buffered() pipeline might never see the plain
            // flag set by the closing thread), and where emit() finds the array full or detached.
            private volatile boolean closeRequested = false;
            // The values emitted for one input element are buffer[cursor, size). A plain array, not a primitive list:
            // stale primitive values retain nothing, so a reset forgets the size instead of zero-filling the slots.
            private double[] buffer = N.EMPTY_DOUBLE_ARRAY;
            private int size;
            private final DoubleConsumer consumer = this::emit;
            private int cursor;

            private void emit(final double value) {
                double[] b = buffer;
                final int s = size;

                if (s >= b.length) {
                    // closeRequested is written before the array is detached, so a detached (empty) array seen here
                    // implies that this volatile read sees true: the stale size never indexes a new, shorter array.
                    // s > b.length cannot happen on the traversing thread alone (size never exceeds the array), so it
                    // also identifies a detached array, whatever order the closing thread's writes arrive in.
                    if (closeRequested || s > b.length) {
                        return; // detached by closeResource(): values emitted after a close are dropped
                    }

                    b = growMapMultiBuffer(b);
                    buffer = b;
                }

                b[s] = value;
                size = s + 1;
            }

            private void fillBuffer() {
                resetBuffer();

                // deep review 2026-11-30 G12: closed is re-checked after iter.hasNext() and after iter.next(): an upstream
                // callback may close this stream there, and then no further element is read and the mapper is not called.
                while (!closed && iter.hasNext() && !closed) {
                    try {
                        final T element = iter.next();

                        if (closed) {
                            break;
                        }

                        // Complete the mapper before exposing any of its output, as flatMap did.
                        mapper.accept(element, consumer);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow also cleans up a sneaky checked exception from the mapper.
                        resetBuffer(); // A failed mapper must not expose its partially emitted values on retry.
                        throw e;
                    }

                    if (size > 0) {
                        break;
                    }

                    if (closeRequested) {
                        closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                        break;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                if (!closed && cursor >= size) {
                    fillBuffer();
                }

                if (closed) {
                    clearBuffer();
                    return false;
                }

                return cursor < size;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if ((closed || cursor >= size) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double[] b = buffer;
                final int c = cursor;

                if (c >= b.length) { // closed (the array was detached) between the check above and this read
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = c + 1;

                return b[c];
            }

            private void resetBuffer() {
                // Reuse ordinary fan-out buffers without retaining an exceptional large expansion for the whole pipeline.
                if (size > MAX_BUFFERED_SIZE) {
                    buffer = N.EMPTY_DOUBLE_ARRAY;
                }

                size = 0;
                cursor = 0;
            }

            private void clearBuffer() {
                buffer = N.EMPTY_DOUBLE_ARRAY;
                size = 0;
                cursor = 0;
            }

            @Override
            public void closeResource() {
                closeRequested = true; // first: see emit()
                closed = true;
                // deep review 2026-11-30 G12: release the array at once, but leave size and cursor to the traversing
                // thread. Resetting them here raced with a mapper still emitting on the producer thread of a buffered()
                // pipeline (emit() could index the empty array with a stale size). emit() and nextDouble() tolerate the
                // detached array, and the traversing thread resets its own state in hasNext() once it sees the flag.
                buffer = N.EMPTY_DOUBLE_ARRAY;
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

        return newStream(new ObjIteratorEx<R>() { //NOSONAR
            private R next = null;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    int fruitless = 0;

                    while (iter.hasNext()) {
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);

                        if (isPresent.test(opt)) {
                            next = getter.apply(opt);
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            return false;
                        }
                    }
                }

                return hasNext;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                final R result = next;
                next = null;
                return result;
            }
        }, false, null);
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
            private int next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    int fruitless = 0;

                    while (iter.hasNext()) {
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);

                        if (isPresent.test(opt)) {
                            next = getter.applyAsInt(opt);
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            return false;
                        }
                    }
                }

                return hasNext;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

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
            private long next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    int fruitless = 0;

                    while (iter.hasNext()) {
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);

                        if (isPresent.test(opt)) {
                            next = getter.applyAsLong(opt);
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            return false;
                        }
                    }
                }

                return hasNext;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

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
            private double next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    int fruitless = 0;

                    while (iter.hasNext()) {
                        final O opt = requireNonNullOptional(mapper.apply(iter.next()), optionalTypeName);

                        if (isPresent.test(opt)) {
                            next = getter.applyAsDouble(opt);
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            return false;
                        }
                    }
                }

                return hasNext;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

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

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private T left = null, right = null, next = null;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public U next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                left = hasNext ? next : iter.next();
                right = left;

                hasNext = false;

                while (iter.hasNext()) {
                    next = iter.next();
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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final ObjIteratorEx<T> iter = iteratorEx();
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public C next() throws NoSuchElementException {
                // Pull the first element before calling the supplier (an exhausted stream throws without calling it),
                // but keep it pending until the container exists so a failing supplier does not lose that element.
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                final T first = next;
                final C c = N.requireNonNull(supplier.get(), "supplier returned null");
                c.add(first);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        c.add(next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return c;
            }
        }, false, null);
    }

    @Override
    public Stream<T> collapse(final BiPredicate<? super T, ? super T> collapsible, final BinaryOperator<T> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                T res = hasNext ? next : (next = iter.next());

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        res = mergeFunction.apply(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false, null);
    }

    @Override
    public <U> Stream<U> collapse(final BiPredicate<? super T, ? super T> collapsible, final U init, final BiFunction<? super U, ? super T, U> operator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(operator, cs.mergeFunction); // the public parameter is named mergeFunction

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public U next() throws NoSuchElementException {
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                U res = operator.apply(init, next);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        res = operator.apply(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false, null);
    }

    @Override
    public <R> Stream<R> collapse(final BiPredicate<? super T, ? super T> collapsible, final Collector<? super T, ?, R> collector)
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

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public R next() throws NoSuchElementException {
                // Keep the first element pending until the supplier has produced the container (see collapse above).
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                final T first = next;
                final Object c = supplier.get();
                accumulator.accept(c, first);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        accumulator.accept(c, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) c : finisher.apply(c);
            }
        }, false, null);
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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final ObjIteratorEx<T> iter = iteratorEx();
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public C next() throws NoSuchElementException {
                // Pull the first element before calling the supplier (an exhausted stream throws without calling it),
                // but keep it pending until the container exists so a failing supplier does not lose that element.
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                final T first = next;
                final C c = N.requireNonNull(supplier.get(), "supplier returned null");
                c.add(first);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        c.add(next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return c;
            }
        }, false, null);
    }

    @Override
    public Stream<T> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final BinaryOperator<T> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                final T first = hasNext ? next : (next = iter.next());
                T res = first;

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        res = mergeFunction.apply(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false, null);
    }

    @Override
    public <U> Stream<U> collapse(final TriPredicate<? super T, ? super T, ? super T> collapsible, final U init,
            final BiFunction<? super U, ? super T, U> operator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(operator, cs.mergeFunction); // the public parameter is named mergeFunction

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public U next() throws NoSuchElementException {
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                final T first = next;
                U res = operator.apply(init, first);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        res = operator.apply(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false, null);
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

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public R next() throws NoSuchElementException {
                // Keep the first element pending until the supplier has produced the container (see collapse above).
                if (!hasNext) {
                    next = iter.next();
                    hasNext = true;
                }

                final T first = next;
                final Object c = supplier.get();
                accumulator.accept(c, first);

                hasNext = false;

                while (iter.hasNext()) {
                    final T previous = next;
                    next = iter.next();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        accumulator.accept(c, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) c : finisher.apply(c);
            }
        }, false, null);
    }

    @Override
    public Stream<T> scan(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private T res = null;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (isFirst) {
                    res = iter.next();
                    isFirst = false;
                    return res;
                } else {
                    return (res = accumulator.apply(res, iter.next()));
                }
            }
        }, false, null);
    }

    @Override
    public <U> Stream<U> scan(final U init, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private U res = init;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public U next() throws NoSuchElementException {
                return (res = accumulator.apply(res, iter.next()));
            }
        }, false, null);
    }

    @Override
    public <U> Stream<U> scan(final U init, final boolean initIncluded, final BiFunction<? super U, ? super T, U> accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (!initIncluded) {
            return scan(init, accumulator);
        }

        final ObjIteratorEx<T> iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean isFirst = true;
            private U res = init;

            @Override
            public boolean hasNext() {
                return isFirst || iter.hasNext();
            }

            @Override
            public U next() throws NoSuchElementException {
                if (isFirst) {
                    isFirst = false;
                    return init;
                }

                return (res = accumulator.apply(res, iter.next()));
            }
        }, false, null);
    }

    @Override
    public Stream<List<T>> split(final int chunkSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return split(chunkSize, IntFunctions.ofList());
    }

    //    @Override
    //    public Stream<Set<T>> splitToSet(final int chunkSize) throws IllegalStateException {
    //        assertNotClosed();
    //
    //        return split(chunkSize, IntFunctions.<T> ofSet());
    //    }

    @Override
    public Stream<List<T>> split(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return split(predicate, Suppliers.ofList());
    }

    //    @Override
    //    public Stream<Set<T>> splitToSet(final Predicate<? super T> predicate) throws IllegalStateException {
    //        assertNotClosed();
    //
    //        return split(predicate, Suppliers.<T> ofSet());
    //    }

    @Override
    public Stream<Stream<T>> splitAt(final int position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        final IteratorEx<T> iter = iteratorEx();
        final MutableBoolean sourceCloseHandlersTransferred = MutableBoolean.of(false);
        final LocalRunnable closeSource = newCloseHandler(this);
        final Deque<LocalRunnable> sourceCloseHandlers = new LocalArrayDeque<>(1);
        sourceCloseHandlers.add(closeSource);

        // deep review 2026-11-30 (round 3, after close): closed is set by closeResource(), which the close handler of
        // the returned stream calls. As split(int, ..) since round 2, this two-part iterator, obtained before that close,
        // then reports no further part instead of reading the closed source on (the second part is not emitted),
        // count() is 0 and advance(n) does nothing. A plain field: a close() from another thread is seen on a
        // best-effort basis. It is a field of the iterator itself, and hasNext() stays a few bytecodes long: the terminal
        // operations call it through the same call site as the hasNext() of the second part, and with the flag in a
        // holder object a forEach over the second part of splitAt(Predicate) measured about 8% slower. The parts
        // themselves are not chunking stages and are unchanged: the first is a materialized array, the second is the
        // rest of the source as a stream and, like every iterator-backed stream, does not stop an iterator obtained
        // before its close. (ArrayStream overrides this method: the two-part iterator of an array-backed stream holds
        // no resource and is not stopped by close().)
        final ObjIteratorEx<Stream<T>> parts = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = 0;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                return cursor < 2 && !closed;
            }

            @Override
            public Stream<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Stream<T> result = null;

                if (cursor == 0) {
                    if (position == 0) {
                        result = newStreamWithTransferredCloseHandlers((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator(), null);
                    } else {
                        final List<T> list = new ArrayList<>(Math.min(position, 1024));
                        int cnt = 0;

                        while (cnt++ < position && iter.hasNext()) {
                            list.add(iter.next());
                        }

                        result = newStreamWithTransferredCloseHandlers(StreamBase.toArray(list), 0, list.size(), isSorted(), comparator(), null);
                    }
                } else {
                    // The tail stays lazy, as in r156: next() does not probe iter.hasNext(), which can block, fail or run
                    // upstream callbacks before the tail is traversed (review 2026-11-27).
                    result = newStreamWithTransferredCloseHandlers(iter, isSorted(), comparator(), sourceCloseHandlers);
                    sourceCloseHandlersTransferred.setTrue();
                }

                cursor++;

                return result;
            }

            @Override
            public long count() {
                if (cursor >= 2 || closed) {
                    return 0;
                }

                iter.count();

                final long ret = 2 - cursor; //NOSONAR
                cursor = 2;
                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= 2 || closed) {
                    return;
                } else if ((n == 1) && (cursor == 0)) {
                    iter.advance(position);
                } else {
                    while (iter.hasNext()) {
                        iter.advance(Long.MAX_VALUE);
                    }
                }

                cursor = n >= 2 ? 2 : cursor + (int) n;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        };

        final Deque<LocalRunnable> outerCloseHandlers = new LocalArrayDeque<>(1);
        outerCloseHandlers.add(LocalRunnable.wrap((Runnable) () -> {
            parts.closeResource();

            if (!sourceCloseHandlersTransferred.value()) {
                closeSource.run();
            }
        }));

        return newStreamWithTransferredCloseHandlers(parts, false, null, outerCloseHandlers);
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

        final ObjIteratorEx<T> iter = iteratorEx();
        final MutableBoolean sourceCloseHandlersTransferred = MutableBoolean.of(false);
        final LocalRunnable closeSource = newCloseHandler(this);
        final Deque<LocalRunnable> sourceCloseHandlers = new LocalArrayDeque<>(1);
        sourceCloseHandlers.add(closeSource);

        // deep review 2026-11-30 (round 3, after close): this two-part iterator ends when the returned stream is closed
        // (closed is set by closeResource(), which that stream's close handler calls); see splitAt(int). Unlike
        // splitAt(int), this method also serves the array-backed streams, whose two-part iterator holds no resource and
        // is not stopped by close() (as the one of ArrayStream.splitAt(int)): for them the flag is never set.
        final boolean stopAfterClose = !(this instanceof ArrayStream);

        final ObjIteratorEx<Stream<T>> parts = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = 0;
            private T next = null;
            private boolean hasNext = false;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    // The element kept for the second part is released with the closed source.
                    next = null;
                    hasNext = false;
                    return false;
                }

                return cursor < 2;
            }

            @Override
            public Stream<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Stream<T> result = null;

                if (cursor == 0) {
                    final List<T> list = new ArrayList<>();

                    while (iter.hasNext()) {
                        next = iter.next();

                        if (!where.test(next)) {
                            list.add(next);
                        } else {
                            hasNext = true;
                            break;
                        }
                    }

                    if (!hasNext) {
                        next = null;
                    }

                    result = newStreamWithTransferredCloseHandlers(StreamBase.toArray(list), 0, list.size(), isSorted(), comparator(), null);
                } else if (!hasNext) {
                    result = newStreamWithTransferredCloseHandlers((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator(), null);
                } else {
                    final T first = next;
                    next = null;
                    hasNext = false;

                    final IteratorEx<T> iterEx = new ObjIteratorEx<>() {
                        private boolean isFirst = true;

                        @Override
                        public boolean hasNext() {
                            return isFirst || iter.hasNext();
                        }

                        @Override
                        public T next() throws NoSuchElementException {
                            if (!hasNext()) {
                                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                            }

                            if (isFirst) {
                                isFirst = false;
                                return first;
                            } else {
                                return iter.next();
                            }
                        }

                        // deep review 2026-11-30 G12: bulk advance/count through the source, as the tail of
                        // Seq.splitAt(Predicate) and of splitAt(int) (which is the source iterator itself) do; the
                        // inherited defaults read the tail element by element even over an array-backed source.
                        @Override
                        public void advance(final long n) {
                            if (n <= 0) {
                                return;
                            }

                            if (isFirst) {
                                // The source first: if its (failure-atomic) advance throws, the buffered element is kept.
                                if (n > 1) {
                                    iter.advance(n - 1);
                                }

                                isFirst = false;
                            } else {
                                iter.advance(n);
                            }
                        }

                        // deep review 2026-11-30 (round 15): as advance(n), telling whether the source reported its end
                        // inside the skip (see IteratorStream.mapFirst). Before the buffered first element is delivered:
                        // exactly advance(n), which does not tell.
                        @Override
                        protected boolean advanceReportingEnd(final long n) {
                            if (isFirst || n <= 0) {
                                advance(n);
                                return false;
                            }

                            if (sourceKind == 0) {
                                sourceKind = ObjIteratorEx.skipKind(iter);
                            }

                            return ObjIteratorEx.skipReportingEnd(iter, n, sourceKind);
                        }

                        // deep review 2026-11-30 (round 7, step): as advance(n), the source's own skip once the buffered
                        // first element has been delivered: its resumable skip, or its own advance(n) as before if it has
                        // one and no resumable one (see ObjIteratorEx.skipKind). Before that (never the case for step,
                        // which takes an element before any gap): exactly advance(n), as before. sourceKind: 0 until
                        // looked up.
                        private int sourceKind = 0;

                        @Override
                        void advanceResumably(final long n, final long[] left) {
                            if (isFirst) {
                                ObjIteratorEx.advanceAsBefore(this, n, left);
                                return;
                            }

                            if (sourceKind == 0) {
                                sourceKind = ObjIteratorEx.skipKind(iter);
                            }

                            if (sourceKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                                ObjIteratorEx.advanceAsBefore(iter, n, left);
                            } else {
                                iter.advanceResumably(n, left);
                            }
                        }

                        @Override
                        boolean supportsFailureAtomicAdvance() {
                            return ObjIteratorEx.supportsFailureAtomicAdvance(iter);
                        }

                        @Override
                        public long count() {
                            if (isFirst) {
                                isFirst = false;
                                return Math.addExact(iter.count(), 1L);
                            }

                            return iter.count();
                        }
                    };

                    result = newStreamWithTransferredCloseHandlers(iterEx, isSorted(), comparator(), sourceCloseHandlers);
                    sourceCloseHandlersTransferred.setTrue();
                }

                cursor++;

                return result;
            }

            @Override
            public long count() {
                if (cursor >= 2 || closed) {
                    return 0;
                }

                next = null;
                hasNext = false;
                iter.count();

                final long ret = 2 - cursor; //NOSONAR
                cursor = 2;
                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= 2 || closed) {
                    return;
                } else if ((n == 1) && (cursor == 0)) {
                    while (iter.hasNext()) {
                        next = iter.next();

                        if (where.test(next)) {
                            hasNext = true;
                            break;
                        }
                    }

                    if (!hasNext) {
                        next = null;
                    }
                } else {
                    next = null;
                    hasNext = false;

                    while (iter.hasNext()) {
                        iter.advance(Long.MAX_VALUE);
                    }
                }

                cursor = n >= 2 ? 2 : cursor + (int) n;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        };

        final Deque<LocalRunnable> outerCloseHandlers = new LocalArrayDeque<>(1);
        outerCloseHandlers.add(LocalRunnable.wrap((Runnable) () -> {
            if (stopAfterClose) {
                parts.closeResource();
            }

            if (!sourceCloseHandlersTransferred.value()) {
                closeSource.run();
            }
        }));

        return newStreamWithTransferredCloseHandlers(parts, false, null, outerCloseHandlers);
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

    //    @Override
    //    public Stream<Set<T>> slidingToSet(final int windowSize, final int increment) throws IllegalStateException {
    //        assertNotClosed();
    //
    //        return sliding(windowSize, increment, IntFunctions.<T> ofSet());
    //    }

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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            private boolean toInsert = false;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (toInsert) {
                    toInsert = false;
                    return delimiter;
                } else {
                    final T res = iter.next();
                    toInsert = true;
                    return res;
                }
            }
        }, false, null);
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

        // deep review 2026-12-04 G12: no parallel branch. ParallelArrayStream and ParallelIteratorStream override this
        // method (and route small inputs through their sequential view, not through here); the removed
        // psp(takeWhile(..)).forEach(..) branch was unreachable, and takeWhile reads one element past the stop point.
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
    private <E extends Exception> void forEachUntilSequentially(final MutableBoolean flagToBreak, final Throwables.Consumer<? super T, E> action) throws E {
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
     * @param iteratorSupplier materializes the remaining elements of this stream (through
     *        {@link #viewWithoutCloseHandlers()}) and returns the iterator over the result
     * @return the deferred stream
     */
    private <E> Stream<E> deferredEntryStream(final Supplier<? extends Iterator<E>> iteratorSupplier) {
        final ObjIteratorEx<E> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<E> delegate = null;
            private Throwable initFailure = null;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (delegate == null) {
                    init();
                }

                // Read delegate once: closeResource() clears it, so a close between the check and the call (re-entrant, or
                // best effort from another thread) reports exhaustion instead of failing with NullPointerException.
                // deep review 2026-11-30 G12: closed is checked again after d.hasNext(), as Seq.deferredEntrySeq does. The
                // entry iterator of a caller-supplied map is user code and may close this stream; true must not be
                // reported for an element that next() then refuses with NoSuchElementException.
                final Iterator<E> d = delegate;
                return !closed && d != null && d.hasNext() && !closed;
            }

            @Override
            public E next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (delegate == null) {
                    init();
                }

                final Iterator<E> d = delegate;

                if (closed || d == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return d.next();
            }

            @Override
            public void closeResource() {
                closed = true;
                delegate = null;
            }

            private void init() {
                if (delegate == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    if (closed) {
                        delegate = ObjIteratorEx.empty();
                        return;
                    }

                    try {
                        final Iterator<E> initialized = iteratorSupplier.get();
                        delegate = closed ? ObjIteratorEx.empty() : initialized;
                    } catch (final Throwable e) {
                        initFailure = e;
                        throw e;
                    }
                }
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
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

        return deferredEntryStream(
                () -> viewWithoutCloseHandlers().groupTo(Fn.from(keyMapper), Fn.from(valueMapper), downstream, mapFactory).entrySet().iterator());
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

        return deferredEntryStream(
                () -> viewWithoutCloseHandlers().toMap(Fn.from(keyMapper), Fn.from(valueMapper), mergeFunction, mapFactory).entrySet().iterator());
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

        return deferredEntryStream(() -> viewWithoutCloseHandlers().partitionTo(Fn.from(predicate), downstream).entrySet().iterator());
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
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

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
                // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo; a map from
                // mapFactory that cannot hold it fails with its own exception. A pre-populated key -> null entry is
                // still replaced by a new container (Stream's behaviour, unchanged).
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
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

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

        // Not Collectors.averagingLongOrEmpty: that collector keeps a plain long sum (documented JDK-compatible wrap),
        // while LongStream.average() is exact and overflow-safe, like Seq/N.averageLong - also under parallel().
        //noinspection resource
        return mapToLong(mapper).average();
    }

    @Override
    public OptionalDouble averageDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return collect(Collectors.averagingDoubleOrEmpty(mapper));
    }

    @Override
    public List<T> minAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (isParallel()) {
            return collect(Collectors.minAll(comparator));
        } else {
            try {
                @SuppressWarnings("resource")
                final ObjIteratorEx<T> iter = iteratorEx();
                List<T> result = new ArrayList<>();

                if (!iter.hasNext()) {
                    return result;
                }

                T candidate = iter.next();
                result.add(candidate);

                if (isSorted() && isSameComparator(comparator(), comparator)) {
                    final Comparator<? super T> cmp = comparator;
                    T next = null;

                    while (iter.hasNext()) {
                        next = iter.next();

                        if (cmp.compare(next, candidate) == 0) {
                            result.add(next);
                        } else {
                            break;
                        }
                    }
                } else {
                    final Comparator<? super T> cmp = comparator;
                    T next = null;
                    int cp = 0;

                    while (iter.hasNext()) {
                        next = iter.next();
                        cp = cmp.compare(next, candidate);

                        if (cp == 0) {
                            result.add(next);
                        } else if (cp < 0) {
                            if (result.size() > 16) {
                                // A long run of earlier ties may have grown the list: start a new one rather than keep that capacity.
                                result = new ArrayList<>();
                            } else {
                                result.clear();
                            }
                            result.add(next);
                            candidate = next;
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
    }

    @Override
    public List<T> maxAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (isParallel()) {
            return collect(Collectors.maxAll(comparator));
        } else {
            try {
                @SuppressWarnings("resource")
                final ObjIteratorEx<T> iter = iteratorEx();
                List<T> result = new ArrayList<>();

                if (!iter.hasNext()) {
                    return result;
                }

                T candidate = iter.next();
                result.add(candidate);

                final Comparator<? super T> cmp = comparator;

                T next = null;
                int cp = 0;

                while (iter.hasNext()) {
                    next = iter.next();
                    cp = cmp.compare(next, candidate);

                    if (cp == 0) {
                        result.add(next);
                    } else if (cp > 0) {
                        if (result.size() > 16) {
                            // A long run of earlier ties may have grown the list: start a new one rather than keep that capacity.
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
    }

    @Override
    public <E extends Exception> Optional<T> findAny(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    @SafeVarargs
    @Override
    public final boolean containsAll(final T... a) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(a)) {
                return true;
            } else if (a.length == 1 || (a.length == 2 && N.equals(a[0], a[1]))) {
                return anyMatch(Fn.equal(a[0]));
            } else {
                final Set<T> set = N.toSet(a);
                return sequential().anyMatch(value -> set.remove(value) && set.isEmpty());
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
                return anyMatch(Fn.equal(val));
            } else {
                final Set<T> set = N.newHashSet(c);
                return sequential().anyMatch(value -> set.remove(value) && set.isEmpty());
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
                return anyMatch(Fn.equal(a[0]));
            } else if (a.length == 2) {
                return anyMatch(new com.landawn.abacus.util.function.Predicate<>() {
                    private final T val1 = a[0];
                    private final T val2 = a[1];

                    @Override
                    public boolean test(final T t) {
                        return N.equals(t, val1) || N.equals(t, val2);
                    }
                });
            } else {
                final Set<T> set = N.toSet(a);

                return anyMatch(set::contains);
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
                return anyMatch(Fn.equal(val));
            } else {
                final Set<T> set = asMembershipSet(c);

                return anyMatch(set::contains);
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
        assertNotClosed();

        try {
            if (N.isEmpty(a)) {
                return true;
            }

            return !containsAny(a);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public boolean containsNone(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        try {
            if (N.isEmpty(c)) {
                return true;
            }

            return !containsAny(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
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

            return Optional.of(iter.next());
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Optional<T> last() throws IllegalStateException, NullPointerException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final Iterator<T> iter = iteratorEx();

            if (!iter.hasNext()) {
                return Optional.empty();
            }

            T next = iter.next();

            while (iter.hasNext()) {
                next = iter.next();
            }

            return Optional.of(next);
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

            if (iter.hasNext()) {
                // deep review 2026-11-30 (round 11, E3): abbreviate each element as Seq.onlyOne does - an element's toString()
                // is arbitrary user data and may be huge or multi-line.
                throw new TooManyElementsException("There are at least two elements: " + Strings.abbreviate(N.toString(first), MAX_ELEMENT_LENGTH_IN_ERROR_MSG)
                        + ", " + Strings.abbreviate(N.toString(iter.next()), MAX_ELEMENT_LENGTH_IN_ERROR_MSG));
            }

            return Optional.of(first);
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
        checkArgPositive(duration.toMillis(), cs.duration);

        if (isParallel()) {
            // Debounce is inherently sequential and time-ordered; run it on the sequential view.
            return psp(s -> s.debounce(duration));
        } else {
            return newStream(new ObjIteratorEx<>() { //NOSONAR
                private final ObjIteratorEx<T> iter = iteratorEx();
                private final long durationNanos = TimeUnit.MILLISECONDS.toNanos(duration.toMillis());
                private T prev; // the most recent element of the current burst, awaiting a quiet gap
                private boolean hasPrev = false;
                private long prevTime = 0;
                private T next;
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
                        final T val = iter.next();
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
                            // parallel stage runs this loop, and a burst from an endless source never ends it. The pending
                            // element is released.
                            if ((++superseded & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                                ended = true;
                                prev = null;
                                hasPrev = false;
                                return false;
                            }
                        }
                    }

                    // Source exhausted: the most recent pending element is always emitted.
                    if (hasPrev) {
                        next = prev;
                        hasNext = true;
                        hasPrev = false;
                        prev = null;
                        return true;
                    }

                    return false;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (!hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final T res = next;
                    next = null;
                    return res;
                }
            }, isSorted(), comparator());
        }
    }

    @Override
    public Stream<T> skipNulls() throws IllegalStateException {
        assertNotClosed();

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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final ObjIteratorEx<T> iter = iteratorEx();
            private int idx = 0; // position of the next source element; only counted until the range has been skipped
            private boolean skipped = false;
            // deep review 2026-12-04 G12: set (and skipped left false) once the element-by-element walk over the range
            // has run into the end of the source, or has seen this stream closed: the stream has ended, and the source is
            // not asked again - as skip(n) since 2026-11-30 rounds 16 and 21. Tested only off the per-element path.
            private boolean ended = false;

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

                if (n < head) {
                    iter.advance(n);
                    idx += (int) n;
                } else {
                    // One advance over the n kept elements and the dropped range between them, so that a failing
                    // (failure-atomic) advance consumes nothing here either.
                    final long rangeLeft = (long) endExclusive - Math.max(idx, startInclusive);

                    iter.advance(n > Long.MAX_VALUE - rangeLeft ? Long.MAX_VALUE : n + rangeLeft);
                    skipped = true;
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

                if (iter.supportsFailureAtomicAdvance()) {
                    try {
                        advance(n);
                    } catch (final Throwable e) {
                        left[0] = n;
                        throw e;
                    }

                    return;
                }

                long rest = n;

                try {
                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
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

        final Predicate<T> filter = new Predicate<>() {
            final MutableLong cnt = MutableLong.of(n);

            @Override
            public boolean test(final T value) {
                return cnt.getAndDecrement() > 0;
            }
        };

        return dropWhile(filter, onSkip);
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

        // Inline two-phase iterator avoids .append(), which would close this stream before emitting elements from c.
        return newStream(new ObjIteratorEx<>() {
            private Iterator<? extends T> rightIter = null;
            private boolean drainingLeft = true;
            private T next;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                if (drainingLeft) {
                    int fruitless = 0;

                    while (sourceIter.hasNext()) {
                        final T value = sourceIter.next();

                        if (multiset.isEmpty() || !multiset.remove(value)) {
                            next = value;
                            hasNext = true;
                            return true;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractStream.this.isClosed()) {
                            return false;
                        }
                    }

                    drainingLeft = false;

                    if (!multiset.isEmpty()) {
                        rightIter = c.iterator();
                    }
                }

                if (rightIter != null) {
                    while (!multiset.isEmpty() && rightIter.hasNext()) {
                        final T value = rightIter.next();

                        if (multiset.remove(value)) {
                            next = value;
                            hasNext = true;
                            return true;
                        }
                    }

                    rightIter = null;
                }

                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = next;
                next = null;
                hasNext = false;
                return ret;
            }
        }, false, null);
    }

    @Override
    public Stream<T> reversed() throws IllegalStateException {
        assertNotClosed();

        return newStream(reversedIterator(this), false, null);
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

            private T[] elements;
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
                final long ret = src.count();

                initialized = true;
                src = null;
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

                a = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);

                // Reordered writes can overwrite unread source slots when the caller supplies the backing array.
                final Object[] target = a == elements ? new Object[len] : a;

                for (int i = 0; i < len; i++) {
                    target[i] = elements[cursor - i - 1];
                }

                if (target != a) {
                    System.arraycopy(target, 0, a, 0, len);
                }

                if (a.length > len) {
                    a[len] = null;
                }

                cursor = fromIndex; // Move cursor to the end after copying.
                elements = null;

                return a;
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<Object[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    toIndex = tp._3;
                    elements = fromIndex < toIndex ? (T[]) tp._1 : null;

                    cursor = toIndex;
                    initialized = true;
                    src = null;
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

        return newStream(rotatedIterator(this, distance), false, null);
    }

    // Review 2026-11-26 nit I4g: static with bind(..), as reversedIterator above and AbstractIntStream.rotatedIterator, so
    // a held, exhausted iterator no longer reaches AbstractStream.this (and the upstream) or the materialized array.
    private static <T> ObjIteratorEx<T> rotatedIterator(final AbstractStream<T> source, final int distance) {
        return new ObjIteratorEx<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private boolean initialized = false;

            private T[] elements;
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
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = elements[(int) (((long) start + cnt++) % len) + fromIndex];

                if (cnt >= len) {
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
                final long ret = src.count();

                initialized = true;
                src = null;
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

                a = a.length >= remaining ? a : (A[]) N.newArray(a.getClass().getComponentType(), remaining);

                // Snapshot only the remaining output when copying back into the source would corrupt a later run.
                final Object[] target = a == elements ? new Object[remaining] : a;

                if (remaining > 0 && target.getClass().getComponentType().isAssignableFrom(elements.getClass().getComponentType())) {
                    // No element can fail the array-store check here (the usual case: toArray() passes an Object[]) and
                    // the target is not the source array, so copy the at most two contiguous runs of the backing range,
                    // [head, len) then [0, ...), in bulk.
                    final long first = (long) start + cnt;
                    final int head = (int) (first < len ? first : first - len);
                    final int headLength = Math.min(len - head, remaining);

                    System.arraycopy(elements, fromIndex + head, target, 0, headLength);
                    System.arraycopy(elements, fromIndex, target, headLength, remaining - headLength);
                } else {
                    // Element by element, so that a mistyped array fails with the usual ArrayStoreException.
                    for (int i = cnt; i < len; i++) {
                        target[i - cnt] = elements[(int) (((long) start + i) % len) + fromIndex];
                    }
                }

                if (target != a) {
                    System.arraycopy(target, 0, a, 0, remaining);
                }

                if (a.length > remaining) {
                    a[remaining] = null;
                }

                cnt = len; // Move cursor to the end after copying.
                elements = null;

                return a;
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<Object[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    toIndex = tp._3;

                    len = toIndex - fromIndex;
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

        return lazyLoad(a -> {
            if (isParallel()) {
                N.parallelSort((T[]) a, cmpToUse);
            } else {
                N.sort((T[]) a, cmpToUse);
            }

            return a;
        }, true, cmpToUse);
    }

    @SuppressWarnings("rawtypes")
    @Override
    public Stream<T> sortedBy(final Function<? super T, ? extends Comparable> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> comparator = Comparators.comparingBy(keyMapper);

        return sorted(comparator);
    }

    @Override
    public Stream<T> sortedByInt(final ToIntFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> comparator = Comparators.comparingInt(keyMapper);

        return sorted(comparator);
    }

    @Override
    public Stream<T> sortedByLong(final ToLongFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> comparator = Comparators.comparingLong(keyMapper);

        return sorted(comparator);
    }

    @Override
    public Stream<T> sortedByDouble(final ToDoubleFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> comparator = Comparators.comparingDouble(keyMapper);

        return sorted(comparator);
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

        final Comparator<? super T> cmpToUse = Comparators.reversedComparingInt(keyMapper);

        return sorted(cmpToUse);
    }

    @Override
    public Stream<T> reverseSortedByLong(final ToLongFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> cmpToUse = Comparators.reversedComparingLong(keyMapper);

        return sorted(cmpToUse);
    }

    @Override
    public Stream<T> reverseSortedByDouble(final ToDoubleFunction<? super T> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> cmpToUse = Comparators.reversedComparingDouble(keyMapper);

        return sorted(cmpToUse);
    }

    @Override
    public Stream<T> reverseSortedBy(@SuppressWarnings("rawtypes") final Function<? super T, ? extends Comparable> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        final Comparator<? super T> cmpToUse = Comparators.reversedComparingBy(keyMapper);

        return sorted(cmpToUse);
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
    public Stream<T> distinctBy(final Function<? super T, ?> keyMapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        if (!isParallel() && this instanceof ArrayStream<T> s) {
            // deep review 2026-11-30 (round 13, F7): the sequential array-backed form (the iterator-backed one is
            // IteratorStream.distinctBy) gets an iterator of its own instead of filter(..), whose iterator read on after
            // close(), with the close handling and flag policy of IteratorStream.distinctBy (round 12, D8): after close()
            // it reports no further element, and while it skips elements whose key was seen before - reading the array
            // without emitting - it reads its volatile closeRequested once per CLOSED_CHECK_INTERVAL skipped elements,
            // so a close() from another thread ends that scan too. The elements read, the keyMapper calls and the result
            // are those of the filter(..) form, and count() and toList() loop over the array themselves, as the
            // iterator of ArrayStream.filter(..) does; the key set is created on the first element and released at the
            // end of the array and on close.
            final T[] a = s.elements;
            final int toIndex = s.toIndex;

            final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
                // A power of 2.
                private static final int CLOSED_CHECK_INTERVAL = 1024;

                private int cursor = s.fromIndex;
                private Set<Object> seen;
                // Whether next holds an element hasNext() has taken and next() has not handed out yet.
                private boolean hasNext = false;
                private T next = null;
                // Latched at the end of the array, or by closeResource(): later calls read no further element (the key
                // set is released then). A plain field: a close() made on the traversing thread (by the keyMapper or
                // hashCode()/equals() of a key) is seen at once; one from another thread on a best-effort basis while
                // elements are emitted, and for sure through closeRequested while elements are skipped without emitting.
                private boolean exhausted = false;
                // Also set by closeResource(), last. Read once per CLOSED_CHECK_INTERVAL skipped elements; never read while
                // elements are emitted.
                private volatile boolean closeRequested = false;

                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    if (exhausted) {
                        return false;
                    }

                    Set<Object> set = seen;
                    int skipped = 0;

                    while (cursor < toIndex) {
                        if (set == null) {
                            seen = set = N.newHashSet();
                        }

                        final T candidate = a[cursor++];
                        final boolean added = set.add(hashKey(keyMapper.apply(candidate)));

                        // Checked once after the call that can run user code: the keyMapper with hashCode()/equals() of the key.
                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            next = candidate;
                            hasNext = true;
                            return true;
                        }

                        // A key seen before, nothing to emit: see a close() from another thread.
                        if ((++skipped & (CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    next = null;
                    return false;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }

                // Same keyMapper calls in the same order as the hasNext()/next() loop; when the keyMapper throws, the
                // cursor is past the failing element, as after a failing hasNext().
                @Override
                public long count() {
                    long ret = 0;

                    if (hasNext) {
                        hasNext = false;
                        ret++;
                    }

                    if (exhausted) {
                        return ret;
                    }

                    Set<Object> set = seen;
                    int skipped = 0;

                    while (cursor < toIndex) {
                        if (set == null) {
                            seen = set = N.newHashSet();
                        }

                        final boolean added = set.add(hashKey(keyMapper.apply(a[cursor++])));

                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            ret++;
                        } else if ((++skipped & (CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    next = null;
                    return ret;
                }

                @Override
                public List<T> toList() {
                    final List<T> result = new ArrayList<>();

                    if (hasNext) {
                        hasNext = false;
                        result.add(next);
                    }

                    if (exhausted) {
                        return result;
                    }

                    Set<Object> set = seen;
                    int skipped = 0;

                    while (cursor < toIndex) {
                        if (set == null) {
                            seen = set = N.newHashSet();
                        }

                        final T candidate = a[cursor++];
                        final boolean added = set.add(hashKey(keyMapper.apply(candidate)));

                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            result.add(candidate);
                        } else if ((++skipped & (CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    next = null;
                    return result;
                }

                @Override
                public void closeResource() {
                    exhausted = true;
                    hasNext = false; // an element hasNext() had taken is not handed out after close(), as in distinct()
                    seen = null;
                    // next is left as it is: a next() racing a close() from another thread then hands out the element
                    // hasNext() reported, never a null that was not in the source (as IteratorStream.distinctBy).
                    closeRequested = true; // last: a reader that sees it also sees the writes above
                }
            };

            return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
        }

        final Predicate<T> predicate = new Predicate<>() {
            private final Set<Object> set = isParallel() ? ConcurrentHashMap.newKeySet() : N.newHashSet();

            @Override
            public boolean test(final T value) {
                return set.add(hashKey(keyMapper.apply(value)));
            }
        };

        return filter(predicate);
    }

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
        assertNotClosed();

        try {
            @SuppressWarnings("unchecked")
            final Object[] a = toSortedArray(NATURAL_COMPARATOR);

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

    @Override
    public Optional<Map<Percentage, T>> percentiles(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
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

                        if (++indices[length - 1] == toIndex) {
                            for (int i = length - 1; i > 0; i--) {
                                if (indices[i] > toIndex - (length - i)) {
                                    indices[i - 1]++;

                                    for (int j = i; j < length; j++) {
                                        indices[j] = indices[j - 1] + 1;
                                    }
                                }
                            }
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
        } else {
            final ObjIteratorEx<List<T>> iter = new ObjIteratorEx<>() { //NOSONAR
                private boolean initialized = false;
                private boolean closed = false;
                private List<List<T>> list = null;
                private int size = 0;
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        return false;
                    }

                    if (!initialized) {
                        init();
                    }

                    return !closed && cursor < size;
                }

                @Override
                public List<T> next() throws NoSuchElementException {
                    if (!hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final List<List<T>> current = list;
                    final int idx = cursor;
                    if (closed || current == null || idx >= size) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    cursor = idx + 1;
                    final List<T> ret = current.get(idx);

                    if (cursor >= size) {
                        list = null;
                    }

                    return ret;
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

                    cursor = n <= size - cursor ? cursor + (int) n : size;

                    if (cursor >= size) {
                        list = null;
                    }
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

                    final long ret = size - cursor;
                    cursor = size;
                    list = null;
                    return ret;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    size = 0;
                    list = null;
                    items = null;
                }

                private List<T> items;

                private void init() {
                    if (!initialized) {
                        if (closed) {
                            initialized = true;
                            return;
                        }

                        // Materialize sequentially without closing this stream yet so parallel streams keep
                        // encounter order and close handlers run only when the returned stream closes.
                        // Keep the drained elements: if building the product fails (e.g. it is too large), a retry
                        // must fail the same way instead of draining the now-empty source and reporting no elements.
                        if (items == null) {
                            items = Arrays.asList(AbstractStream.this.toArrayWithoutClosing());
                        }

                        final List<List<T>> built = Iterables.cartesianProduct(N.repeat(items, length));
                        initialized = true;
                        items = null; // only needed while building the product can still fail

                        if (!closed) {
                            list = built;
                            size = built.size();
                        }
                    }
                }
            };

            return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
        }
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

        // Captured through a holder, not cList itself, so that init() can release the axes (see there).
        final Holder<List<Collection<? extends T>>> axesHolder = Holder.of(cList);

        final ObjIteratorEx<List<T>> iter = new ObjIteratorEx<>() { //NOSONAR
            private boolean initialized = false;
            private boolean closed = false;
            private List<List<T>> list = null;
            private int size = 0;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return !closed && cursor < size;
            }

            @Override
            public List<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final List<List<T>> current = list;
                final int idx = cursor;
                if (closed || current == null || idx >= size) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = idx + 1;
                final List<T> ret = current.get(idx);

                if (cursor >= size) {
                    list = null;
                }

                return ret;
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

                cursor = n <= size - cursor ? cursor + (int) n : size;

                if (cursor >= size) {
                    list = null;
                }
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

                final long ret = size - cursor;
                cursor = size;
                list = null;
                return ret;
            }

            @Override
            public void closeResource() {
                closed = true;
                size = 0;
                list = null;
                axesHolder.setValue(null);
            }

            private void init() {
                if (!initialized) {
                    if (closed) {
                        initialized = true;
                        axesHolder.setValue(null);
                        return;
                    }

                    final List<List<T>> built = Iterables.cartesianProduct(axesHolder.value());
                    initialized = true;
                    // deep review 2026-11-27 G12: the product view copies its axes, so drop the originals (this stream's
                    // materialized elements and the caller's collections) instead of holding a second set of references for
                    // as long as the returned stream is reachable, as combinations(int, true) drops its items. Kept until
                    // here: a product that is too large fails the same way on a retry.
                    axesHolder.setValue(null);

                    if (!closed) {
                        list = built;
                        size = built.size();
                    }
                }
            }

        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <A> A[] toArray(final IntFunction<A[]> generator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(generator, cs.generator);

        try {
            // toArray(false), not the closing terminal toArray(): the latter closed this stream
            // (running its close handlers) before the generator was called, so a failing close handler replaced a
            // generator/copy failure that had not even happened yet. The stream is now closed once, below, after
            // the generator step, through the ordinary closeAfterFailure/finally path (LST/C-114 precedence).
            final Object[] src = toArray(false);
            A[] dest = N.requireNonNull(generator.apply(src.length), "generator returned null");

            if (dest.length < src.length) {
                // A generator that ignores its size argument (e.g. n -> new String[0]) used to blow up in arraycopy
                // here while the array-backed stream tolerated it; grow the array, keeping its runtime type.
                dest = Arrays.copyOf(dest, src.length);
            }

            //noinspection SuspiciousSystemArraycopy
            System.arraycopy(src, 0, dest, 0, src.length);
            return dest;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Dataset toDataset() throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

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

        try {
            return N.newDataset(columnNames, Arrays.asList(toArray(false)));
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
            final IteratorEx<T> iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.next());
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
            final IteratorEx<T> iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.next());
            }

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
            final Iterator<T> iter = iteratorEx();

            while (iter.hasNext()) {
                // hashKey(..) - the normalization distinct() uses - so array elements compare by content, as in
                // Seq.containsDuplicates and N.containsDuplicates.
                if (!set.add(hashKey(iter.next()))) {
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

        final MutableLong idx = MutableLong.of(0);

        //noinspection resource
        return newStream(sequential().map(t -> Indexed.of(t, idx.getAndIncrement())).iteratorEx(), true, INDEXED_COMPARATOR);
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
        return new ObjIteratorEx<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private Iterator<T> iter = null;
            private List<T> list = null;
            private Object[] a = null;
            private int len = 0;
            private int cursor = -1;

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
                    iter = null; // Never read again once a is set (review 2026-11-26 nit I4g).
                    len = a.length;
                    cursor = 0;

                    return len > 0;
                }
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
                    if (cursor >= len) {
                        cursor = 0;
                    }

                    return (T) a[cursor++];
                } else {
                    final T e = iter.next();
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
                        list.add(iter.next());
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
                    list = new ArrayList<>();
                    // Mark initialized only after iteratorEx() succeeds so retries keep failing cleanly.
                    initialized = true;
                    src = null;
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

    // Review 2026-11-26 nit I4g: static with bind(..), as AbstractIntStream.cycledIterator(source, rounds): the source is
    // cleared once its iterator is obtained, that iterator once the first round is cached, and the cached round once the
    // last round is exhausted, so a held, exhausted iterator no longer reaches AbstractStream.this (and the upstream) or
    // the elements.
    private static <T> ObjIteratorEx<T> cycledIterator(final AbstractStream<T> source, final long rounds) {
        return new ObjIteratorEx<T>() { //NOSONAR
            private AbstractStream<T> src; // set by bind(..)
            private Iterator<T> iter = null;
            private List<T> list = null;
            private Object[] a = null;
            private int len = 0;
            private int cursor = -1;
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
                } else if (iter.hasNext()) {
                    return true;
                } else {
                    final Object[] snapshot = list.toArray();
                    list = null; // The immutable cycle snapshot now owns the cached values.
                    iter = null; // Never read again once the first round is cached (review 2026-11-26 nit I4g).
                    m++;

                    if (m < rounds && snapshot.length > 0) {
                        a = snapshot;
                        len = snapshot.length;
                        cursor = 0;
                        return true;
                    }

                    // Nothing to replay (empty source): m == rounds keeps answering false.
                    m = rounds;
                    return false;
                }
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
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
                } else {
                    final T e = iter.next();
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
                            list.add(iter.next());
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // deep review 2026-11-30 G13 (as AbstractIntStream, G22): this bulk drain cached elements that were
                        // never handed out. Without this, a retry (or a later next()/hasNext()) took list.size() as the
                        // emitted count and dropped them from the first round only. Put them back in front of the source
                        // and out of the cache, which is the state element-by-element traversal would have reached; no
                        // cost on the per-element path.
                        final int cached = list.size();

                        if (cached > alreadyEmitted) {
                            final List<T> unemitted = list.subList(alreadyEmitted, cached);
                            iter = pendingThenSource(unemitted.toArray(), iter);
                            unemitted.clear();
                        }

                        throw e;
                    }

                    final Object[] snapshot = list.toArray();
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
                        list.add(iter.next());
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
            long countForTerminal(final long skipped) {
                if (!ensureFirstRoundCached()) {
                    return 0;
                }
                advance(skipped);
                return count();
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

            // The number of elements left, as an array or list size, for toArray(), toArray(A[]) and toList(). Call only
            // after ensureFirstRoundCached() returned true (the cached round is then not exhausted: cursor < len).
            private int remainingSize() {
                final int remInCurRound = len - cursor;
                final long fullRoundsRemaining = rounds - m - 1;
                final long totalLong;

                try {
                    totalLong = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsRemaining, (long) len));
                } catch (final ArithmeticException e) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", e);
                }

                if (totalLong > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + totalLong);
                }

                return (int) totalLong;
            }

            // Copies the rest of the current round and then the remaining whole rounds into dest[0, total). Nothing is
            // consumed: the caller releases the cycle once the copy has succeeded.
            private void copyRemainingTo(final Object[] dest, final int total) {
                final int remInCurRound = len - cursor;

                System.arraycopy(a, cursor, dest, 0, remInCurRound);
                int pos = remInCurRound;

                if (pos < total) {
                    System.arraycopy(a, 0, dest, pos, len);
                    final int patternStart = pos;
                    int copied = len;
                    pos += len;

                    while (pos < total) {
                        final int chunk = Math.min(copied, total - pos);
                        System.arraycopy(dest, patternStart, dest, pos, chunk);
                        pos += chunk;
                        copied += chunk;
                    }
                }
            }

            private void releaseCycle() {
                a = null;
                len = 0;
                m = rounds;
            }

            @Override
            public Object[] toArray() {
                if (!ensureFirstRoundCached()) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final int total = remainingSize();
                final Object[] result = new Object[total];
                copyRemainingTo(result, total);
                releaseCycle();
                return result;
            }

            // deep review 2026-11-30 G13 (as ArrayStream.cycled(rounds), G14): the remaining elements are written straight
            // into the target (or its exactly sized replacement). This used to call toArray() and copy that Object[] into a
            // second array of the same size - also for the empty Object[] that the terminal Stream.toArray() passes.
            @Override
            public <A> A[] toArray(final A[] target) {
                N.requireNonNull(target, cs.a);

                if (!ensureFirstRoundCached()) {
                    if (target.length > 0) {
                        target[0] = null;
                    }

                    return target;
                }

                final int total = remainingSize();
                final A[] out = target.length >= total ? target : (A[]) N.newArray(target.getClass().getComponentType(), total);

                copyRemainingTo(out, total);

                if (out.length > total) {
                    out[total] = null;
                }

                releaseCycle();
                return out;
            }

            // deep review 2026-11-30 G13 (as ArrayStream.cycled(rounds), G14): fills a presized list block by block instead
            // of building the whole result as an Object[] first and copying it into the list (two arrays of the full
            // size). ArrayList.addAll reads a ReadOnlyArraySource's array in place, so a whole round (or, for a short
            // round, a block of about 1024 elements holding whole rounds) is appended with one arraycopy and no
            // temporary; an element-wise add loop was measured several times slower.
            @Override
            public List<T> toList() {
                if (!ensureFirstRoundCached()) {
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

            private void init() {
                if (!initialized) {
                    iter = src.iteratorEx();
                    list = new ArrayList<>();
                    // Mark initialized only after iteratorEx() succeeds so retries keep failing cleanly.
                    initialized = true;
                    src = null;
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

    /**
     * Returns an iterator over {@code pending} followed by the rest of {@code source}. Used by the
     * {@code cycled(rounds)} iterator after a failed bulk drain of its first round, to hand back the elements
     * that the drain had read from {@code source} but not yet emitted.
     *
     * @param <T> the element type
     * @param pending the elements already read from {@code source} that have not been emitted
     * @param source the source iterator, positioned after {@code pending}
     * @return an iterator over {@code pending} and then the remaining elements of {@code source}
     */
    private static <T> Iterator<T> pendingThenSource(final Object[] pending, final Iterator<T> source) {
        return new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < pending.length || source.hasNext();
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                return idx < pending.length ? (T) pending[idx++] : source.next();
            }
        };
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

        final ObjIteratorEx<List<T>> iter = new ObjIteratorEx<>() { //NOSONAR
            private boolean initialized = false;
            private boolean closed = false;
            private List<T> elements;
            private int toIndex = 0;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return !closed && cursor < toIndex;
            }

            @Override
            public List<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final List<T> current = elements;
                final int idx = cursor;
                if (closed || current == null || idx >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = idx + 1;
                final List<T> ret = current.subList(0, idx);

                if (cursor >= toIndex) {
                    elements = null;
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

                final long ret = toIndex - cursor;
                cursor = toIndex;
                elements = null;
                return ret;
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

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;

                if (cursor >= toIndex) {
                    elements = null;
                }
            }

            @Override
            public void closeResource() {
                closed = true;
                toIndex = 0;
                elements = null;
            }

            private void init() {
                if (!initialized) {
                    if (closed) {
                        initialized = true;
                        return;
                    }

                    // Snapshot in a single copy via toArrayWithoutClosing() and hand out immutable views of it;
                    // keeps this stream open until the returned stream closes without a second full-array copy.
                    final List<T> snapshot = ImmutableList.wrap(Arrays.asList(AbstractStream.this.toArrayWithoutClosing()));
                    initialized = true;

                    if (!closed) {
                        elements = snapshot;
                        toIndex = snapshot.size() + 1;
                    }
                }
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public Stream<T> buffered() throws IllegalStateException {
        assertNotClosed();

        return buffered(DEFAULT_BUFFERED_SIZE_PER_ITERATOR);
    }

    @Override
    public Stream<T> buffered(final int bufferSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(bufferSize, cs.bufferSize);

        final BlockingQueue<T> queueToBuffer;

        try {
            // bufferSize is a bound, not a size: ArrayBlockingQueue allocates its whole capacity up front, so a large
            // bound (e.g. Integer.MAX_VALUE, "let the producer run far ahead") would cost gigabytes or fail with an
            // OutOfMemoryError before a single element is read. Above MAX_ARRAY_BLOCKING_QUEUE_CAPACITY (65,536, the same
            // threshold as Stream.newBoundedQueue(int) and Seq.buffered(int); deep review 2026-11-30, round 12, D7: it was
            // MAX_BUFFERED_SIZE, 10,240) use a LinkedBlockingQueue: equally bounded and blocking, but it allocates only for
            // elements actually buffered.
            queueToBuffer = bufferSize <= MAX_ARRAY_BLOCKING_QUEUE_CAPACITY ? new ArrayBlockingQueue<>(bufferSize) : new LinkedBlockingQueue<>(bufferSize);
        } catch (final Throwable e) {
            // No stream owns this one yet: release it (and any file/JDBC handle behind it) before the failure propagates.
            closeAfterFailure(e);
            throw e;
        }

        return buffered(queueToBuffer, true);
    }

    @Override
    public Stream<T> buffered(final BlockingQueue<T> queueToBuffer) throws IllegalStateException, IllegalArgumentException {
        return buffered(queueToBuffer, false);
    }

    private Stream<T> buffered(final BlockingQueue<T> queueToBuffer, final boolean ownsQueue) {
        assertNotClosed();
        checkArgNotNull(queueToBuffer, cs.queueToBuffer);
        checkArgument(queueToBuffer.isEmpty(), "'queueToBuffer' must be empty");

        // Preserve isSorted() and comparator() on a single stage without the 3-stage flatMap wrapper.
        final ObjIteratorEx<T> bufferedWrapper = new ObjIteratorEx<>() {
            private volatile BufferedIterator<T> iter;
            private volatile boolean closed = false;
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();

            private BufferedIterator<T> init() {
                BufferedIterator<T> current = iter;

                if (current != null) {
                    return current;
                }

                synchronized (lock) {
                    if (closed) {
                        return BufferedIterator.empty();
                    }

                    current = iter;

                    if (current == null) {
                        //noinspection resource
                        current = buffered(iteratorEx(), queueToBuffer, null, ownsQueue);
                        iter = current;
                    }

                    return current;
                }
            }

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (init().hasNext()) {
                    return true;
                }

                // As in r148 (whose buffered elements came from a flatMap'ed inner stream that was closed once drained):
                // release the buffer and close the source on exhaustion, so a caller that only iterates and never calls
                // close() does not leak the source (files, JDBC resources). Closing again later is a no-op.
                closeResource();
                AbstractStream.this.close();
                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return init().next();
            }

            @Override
            public void closeResource() {
                final BufferedIterator<T> toClose;

                synchronized (lock) {
                    closed = true;
                    toClose = iter;
                    iter = null;
                }

                if (toClose != null) {
                    toClose.closeResource();
                }
            }
        };

        // deep review 2026-11-27 G12: newStream(..), not a plain IteratorStream, so a parallel stream stays parallel with its
        // settings, as ParallelArrayStream.buffered(int) (via ArrayStream.buffered(int)) already did; a parallel
        // iterator-backed stream's buffered(n) and every buffered(queue) silently turned it sequential. The close order is
        // unchanged: the buffer first, then this stream's handlers, then this stream itself.
        return newStream(bufferedWrapper, isSorted(), comparator(), mergeCloseHandlers(bufferedWrapper::closeResource, closeHandlers(), true));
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

            s = Stream.of(c);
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

        // return append(op.stream());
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

            s = Stream.of(c);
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

        // return prepend(op.stream());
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

        return Stream.merge(iteratorEx(), iterB, nextSelector).onClose(newCloseHandler(this));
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

        return Stream.<T, T2, R> zip(iteratorEx(), iterB, zipFunction).onClose(newCloseHandler(this));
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

        return Stream.<T, T2, R> zip(iteratorEx(), iterB, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(this));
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

        return Stream.<T, T2, T3, R> zip(iteratorEx(), iterB, iterC, zipFunction).onClose(newCloseHandler(this));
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

        return Stream.<T, T2, T3, R> zip(iteratorEx(), iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(this));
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

    @SuppressWarnings("rawtypes")
    private static final Function TO_LINE_OF_STRING = N::stringOf;

    @Override
    public Stream<T> onEachSave(final File output) throws IllegalStateException {
        assertNotClosed();

        return onEachSave(TO_LINE_OF_STRING, output);
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final File output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();
            private Writer writer = null;
            private BufferedWriter bw = null;
            private volatile boolean initialized = false; // written last by init()
            // Set by closeResource(): an iterator obtained before close() reports no further elements instead of
            // pulling another source element and failing on the released writer.
            private volatile boolean closed = false;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            return false;
                        }

                        if (!initialized) {
                            // Create/truncate the file as soon as traversal starts - even if the stream turns out to be
                            // empty - like persist(File) does, so an empty run does not leave a previous run's output behind.
                            init();
                        }
                    }
                }

                // Outside the monitor: the upstream read may block until a close handler runs, and close() needs the monitor.
                // Re-check: a concurrent close() may be what let the upstream read return.
                return iter.hasNext() && !closed;
            }

            @Override
            public T next() {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Open (create/truncate) the file before pulling, as hasNext() does: a direct next() on an empty stream
                // must not leave a previous run's content behind.
                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (!initialized) {
                            init();
                        }
                    }
                }

                // Pulled outside the monitor (see hasNext()).
                final T next = iter.next();

                // The file was opened above, so only stop early when the stream was closed meanwhile (volatile read).
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Formatted outside the monitor: the callback may block, and close() needs the monitor.
                final String line = toLine.apply(next);

                synchronized (lock) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    try {
                        bw.write(line == null ? Strings.NULL : line);
                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                            bw.flush();
                        }
                    } catch (final IOException e) {
                        throw toRuntimeException(e);
                    }
                }

                return next;
            }

            /**
             * @throws UncheckedIOException if flushing buffered output fails.
             */
            @Override
            public void closeResource() throws UncheckedIOException {
                synchronized (lock) {
                    closed = true;

                    if (writer != null) {
                        Throwable primaryFailure = null;

                        try {
                            if (bw != null) {
                                flushAndRecycle(bw, true, null);
                            }
                        } catch (final IOException e) {
                            primaryFailure = new UncheckedIOException(e);
                            throw (UncheckedIOException) primaryFailure;
                        } catch (final Throwable e) {
                            primaryFailure = e;
                            throw e;
                        } finally {
                            final Writer toClose = writer;
                            writer = null;
                            bw = null;

                            if (primaryFailure != null) {
                                closeAfterFailure(toClose, primaryFailure);
                            } else {
                                IOUtil.close(toClose);
                            }
                        }
                    }
                }
            }

            private void init() {
                // Mark initialized only once the file is open: after a failed open (e.g. the output is a directory) a
                // later hasNext()/next() retries - and fails again with the same descriptive exception - instead of
                // writing to a null writer.
                if (writer == null) {
                    writer = IOUtil.newFileWriter(output);
                }

                bw = Objectory.createBufferedWriter(writer);
                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final OutputStream output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();
            private BufferedWriter bw = null;
            private volatile boolean initialized = false; // written last by init()
            // Set by closeResource(): an iterator obtained before close() reports no further elements instead of
            // pulling another source element and failing on the released writer.
            private volatile boolean closed = false;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                // Outside the monitor: the upstream read may block until a close handler runs, and close() needs the monitor.
                // Re-check: a concurrent close() may be what let the upstream read return.
                return iter.hasNext() && !closed;
            }

            @Override
            public T next() {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Pulled outside the monitor (see hasNext()).
                final T next = iter.next();

                // Wrap and validate the output (a null output is rejected here) before the formatter runs, as r145 did.
                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (!initialized) {
                            init();
                        }
                    }
                }

                // Stop early when the stream was closed meanwhile (volatile read), as the File overload does.
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Formatted outside the monitor: the callback may block, and close() needs the monitor.
                final String line = toLine.apply(next);

                synchronized (lock) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    try {
                        bw.write(line == null ? Strings.NULL : line);
                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                            bw.flush();
                        }
                    } catch (final IOException e) {
                        throw toRuntimeException(e);
                    }
                }

                return next;
            }

            /**
             * @throws UncheckedIOException if flushing buffered output fails.
             */
            @Override
            public void closeResource() throws UncheckedIOException {
                synchronized (lock) {
                    closed = true;

                    if (bw != null) {
                        final BufferedWriter toFlush = bw;
                        bw = null;

                        try {
                            flushAndRecycle(toFlush, true, null);
                        } catch (final IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                }
            }

            private void init() {
                bw = Objectory.createBufferedWriter(output);
                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final Function<? super T, String> toLine, final Writer output) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();
            private Writer bw = null;
            private boolean isBufferedWriter = false;
            private volatile boolean initialized = false; // written last by init()
            // Set by closeResource(): an iterator obtained before close() reports no further elements instead of
            // pulling another source element and failing on the released writer.
            private volatile boolean closed = false;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                // Outside the monitor: the upstream read may block until a close handler runs, and close() needs the monitor.
                // Re-check: a concurrent close() may be what let the upstream read return.
                return iter.hasNext() && !closed;
            }

            @Override
            public T next() {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Pulled outside the monitor (see hasNext()).
                final T next = iter.next();

                // Wrap and validate the output (a null output is rejected here) before the formatter runs, as r145 did.
                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (!initialized) {
                            init();
                        }
                    }
                }

                // Stop early when the stream was closed meanwhile (volatile read), as the File overload does.
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Formatted outside the monitor: the callback may block, and close() needs the monitor.
                final String line = toLine.apply(next);

                synchronized (lock) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    try {
                        bw.write(line == null ? Strings.NULL : line);
                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                            bw.flush();
                        }
                    } catch (final IOException e) {
                        throw toRuntimeException(e);
                    }
                }

                return next;
            }

            /**
             * @throws UncheckedIOException if flushing buffered output fails.
             */
            @Override
            public void closeResource() throws UncheckedIOException {
                synchronized (lock) {
                    closed = true;

                    if (bw != null) {
                        final Writer toFlush = bw;
                        bw = null;

                        try {
                            flushAndRecycle(toFlush, !isBufferedWriter, null);
                        } catch (final IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                }
            }

            private void init() {
                isBufferedWriter = output instanceof java.io.BufferedWriter;
                bw = isBufferedWriter ? output : Objectory.createBufferedWriter(output);
                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();
            private Writer writer = null;
            private BufferedWriter bw = null;
            private volatile boolean initialized = false; // written last by init()
            // Set by closeResource(): an iterator obtained before close() reports no further elements instead of
            // pulling another source element and failing on the released writer.
            private volatile boolean closed = false;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            return false;
                        }

                        if (!initialized) {
                            // Create/truncate the file as soon as traversal starts - even if the stream turns out to be
                            // empty - like persist(File) does, so an empty run does not leave a previous run's output behind.
                            init();
                        }
                    }
                }

                // Outside the monitor: the upstream read may block until a close handler runs, and close() needs the monitor.
                // Re-check: a concurrent close() may be what let the upstream read return.
                return iter.hasNext() && !closed;
            }

            @Override
            public T next() {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Open (create/truncate) the file before pulling, as hasNext() does: a direct next() on an empty stream
                // must not leave a previous run's content behind.
                if (!initialized) {
                    synchronized (lock) {
                        if (closed) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (!initialized) {
                            init();
                        }
                    }
                }

                // Pulled outside the monitor (see hasNext()).
                final T next = iter.next();

                synchronized (lock) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    try {
                        write.accept(next, bw);

                        // The callback closed this stream (same thread, reentrant lock) and released bw. It has already
                        // written the element, so return it - as an element hasNext() reported before close() is returned
                        // elsewhere - and skip only the line separator.
                        if (closed) {
                            return next;
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                            bw.flush();
                        }
                    } catch (final IOException e) {
                        throw toRuntimeException(e);
                    }
                }

                return next;
            }

            /**
             * @throws UncheckedIOException if flushing buffered output fails.
             */
            @Override
            public void closeResource() throws UncheckedIOException {
                synchronized (lock) {
                    closed = true;

                    if (writer != null) {
                        Throwable primaryFailure = null;

                        try {
                            if (bw != null) {
                                flushAndRecycle(bw, true, null);
                            }
                        } catch (final IOException e) {
                            primaryFailure = new UncheckedIOException(e);
                            throw (UncheckedIOException) primaryFailure;
                        } catch (final Throwable e) {
                            primaryFailure = e;
                            throw e;
                        } finally {
                            final Writer toClose = writer;
                            writer = null;
                            bw = null;

                            if (primaryFailure != null) {
                                closeAfterFailure(toClose, primaryFailure);
                            } else {
                                IOUtil.close(toClose);
                            }
                        }
                    }
                }
            }

            private void init() {
                // Mark initialized only once the file is open: after a failed open (e.g. the output is a directory) a
                // later hasNext()/next() retries - and fails again with the same descriptive exception - instead of
                // writing to a null writer.
                if (writer == null) {
                    writer = IOUtil.newFileWriter(output);
                }

                bw = Objectory.createBufferedWriter(writer);
                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<T> onEachSave(final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private final Iterator<T> iter = iteratorEx();
            // A private lock, not this iterator's monitor: a parallel stream built on this iterator holds that monitor while
            // a worker waits in hasNext() for the source, so close() would wait for the source's next element (or forever).
            private final Object lock = new Object();
            private Writer bw = null;
            private boolean isBufferedWriter = false;
            private volatile boolean initialized = false; // written last by init()
            // Set by closeResource(): an iterator obtained before close() reports no further elements instead of
            // pulling another source element and failing on the released writer.
            private volatile boolean closed = false;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                // Outside the monitor: the upstream read may block until a close handler runs, and close() needs the monitor.
                // Re-check: a concurrent close() may be what let the upstream read return.
                return iter.hasNext() && !closed;
            }

            @Override
            public T next() {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Pulled outside the monitor (see hasNext()).
                final T next = iter.next();

                synchronized (lock) {
                    if (closed) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (!initialized) {
                        init();
                    }

                    try {
                        write.accept(next, bw);

                        // The callback closed this stream (same thread, reentrant lock) and released bw. It has already
                        // written the element, so return it - as an element hasNext() reported before close() is returned
                        // elsewhere - and skip only the line separator.
                        if (closed) {
                            return next;
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                            bw.flush();
                        }
                    } catch (final IOException e) {
                        throw toRuntimeException(e);
                    }
                }

                return next;
            }

            /**
             * @throws UncheckedIOException if flushing buffered output fails.
             */
            @Override
            public void closeResource() throws UncheckedIOException {
                synchronized (lock) {
                    closed = true;

                    if (bw != null) {
                        final Writer toFlush = bw;
                        bw = null;

                        try {
                            flushAndRecycle(toFlush, !isBufferedWriter, null);
                        } catch (final IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                }
            }

            private void init() {
                isBufferedWriter = output instanceof java.io.BufferedWriter;
                bw = isBufferedWriter ? output : Objectory.createBufferedWriter(output);
                initialized = true;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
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
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        return persist(TO_LINE_OF_STRING, output);
    }

    @Override
    public long persist(final String header, final String tail, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        return persist(header, tail, TO_LINE_OF_STRING, output);
    }

    @Override
    public long persist(final Function<? super T, String> toLine, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return persist(header, tail, toLine, writer);
        } catch (final Throwable e) {
            // Opening the file can fail before the Writer overload owns (and closes) this stream, and flushing/closing
            // the writer can fail as well: neither close failure may replace the primary failure.
            final Writer toClose = writer;
            writer = null; // closed here, not again in the finally below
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

    @Override
    public long persist(final Function<? super T, String> toLine, final OutputStream output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        // deep review 2026-11-30 G13: delegates like the File and Writer overloads; this was a copy of the overload below.
        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final OutputStream output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        BufferedWriter bw = null;

        try {
            bw = Objectory.createBufferedWriter(output);
            return persist(header, tail, toLine, bw);
        } catch (final Throwable e) {
            // The writer is still flushed and recycled, but that must not replace the primary failure either.
            final BufferedWriter toRecycle = bw;
            bw = null; // recycled here, not again in the finally below
            recycleAfterFailure(toRecycle, e);
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                if (bw != null) {
                    Objectory.recycle(bw);
                }
            } finally {
                close();
            }
        }

    }

    @Override
    public long persist(final Function<? super T, String> toLine, final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        return persist(null, null, toLine, output);
    }

    @Override
    public long persist(final String header, final String tail, final Function<? super T, String> toLine, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(toLine, cs.toLine);
        checkArgNotNull(output, cs.output);

        try {
            final boolean isBufferedWriter = IOUtil.isBufferedWriter(output);
            final Writer bw = isBufferedWriter ? output : Objectory.createBufferedWriter(output); //NOSONAR
            long cnt = 0;
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                if (header != null) {
                    bw.write(header);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }

                while (iter.hasNext()) {
                    final String line = toLine.apply(iter.next());
                    bw.write(line == null ? Strings.NULL : line);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                        bw.flush();
                    }
                }

                if (tail != null) {
                    bw.write(tail);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                flushAndRecycle(bw, !isBufferedWriter, primaryFailure);
            }

            return cnt;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long persist(final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);

        return persist(null, null, write, output);
    }

    @Override
    public long persist(final String header, final String tail, final Throwables.BiConsumer<? super T, Writer, IOException> write, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);

        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return persist(header, tail, write, writer);
        } catch (final Throwable e) {
            // Opening the file can fail before the Writer overload owns (and closes) this stream, and flushing/closing
            // the writer can fail as well: neither close failure may replace the primary failure.
            final Writer toClose = writer;
            writer = null; // closed here, not again in the finally below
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

    @Override
    public long persist(final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);

        return persist(null, null, write, output);
    }

    @Override
    public long persist(final String header, final String tail, final Throwables.BiConsumer<? super T, Writer, IOException> write, final Writer output)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(write, cs.write);
        checkArgNotNull(output, cs.output);

        try {
            final boolean isBufferedWriter = IOUtil.isBufferedWriter(output);
            final Writer bw = isBufferedWriter ? output : Objectory.createBufferedWriter(output); //NOSONAR
            long cnt = 0;
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                if (header != null) {
                    bw.write(header);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }

                while (iter.hasNext()) {
                    write.accept(iter.next(), bw);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                        bw.flush();
                    }
                }

                if (tail != null) {
                    bw.write(tail);
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }

            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                flushAndRecycle(bw, !isBufferedWriter, primaryFailure);
            }

            return cnt;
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

                            if (iter.hasNext()) {
                                final long remainingMillis = batchIntervalInMillis - (System.nanoTime() - batchDoneAt) / 1_000_000L;

                                if (remainingMillis > 0) {
                                    N.sleepUninterruptibly(remainingMillis);
                                }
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
                    if (e != e2) {
                        e.addSuppressed(e2);
                    }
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

        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return persistToCsv(writer);
        } catch (final Throwable e) {
            // Opening the file can fail before the Writer overload owns (and closes) this stream, and flushing/closing
            // the writer can fail as well: neither close failure may replace the primary failure.
            final Writer toClose = writer;
            writer = null; // closed here, not again in the finally below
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

    @Override
    public long persistToCsv(final Collection<String> headers, final File output)
            throws IllegalStateException, IllegalArgumentException, UncheckedIOException, IOException {
        assertNotClosed();

        checkArgNotEmpty(headers, cs.csvHeaders);
        checkArgNotNull(output, cs.output);

        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return persistToCsv(headers, writer);
        } catch (final Throwable e) {
            // Opening the file can fail before the Writer overload owns (and closes) this stream, and flushing/closing
            // the writer can fail as well: neither close failure may replace the primary failure.
            final Writer toClose = writer;
            writer = null; // closed here, not again in the finally below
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

    @Override
    public long persistToCsv(final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        BufferedCsvWriter bw = null;

        try {
            bw = Objectory.createBufferedCsvWriter(output);
            return persistToCsv(bw);
        } catch (final Throwable e) {
            // The writer is still flushed and recycled, but that must not replace the primary failure either.
            final BufferedCsvWriter toRecycle = bw;
            bw = null; // recycled here, not again in the finally below
            recycleAfterFailure(toRecycle, e);
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                if (bw != null) {
                    Objectory.recycle(bw);
                }
            } finally {
                close();
            }
        }
    }

    @Override
    public long persistToCsv(final Collection<String> headers, final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotEmpty(headers, cs.csvHeaders);
        checkArgNotNull(output, cs.output);

        BufferedCsvWriter bw = null;

        try {
            bw = Objectory.createBufferedCsvWriter(output);
            return persistToCsv(headers, bw);
        } catch (final Throwable e) {
            // The writer is still flushed and recycled, but that must not replace the primary failure either.
            final BufferedCsvWriter toRecycle = bw;
            bw = null; // recycled here, not again in the finally below
            recycleAfterFailure(toRecycle, e);
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                if (bw != null) {
                    Objectory.recycle(bw);
                }
            } finally {
                close();
            }
        }
    }

    @Override
    public long persistToCsv(final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        return persistToCsv(null, output, true);
    }

    @Override
    public long persistToCsv(final Collection<String> csvHeaders, final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        return persistToCsv(csvHeaders, output, false);
    }

    private long persistToCsv(final Collection<String> csvHeaders, final Writer output, final boolean canCsvHeadersBeEmpty)
            throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        if (!canCsvHeadersBeEmpty) {
            checkArgNotEmpty(csvHeaders, cs.csvHeaders);
        }

        checkArgNotNull(output, cs.output);

        try {
            final List<Object> headers = N.newArrayList(csvHeaders);
            final boolean isBufferedWriter = output instanceof BufferedCsvWriter;
            final BufferedCsvWriter bw = isBufferedWriter ? (BufferedCsvWriter) output : Objectory.createBufferedCsvWriter(output);

            final char separator = SK._COMMA;
            long cnt = 0;
            T next = null;
            Class<?> cls = null;
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                if (iter.hasNext()) {
                    cnt++;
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

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, headers.get(i));
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            propInfo = propInfos[i];

                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, propInfo.jsonXmlType, propInfo.getPropValue(next));
                        }

                        // A later row may be of another bean class (e.g. sibling subclasses in a Stream<Animal>), so the
                        // header properties are resolved per row class - each row is read through its own class's
                        // accessors - and a row is rejected only if its class lacks a header property.
                        final Class<?> firstCls = cls;
                        Map<Class<?>, PropInfo[]> propInfosByClass = null;
                        Class<?> rowCls = cls;
                        PropInfo[] rowPropInfos = propInfos;

                        while (iter.hasNext()) {
                            next = checkCsvRowType(iter.next(), Object.class, cnt + 1);

                            if (next.getClass() != rowCls) {
                                rowCls = next.getClass();

                                if (propInfosByClass == null) {
                                    propInfosByClass = new HashMap<>();
                                    propInfosByClass.put(firstCls, propInfos);
                                }

                                rowPropInfos = propInfosByClass.get(rowCls);

                                if (rowPropInfos == null) {
                                    rowPropInfos = getCsvBeanRowPropInfos(rowCls, headers, firstCls, cnt + 1);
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

                            if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                                bw.flush();
                            }
                        }
                    } else if (next instanceof Map) {
                        Map<Object, Object> row = (Map<Object, Object>) next;

                        if (N.isEmpty(headers)) {
                            headers.addAll(row.keySet());
                        }

                        final int headSize = headers.size();

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, headers.get(i));
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, row.get(headers.get(i)));
                        }

                        while (iter.hasNext()) {
                            row = (Map<Object, Object>) checkCsvRowType(iter.next(), Map.class, cnt + 1);

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, row.get(headers.get(i)));
                            }

                            if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                                bw.flush();
                            }
                        }
                    } else if (N.notEmpty(headers) && next instanceof Collection) {
                        final int headSize = headers.size();
                        Collection<Object> row = (Collection<Object>) next;

                        checkCsvRowSize(row.size(), headSize, cnt);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, headers.get(i));
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        Iterator<Object> rowIter = row.iterator();

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, rowIter.next());
                        }

                        while (iter.hasNext()) {
                            row = (Collection<Object>) checkCsvRowType(iter.next(), Collection.class, cnt + 1);
                            checkCsvRowSize(row.size(), headSize, cnt + 1);
                            rowIter = row.iterator();

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, rowIter.next());
                            }

                            if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                                bw.flush();
                            }
                        }
                    } else if (N.notEmpty(headers) && next instanceof Object[] row) {
                        final int headSize = headers.size();
                        checkCsvRowSize(row.length, headSize, cnt);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, headers.get(i));
                        }

                        bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                        for (int i = 0; i < headSize; i++) {
                            if (i > 0) {
                                bw.write(separator);
                            }

                            CsvUtil.writeField(bw, null, row[i]);
                        }

                        while (iter.hasNext()) {
                            row = (Object[]) checkCsvRowType(iter.next(), Object[].class, cnt + 1);
                            checkCsvRowSize(row.length, headSize, cnt + 1);

                            bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                            for (int i = 0; i < headSize; i++) {
                                if (i > 0) {
                                    bw.write(separator);
                                }

                                CsvUtil.writeField(bw, null, row[i]);
                            }

                            if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                                bw.flush();
                            }
                        }
                    } else {
                        throw new IllegalArgumentException(
                                cls + " is not supported for CSV format. Use bean/Map rows, or Collection/Object[] rows with explicit headers");
                    }
                } else if (N.notEmpty(headers)) {
                    final int headSize = headers.size();

                    for (int i = 0; i < headSize; i++) {
                        if (i > 0) {
                            bw.write(separator);
                        }

                        CsvUtil.writeField(bw, null, headers.get(i));
                    }
                }
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                flushAndRecycle(bw, !isBufferedWriter, primaryFailure);
            }

            return cnt;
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

        Writer writer = null;

        try {
            writer = IOUtil.newFileWriter(output);
            return persistToJson(writer);
        } catch (final Throwable e) {
            // Opening the file can fail before the Writer overload owns (and closes) this stream, and flushing/closing
            // the writer can fail as well: neither close failure may replace the primary failure.
            final Writer toClose = writer;
            writer = null; // closed here, not again in the finally below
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

    @Override
    public long persistToJson(final OutputStream output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        BufferedJsonWriter bw = null;

        try {
            bw = Objectory.createBufferedJsonWriter(output);
            return persistToJson(bw);
        } catch (final Throwable e) {
            // The writer is still flushed and recycled, but that must not replace the primary failure either.
            final BufferedJsonWriter toRecycle = bw;
            bw = null; // recycled here, not again in the finally below
            recycleAfterFailure(toRecycle, e);
            closeAfterFailure(e);
            throw e;
        } finally {
            try {
                if (bw != null) {
                    Objectory.recycle(bw);
                }
            } finally {
                close();
            }
        }
    }

    @Override
    public long persistToJson(final Writer output) throws IllegalStateException, IllegalArgumentException, IOException {
        assertNotClosed();

        checkArgNotNull(output, cs.output);

        try {
            final boolean isBufferedWriter = output instanceof BufferedJsonWriter;
            final BufferedJsonWriter bw = isBufferedWriter ? (BufferedJsonWriter) output : Objectory.createBufferedJsonWriter(output); // NOSONAR

            long cnt = 0;
            Throwable primaryFailure = null;

            try {
                @SuppressWarnings("resource")
                final Iterator<T> iter = iteratorEx();

                bw.write("[");

                while (iter.hasNext()) {
                    if (cnt > 0) {
                        bw.write(SK._COMMA);
                    }

                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                    writeJsonArrayElement(bw, iter.next());

                    if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                        bw.flush();
                    }
                }

                bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                bw.write("]");
            } catch (final Throwable e) {
                primaryFailure = e;
                throw e;
            } finally {
                flushAndRecycle(bw, !isBufferedWriter, primaryFailure);
            }

            return cnt;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Final flush (and, for a writer created by the terminal itself, recycle) of the {@code persist*(..., Writer)}
     * terminals. It also runs after a failure of the write loop, so that the lines written before the failure still
     * reach the target, but then a flush or recycle failure must not replace the primary failure (for example the
     * {@code toLine} mapper's exception): it is added to {@code primaryFailure} as a suppressed exception instead, as
     * {@code closeAfterFailure} does for a failing close handler.
     *
     * @param writer the writer to flush
     * @param recycle whether {@code writer} was created by the terminal and must be returned to the {@code Objectory} pool
     * @param primaryFailure the failure of the write loop, or {@code null} if it completed normally
     * @throws IOException if {@code primaryFailure} is {@code null} and flushing fails
     */
    private static void flushAndRecycle(final Writer writer, final boolean recycle, final Throwable primaryFailure) throws IOException {
        if (primaryFailure == null) {
            try {
                writer.flush();
            } catch (final Throwable flushFailure) {
                // A failed flush leaves the unwritten characters buffered, so the recycle retries the write and usually
                // fails again: its UncheckedIOException must not replace the IOException of the flush itself.
                if (recycle) {
                    recycleAfterFailure((BufferedWriter) writer, flushFailure);
                }

                throw flushFailure;
            }

            if (recycle) {
                Objectory.recycle((BufferedWriter) writer);
            }

            return;
        }

        try {
            writer.flush();
        } catch (final Throwable flushFailure) { // NOSONAR
            addSuppressedTo(primaryFailure, flushFailure);
        }

        if (recycle) {
            try {
                Objectory.recycle((BufferedWriter) writer);
            } catch (final Throwable recycleFailure) { // NOSONAR
                addSuppressedTo(primaryFailure, recycleFailure);
            }
        }
    }

    private static void recycleAfterFailure(final BufferedWriter writer, final Throwable primaryFailure) {
        if (writer != null) {
            try {
                Objectory.recycle(writer);
            } catch (final Throwable recycleFailure) { // NOSONAR
                addSuppressedTo(primaryFailure, recycleFailure);
            }
        }
    }

    private static void addSuppressedTo(final Throwable primaryFailure, final Throwable secondaryFailure) {
        if (secondaryFailure != primaryFailure) {
            primaryFailure.addSuppressed(secondaryFailure);
        }
    }

    /** Default configuration for writing one element in JSON value position. */
    private static final JsonSerConfig JSON_ELEMENT_SER_CONFIG = JsonSerConfig.create();

    /**
     * Writes one element in JSON <i>value</i> position, i.e. as it would appear inside a JSON array.
     *
     * <p>This cannot use {@code N.toJson(Object, Writer)}: that is the <i>root document</i> entry point,
     * and its root-scalar shortcut deliberately writes a {@code String}, {@code Character} or date
     * unquoted and unescaped, and a {@code null} as nothing at all. That contract is correct for a root
     * value but produces unparseable text inside the {@code [...]} array written here - a quote or a
     * comma in an element would corrupt the document and a {@code null} element would disappear.
     * Routing scalars through {@link Type#serializeTo} applies the same quoting and escaping the JSON
     * serializer uses for a nested value, so the result matches
     * {@code N.toJson(aCollectionOfTheSameElements)} exactly.
     *
     * @param bw the writer to write to
     * @param element the element to write; may be {@code null}
     * @throws IOException if writing the JSON representation of {@code element} to {@code bw} fails
     */
    private static void writeJsonArrayElement(final BufferedJsonWriter bw, final Object element) throws IOException {
        if (element == null) {
            bw.write("null");
            return;
        }

        @SuppressWarnings("unchecked")
        final Type<Object> type = (Type<Object>) N.typeOf(element.getClass());

        if (type.isSerializable()) {
            type.serializeTo(bw, element, JSON_ELEMENT_SER_CONFIG);
        } else {
            // Beans, Maps, Collections and arrays are already written correctly by the parser;
            // unwrap IOException from UncheckedIOException so persistToJson propagates the declared IOException.
            try {
                N.toJson(element, bw);
            } catch (final UncheckedIOException e) {
                if (e.getCause() instanceof IOException ioe) {
                    throw ioe;
                }

                throw e;
            }
        }
    }

    @Override
    public <U> Stream<Pair<T, U>> crossJoin(final Collection<? extends U> b) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return crossJoin(b, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> crossJoin(final Collection<? extends U> b, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(function, cs.function);

        return flatMapInEncounterOrder(t -> Stream.of(b).map(u -> function.apply(t, u)));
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

    @Override
    public <U, R> Stream<R> crossJoin(final Stream<? extends U> b, final BiFunction<? super T, ? super U, ? extends R> function)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "stream 'b' cannot be null");
        checkArgNotNull(function, cs.function);
        checkJoinPartner(b);

        //noinspection resource
        return flatMapInEncounterOrder(new Function<T, Stream<R>>() {
            private volatile List<U> c = null;

            @Override
            public Stream<R> apply(final T t) {
                if (c == null) {
                    synchronized (this) { // lock the private function instance, never the caller's stream
                        if (c == null) {
                            c = (List<U>) b.toList();
                        }
                    }
                }

                return Stream.of(c).map(u -> function.apply(t, u));
            }
        }).onClose(newCloseHandler(b));
    }

    /**
     * {@code flatMap} for the sequential-only {@code crossJoin} overloads. A parallel {@code flatMap} emits the joined
     * elements in completion order, so on a parallel stream the flattening runs on the sequential view and this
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
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

        return innerJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> innerJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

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

        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            rightKeyMap = ListMultimap.fromCollection(b, rightKeyExtractor);
                        }
                    }
                }

                return Stream.of(rightKeyMap.get(leftKeyExtractor.apply(t))).map(u -> function.apply(t, u));
            }
        });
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

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            rightKeyMap = ((Stream<U>) b).sequential().toMultimap(Fn.from(rightKeyExtractor));
                        }
                    }
                }

                return Stream.of(rightKeyMap.get(leftKeyExtractor.apply(t))).map(u -> function.apply(t, u));
            }
        }).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> innerJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);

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
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

        return fullJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> fullJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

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

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        // Snapshot b once lazily so collections whose iterator materializes fresh wrapper instances per pass
        // (e.g. EnumMap.entrySet() / IdentityHashMap.entrySet()) keep stable identity in joinedRights; copied by iteration,
        // not toArray(), so the snapshot holds the live entries.
        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<Object, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            List<U> c = holder.value();
                            if (c == null) {
                                c = copyByIteration(b);
                                holder.setValue(c);
                            }
                            rightKeyMap = ListMultimap.fromCollection(c, rightKeyExtractor);
                        }
                    }
                }

                final List<U> values = rightKeyMap.get(leftKeyExtractor.apply(t));

                return N.isEmpty(values) ? Stream.of(function.apply(t, null)) : Stream.of(values).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return function.apply(t, u);
                });
            }
        }).append(deferTail(() -> {
            final List<U> rights = holder.value();

            if (rights == null) {
                // No left element was processed, so nothing was joined and no identity snapshot is needed: stream b itself
                // instead of copying all of it first.
                return Stream.of(b).map(u -> function.apply(null, u));
            }

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        }));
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

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<Object, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            List<U> c = holder.value();
                            if (c == null) {
                                c = ((Stream<U>) b).toList();
                                holder.setValue(c);
                            }
                            rightKeyMap = ListMultimap.fromCollection(c, rightKeyExtractor);
                        }
                    }
                }

                final List<U> values = rightKeyMap.get(leftKeyExtractor.apply(t));

                return N.isEmpty(values) ? Stream.of(function.apply(t, null)) : Stream.of(values).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return function.apply(t, u);
                });
            }
        }).append(deferTail(() -> {
            // The right side is materialized lazily by the mapper; when this (left) stream was empty
            // the mapper never ran, so consume b here to keep the documented join semantics. Built only when
            // traversal reaches the tail (see deferTail): closing the result early does not consume b.
            final List<U> rights = holder.value() != null ? holder.value() : ((Stream<U>) b).toList();

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        })).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> fullJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);

        return fullJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> fullJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile List<U> rightList = null;

            @Override
            public Stream<R> apply(final T t) {
                List<U> rights = rightList;
                if (rights == null) {
                    synchronized (this) {
                        rights = rightList;
                        if (rights == null) {
                            rights = copyByIteration(b);
                            holder.setValue(rights);
                            rightList = rights;
                        }
                    }
                }

                return Stream.of(rights).filter(u -> predicate.test(t, u)).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return (R) function.apply(t, u);
                }).appendIfEmpty(() -> Stream.of(t).map(tt -> function.apply(t, null)));
            }
        }).append(deferTail(() -> {
            final List<U> rights = holder.value();

            if (rights == null) {
                // No left element was processed, so nothing was joined and no identity snapshot is needed: stream b itself
                // instead of copying all of it first.
                return Stream.of(b).map(u -> function.apply(null, u));
            }

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        }));
    }

    @Override
    public <U, K> Stream<Pair<T, U>> leftJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

        return leftJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> leftJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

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

        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            rightKeyMap = ListMultimap.fromCollection(b, rightKeyExtractor);
                        }
                    }
                }

                final List<U> values = rightKeyMap.get(leftKeyExtractor.apply(t));

                return N.isEmpty(values) ? Stream.of(function.apply(t, null)) : Stream.of(values).map(u -> function.apply(t, u));
            }
        });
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

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            rightKeyMap = ((Stream<U>) b).sequential().toMultimap(Fn.from(rightKeyExtractor));
                        }
                    }
                }

                final List<U> values = rightKeyMap.get(leftKeyExtractor.apply(t));

                return N.isEmpty(values) ? Stream.of(function.apply(t, null)) : Stream.of(values).map(u -> function.apply(t, u));
            }
        }).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> leftJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);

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
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

        return rightJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, T>> rightJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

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

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            List<U> c = holder.value();
                            if (c == null) {
                                c = copyByIteration(b);
                                holder.setValue(c);
                            }
                            rightKeyMap = ListMultimap.fromCollection(c, rightKeyExtractor);
                        }
                    }
                }

                return Stream.of(rightKeyMap.get(leftKeyExtractor.apply(t))).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return function.apply(t, u);
                });
            }
        }).append(deferTail(() -> {
            final List<U> rights = holder.value();

            if (rights == null) {
                // No left element was processed, so nothing was joined and no identity snapshot is needed: stream b itself
                // instead of copying all of it first.
                return Stream.of(b).map(u -> function.apply(null, u));
            }

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        }));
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

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile ListMultimap<K, U> rightKeyMap = null;

            @Override
            public Stream<R> apply(final T t) {
                if (rightKeyMap == null) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (rightKeyMap == null) {
                            List<U> c = holder.value();
                            if (c == null) {
                                c = ((Stream<U>) b).toList();
                                holder.setValue(c);
                            }
                            rightKeyMap = ListMultimap.fromCollection(c, rightKeyExtractor);
                        }
                    }
                }

                return Stream.of(rightKeyMap.get(leftKeyExtractor.apply(t))).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return function.apply(t, u);
                });
            }
        }).append(deferTail(() -> {
            // The right side is materialized lazily by the mapper; when this (left) stream was empty
            // the mapper never ran, so consume b here to keep the documented join semantics. Built only when
            // traversal reaches the tail (see deferTail): closing the result early does not consume b.
            final List<U> rights = holder.value() != null ? holder.value() : ((Stream<U>) b).toList();

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        })).onClose(newCloseHandler(b));
    }

    @Override
    public <U> Stream<Pair<T, U>> rightJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);

        return rightJoin(b, predicate, Fn.pair());
    }

    @Override
    public <U, R> Stream<R> rightJoin(final Collection<? extends U> b, final BiPredicate<? super T, ? super U> predicate,
            final BiFunction<? super T, ? super U, ? extends R> function) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(function, cs.function);

        final boolean isParallelStream = isParallel();
        final Map<U, U> joinedRights = new IdentityHashMap<>();
        final Holder<List<U>> holder = new Holder<>();

        //noinspection resource
        return flatMap(new Function<T, Stream<R>>() {
            private volatile List<U> rightList = null;

            @Override
            public Stream<R> apply(final T t) {
                List<U> rights = rightList;
                if (rights == null) {
                    synchronized (this) {
                        rights = rightList;
                        if (rights == null) {
                            rights = copyByIteration(b);
                            holder.setValue(rights);
                            rightList = rights;
                        }
                    }
                }

                return Stream.of(rights).filter(u -> predicate.test(t, u)).map(u -> {
                    if (isParallelStream) {
                        synchronized (joinedRights) {
                            joinedRights.put(u, u);
                        }
                    } else {
                        joinedRights.put(u, u);
                    }

                    return (R) function.apply(t, u);
                });
            }
        }).append(deferTail(() -> {
            final List<U> rights = holder.value();

            if (rights == null) {
                // No left element was processed, so nothing was joined and no identity snapshot is needed: stream b itself
                // instead of copying all of it first.
                return Stream.of(b).map(u -> function.apply(null, u));
            }

            return Stream.of(rights).filter(u -> !joinedRights.containsKey(u)).map(u -> function.apply(null, u));
        }));
    }

    @Override
    public <U, K> Stream<Pair<T, List<U>>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

        return groupJoin(b, leftKeyExtractor, rightKeyExtractor, Fn.pair());
    }

    @Override
    public <K> Stream<Pair<T, List<T>>> groupJoin(final Collection<? extends T> b, final Function<? super T, ? extends K> keyMapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(keyMapper, cs.keyMapper);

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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, List<U>> map = null;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                final List<U> val = map.get(leftKeyExtractor.apply(t));

                return function.apply(t, Objects.requireNonNullElseGet(val, Suppliers.ofList()));
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = groupRightSide(b.iterator(), rightKeyExtractor, Collectors.<U> toList());
                            initialized = true;
                        }
                    }
                }
            }
        };

        return map(mapper);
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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, List<U>> map = null;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                final List<U> val = map.get(leftKeyExtractor.apply(t));

                return function.apply(t, Objects.requireNonNullElseGet(val, Suppliers.ofList()));
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = groupRightSide((Stream<U>) b, rightKeyExtractor, Collectors.<U> toList());
                            initialized = true;
                        }
                    }
                }
            }
        };

        //noinspection resource
        return map(mapper).onClose(newCloseHandler(b));
    }

    @Override
    public <U, K> Stream<Pair<T, U>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final BinaryOperator<U> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, U> map = null;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                // An absent key and a key mapped to null are indistinguishable to 'func' here (both hand it
                // null), so a containsKey() probe would only cost a second lookup.
                final U val = map.get(leftKeyExtractor.apply(t));

                return function.apply(t, val);
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = Stream.of(b).toMap(Fn.from(rightKeyExtractor), Fn.<U> identity(), mergeFunction);
                            initialized = true;
                        }
                    }
                }
            }
        };

        return map(mapper);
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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, U> map = null;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                // An absent key and a key mapped to null are indistinguishable to 'func' here (both hand it
                // null), so a containsKey() probe would only cost a second lookup.
                final U val = map.get(leftKeyExtractor.apply(t));

                return function.apply(t, val);
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = b.sequential().toMap(Fn.from(rightKeyExtractor), Fn.identity(), mergeFunction);
                            initialized = true;
                        }
                    }
                }
            }
        };

        //noinspection resource
        return map(mapper).onClose(newCloseHandler(b));
    }

    @Override
    public <U, K, D> Stream<Pair<T, D>> groupJoin(final Collection<? extends U> b, final Function<? super T, ? extends K> leftKeyExtractor,
            final Function<? super U, ? extends K> rightKeyExtractor, final Collector<? super U, ?, D> downstream)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(leftKeyExtractor, cs.leftKeyExtractor);
        checkArgNotNull(rightKeyExtractor, cs.rightKeyExtractor);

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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, D> map = null;
            private Supplier<Object> emptySupplier = null;
            private Function<Object, D> emptyFinisher = null;
            private boolean emptyIdentityFinish = false;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                final K key = leftKeyExtractor.apply(t);

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                final D val = map.get(key);

                if (val == null && !map.containsKey(key)) {
                    // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                    // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                    final D emptyVal = emptyIdentityFinish ? (D) emptySupplier.get() : emptyFinisher.apply(emptySupplier.get());
                    return function.apply(t, emptyVal);
                } else {
                    return function.apply(t, val);
                }
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = groupRightSide(b.iterator(), rightKeyExtractor, downstream);
                            emptySupplier = (Supplier<Object>) downstream.supplier();
                            emptyIdentityFinish = isIdentityFinish(downstream);
                            emptyFinisher = emptyIdentityFinish ? null : (Function<Object, D>) downstream.finisher();
                            // Written last: this volatile write publishes the three plain fields above.
                            initialized = true;
                        }
                    }
                }
            }
        };

        return map(mapper);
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

        final Function<T, R> mapper = new Function<>() {
            private volatile boolean initialized = false;
            private volatile Map<K, D> map = null;
            private Supplier<Object> emptySupplier = null;
            private Function<Object, D> emptyFinisher = null;
            private boolean emptyIdentityFinish = false;

            @Override
            public R apply(final T t) {
                if (!initialized) {
                    init();
                }

                final K key = leftKeyExtractor.apply(t);

                // Local, not a field: this mapper instance is shared across parallel worker threads.
                final D val = map.get(key);

                if (val == null && !map.containsKey(key)) {
                    // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                    // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                    final D emptyVal = emptyIdentityFinish ? (D) emptySupplier.get() : emptyFinisher.apply(emptySupplier.get());
                    return function.apply(t, emptyVal);
                } else {
                    return function.apply(t, val);
                }
            }

            private void init() {
                if (!initialized) {
                    synchronized (this) { // lock the private function instance, never a caller-supplied object
                        if (!initialized) {
                            map = groupRightSide((Stream<U>) b, rightKeyExtractor, downstream);
                            emptySupplier = (Supplier<Object>) downstream.supplier();
                            emptyIdentityFinish = isIdentityFinish(downstream);
                            emptyFinisher = emptyIdentityFinish ? null : (Function<Object, D>) downstream.finisher();
                            // Written last: this volatile write publishes the three plain fields above.
                            initialized = true;
                        }
                    }
                }
            }
        };

        //noinspection resource
        return map(mapper).onClose(newCloseHandler(b));
    }

    /**
     * Copies {@code c} by iterating it, so the copy holds exactly the instances its iterator hands out. Unlike
     * {@code new ArrayList<>(c)}, which goes through {@code c.toArray()}, this keeps the live entries of
     * {@code EnumMap.entrySet()} / {@code IdentityHashMap.entrySet()} (whose {@code toArray()} returns detached
     * {@code SimpleEntry} copies), so {@code Map.Entry.setValue} in a join function still writes through.
     */
    static <U> List<U> copyByIteration(final Collection<? extends U> c) {
        final List<U> list = new ArrayList<>(c.size());

        for (final U u : c) {
            list.add(u);
        }

        return list;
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
     * Builds the right-side index of a {@code groupJoin} over a stream, closing {@code b} afterwards like the
     * terminal {@code groupTo} this replaces did. A failure of the grouping (the right key extractor, the downstream
     * collector or {@code b}'s own upstream) wins over a failing close handler of {@code b}, which is added to it as
     * a suppressed exception.
     *
     * @see #groupRightSide(Iterator, Function, Collector)
     */
    static <U, K, D> Map<K, D> groupRightSide(final Stream<U> b, final Function<? super U, ? extends K> keyExtractor,
            final Collector<? super U, ?, D> downstream) {
        try {
            return groupRightSide(b.iteratorEx(), keyExtractor, downstream);
        } catch (final Throwable e) { // NOSONAR
            // let the primary failure win over a close failure of b (LST/C-114 at a site the C-011 rewrite created); the
            // other *Join(Stream) paths get this from the terminal they run on b (toMultimap/toList/toMap).
            b.closeAfterFailure(e);
            throw e;
        } finally {
            b.close();
        }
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
    @SuppressWarnings("unchecked")
    static <U, K, D> Map<K, D> groupRightSide(final Iterator<? extends U> iterator, final Function<? super U, ? extends K> keyExtractor,
            final Collector<? super U, ?, D> downstream) {
        final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
        final BiConsumer<Object, ? super U> downstreamAccumulator = (BiConsumer<Object, ? super U>) downstream.accumulator();
        final Map<K, Object> result = new HashMap<>();
        K key = null;
        Object container = null;
        U next = null;

        while (iterator.hasNext()) {
            next = iterator.next();
            key = keyExtractor.apply(next);

            if ((container = result.get(key)) == null) {
                container = downstreamSupplier.get();
                result.put(key, container);
            }

            downstreamAccumulator.accept(container, next);
        }

        if (!isIdentityFinish(downstream)) {
            final Function<Object, Object> downstreamFinisher = (Function<Object, Object>) downstream.finisher();

            result.replaceAll((k, v) -> downstreamFinisher.apply(v));
        }

        return (Map<K, D>) result;
    }

    @Override
    public <U> Stream<Pair<T, List<U>>> joinByRange(final Iterator<U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Iterator 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);

        final Function<T, Pair<T, List<U>>> mapper = new Function<>() {
            private final Iterator<U> iter = b;
            private final U none = (U) NONE;
            private U next = none;

            @Override
            public Pair<T, List<U>> apply(final T t) {
                final List<U> list = new ArrayList<>();

                if (next == none) {
                    if (iter.hasNext()) {
                        next = iter.next();
                    } else {
                        return Pair.of(t, list);
                    }
                }

                while (predicate.test(t, next)) {
                    list.add(next);

                    if (iter.hasNext()) {
                        next = iter.next();
                    } else {
                        next = none;
                        break;
                    }
                }

                return Pair.of(t, list);
            }
        };

        if (isParallel()) {
            //noinspection resource
            return sequential().map(mapper).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return map(mapper);
        }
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

        final Function<T, R> mapper = new Function<>() {
            private final Iterator<U> iter = b;
            private final U none = (U) NONE;
            private U next = none;

            @Override
            public R apply(final T t) {
                final Object container = supplier.get();

                if (next == none) {
                    if (iter.hasNext()) {
                        next = iter.next();
                    } else {
                        // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                        // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                        return function.apply(t, identityFinish ? (D) container : finisher.apply(container));
                    }
                }

                while (predicate.test(t, next)) {
                    accumulator.accept(container, next);

                    if (iter.hasNext()) {
                        next = iter.next();
                    } else {
                        next = none;
                        break;
                    }
                }

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return function.apply(t, identityFinish ? (D) container : finisher.apply(container));
            }
        };

        if (isParallel()) {
            //noinspection resource
            return sequential().map(mapper).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return map(mapper);
        }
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
        final U none = (U) NONE;
        final Holder<U> nextValueHolder = Holder.of(none);

        final Function<T, R> mapper = new Function<>() {
            private final Iterator<U> iter = b;
            private U next = none;

            @Override
            public R apply(final T t) {
                final Object container = supplier.get();

                if (next == none) {
                    if (iter.hasNext()) {
                        next = iter.next();
                        nextValueHolder.setValue(next);
                    } else {
                        // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                        // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                        return function.apply(t, identityFinish ? (D) container : finisher.apply(container));
                    }
                }

                // nextValueHolder always mirrors next (set right after every fetch), so a predicate or accumulator failure
                // leaves the lookahead element for a retry and for the unjoined tail; an element whose accumulator.accept
                // threw stays the lookahead and is offered again.
                while (predicate.test(t, next)) {
                    accumulator.accept(container, next);

                    if (iter.hasNext()) {
                        next = iter.next();
                        nextValueHolder.setValue(next);
                    } else {
                        next = none;
                        nextValueHolder.setValue(none);
                        break;
                    }
                }

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return function.apply(t, identityFinish ? (D) container : finisher.apply(container));
            }
        };

        if (isParallel()) {
            //noinspection resource
            return sequential().map(mapper)
                    // value == none also occurs when this (left) stream was empty and the mapper never
                    // ran: the untouched iterator must still be routed to mapperForUnJoinedElements.
                    .append(deferTail(() -> nextValueHolder.value() == none ? (b.hasNext() ? mapperForUnJoinedElements.apply(b) : Stream.<R> empty())
                            : mapperForUnJoinedElements.apply(Iterators.concat(ObjIterator.of(nextValueHolder.value()), b))))
                    .parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            //noinspection resource
            // value == none also occurs when this (left) stream was empty and the mapper never
            // ran: the untouched iterator must still be routed to mapperForUnJoinedElements.
            return map(mapper).append(deferTail(() -> nextValueHolder.value() == none ? (b.hasNext() ? mapperForUnJoinedElements.apply(b) : Stream.<R> empty())
                    : mapperForUnJoinedElements.apply(Iterators.concat(ObjIterator.of(nextValueHolder.value()), b))));
        }
    }

    @Override
    public <U> Stream<Pair<T, List<U>>> joinByRange(final Stream<U> b, final BiPredicate<? super T, ? super U> predicate)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, "Stream 'b' cannot be null");
        checkArgNotNull(predicate, cs.predicate);
        checkJoinPartner(b);

        try {
            return joinByRange(b.iteratorEx(), predicate).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail after acquiring b.iteratorEx() before the joined stream owns the right-hand close handler.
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
            return ((Stream<R>) joinByRange(b.iteratorEx(), predicate, collector, function)).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail after acquiring b.iteratorEx() before the joined stream owns the right-hand close handler.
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
            return joinByRange(b.iteratorEx(), predicate, collector, function, mapperForUnJoinedElements).onClose(newCloseHandler(b));
        } catch (final Throwable e) {
            // Construction can fail after acquiring b.iteratorEx() before the joined stream owns the right-hand close handler.
            closeAfterFailure(e);
            closeOpenedSource(b, e);
            throw e;
        }
    }

}
