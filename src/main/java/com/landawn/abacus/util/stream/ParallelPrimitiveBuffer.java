/*
 * Copyright (C) 2026 HaiYang Li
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.DoubleBinaryOperator;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;
import java.util.function.LongBinaryOperator;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.function.ByteBinaryOperator;
import com.landawn.abacus.util.function.ByteTernaryOperator;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.LongTernaryOperator;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortTernaryOperator;

/**
 * Bounded primitive handoff using the established parallel-worker executor and failure lifecycle: the unboxed
 * counterpart of the object stream's parallel concat, flat-map, and zip buffers, used by both parallel primitive
 * streams and parallel object streams ({@link ParallelArrayStream} and {@link ParallelIteratorStream}).
 *
 * <p>Each of these operations passes results through a {@link PrimitiveRing}.
 * <ul>
 *   <li>{@link Workers} creates independent map, filter and flattening workers at first traversal.
 *       A failed start signals readers even if they are still searching for their first result.</li>
 *   <li>{@code concatXxx(iterators, ...)} runs one worker per iterator, draining each into a shared bounded ring;
 *       a {@code null} iterator is treated as empty, and a {@code null} or empty list returns an empty stream.</li>
 *   <li>{@code parallelZip(...)} creates workers ({@link ZipWorker}) on first traversal. They claim tuples from
 *       shared sources under one lock and apply the zip function concurrently outside it. A {@code null} iterator
 *       is treated as empty.</li>
 *   <li>{@link FlatMapStage} and {@link FlatMapWorker} open mapped children on demand. The ring signals
 *       readers before cancelling futures or closing active children and upstream sources.</li>
 * </ul>
 *
 * <p>Shared ring behavior across all families:
 * <ul>
 *   <li>nothing is read from the sources, and no worker is submitted, before the returned stream is first traversed;</li>
 *   <li>the encounter order of the returned stream is unspecified: workers publish values as they produce them;</li>
 *   <li>a failure of a source, mapper, or zip function is rethrown to the consumer once values published before it
 *       have been drained; a failure to submit a worker is thrown by the traversal call that starts the workers;</li>
 *   <li>values of every element type travel through the ring as {@code long}: integral types by widening, and
 *       {@code float}/{@code double} as raw bits, preserving NaN payloads and {@code -0.0}.</li>
 * </ul>
 *
 * <p>Streams returned by {@code concatXxx} and {@code parallelZip} own the ring.
 * Closing, exhausting or failing stops workers and releases futures and any temporary executor. The caller
 * attaches upstream close handlers. Streams created by {@link Workers} and {@link FlatMapStage} include the
 * upstream close handlers. {@code FlatMapStage} also owns and closes mapped child streams.
 */
final class ParallelPrimitiveBuffer {
    private ParallelPrimitiveBuffer() {
    }

    // Keep a source's cancellation separate from the ring's publication flag. A failed read
    // stops the other readers immediately, but the ring must still record that reader's error.
    static abstract class Worker extends LongIterator {
        final MutableBoolean stopped;
        private byte state;
        private long next;

        Worker(final MutableBoolean stopped) {
            this.stopped = stopped;
        }

        abstract boolean read();

        final boolean emit(final long value) {
            next = value;
            return true;
        }

        @Override
        public final boolean hasNext() {
            if (state == StreamBase.UNBUFFERED) {
                try {
                    state = stopped.isFalse() && read() ? StreamBase.BUFFERED : StreamBase.EXHAUSTED;
                } catch (final Throwable e) {
                    stopped.setTrue();
                    throw e;
                }
            }

            return state == StreamBase.BUFFERED;
        }

        @Override
        public final long nextLong() {
            if (state != StreamBase.BUFFERED && !hasNext()) {
                throw new NoSuchElementException(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            state = StreamBase.UNBUFFERED;
            return next;
        }
    }

    // Keep the factory until first use or close, then release it along with any captured mapper and input.
    static final class Workers {
        private final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source;
        private final PrimitiveRing ring;
        private final StreamBase.WorkerGroup children;

        Workers(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final int count, final MutableBoolean stopped,
                final IntFunction<? extends LongIterator> factory) {
            this(source, count, stopped::setTrue, factory, null);
        }

        private Workers(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final int count, final Runnable stop,
                final IntFunction<? extends LongIterator> factory, final StreamBase.WorkerGroup children) {
            this.source = source;
            ring = new PrimitiveRing(List.of(), count, factory, stop, source.cancelUncompletedThreads(), source.asyncExecutor());
            this.children = children;
        }

        private Deque<StreamBase.LocalRunnable> handlers() {
            final var handlers = StreamBase.mergeCloseHandlers(children, source.closeHandlers(), true);
            return StreamBase.mergeCloseHandlers(ring, handlers, true);
        }

        ByteStream asByteStream() {
            return source.newStream(ringByteIterator(ring), false, handlers());
        }

        CharStream asCharStream() {
            return source.newStream(ringCharIterator(ring), false, handlers());
        }

        ShortStream asShortStream() {
            return source.newStream(ringShortIterator(ring), false, handlers());
        }

        IntStream asIntStream() {
            return source.newStream(ringIntIterator(ring), false, handlers());
        }

        LongStream asLongStream() {
            return source.newStream(ringLongIterator(ring), false, handlers());
        }

        FloatStream asFloatStream() {
            return source.newStream(ringFloatIterator(ring), false, handlers());
        }

        DoubleStream asDoubleStream() {
            return source.newStream(ringDoubleIterator(ring), false, handlers());
        }
    }

    static Workers mapArray(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final int from, final int to, final IntToLongFunction mapper) {
        final int threads = Math.min(source.maxThreadNum(), to - from);
        final int sliceSize = source.splitStrategy() == BaseStream.SplitStrategy.ARRAY ? Math.ceilDiv(to - from, threads) : 0;
        final int count = sliceSize == 0 ? threads : Math.ceilDiv(to - from, sliceSize);
        final AtomicLong shared = sliceSize == 0 ? new AtomicLong(from) : null;
        final MutableBoolean stopped = MutableBoolean.of(false);

        return new Workers(source, count, stopped, worker -> new Worker(stopped) {
            private int cursor = shared == null ? StreamBase.arraySliceBoundary(from, to, worker, sliceSize) : 0;
            private final int end = shared == null ? StreamBase.arraySliceBoundary(from, to, worker + 1, sliceSize) : to;

            @Override
            boolean read() {
                // Several idle workers can claim positions beyond Integer.MAX_VALUE.
                final long index = shared == null ? cursor++ : shared.getAndIncrement();
                return index < end && emit(mapper.applyAsLong((int) index));
            }
        });
    }

    static <E> Workers collections(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final int count, final MutableBoolean stopped,
            final IntFunction<? extends Supplier<? extends Collection<? extends E>>> mapped, final ToLongFunction<E> encode) {
        return new Workers(source, count, stopped, worker -> new Worker(stopped) {
            private final ParallelIteratorStream.CollectionResults<E> results = new ParallelIteratorStream.CollectionResults<>(mapped.apply(worker), stopped);

            @Override
            boolean read() {
                if (!results.hasNext()) {
                    return false;
                }

                final E value = results.next();
                // Integral zero and positive floating-point zero both encode to all-zero bits.
                return emit(value == null ? 0 : encode.applyAsLong(value));
            }
        });
    }

    // Empty and null arrays both cause the source worker to keep scanning.
    static byte[] batchOrNull(final byte[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static char[] batchOrNull(final char[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static short[] batchOrNull(final short[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static int[] batchOrNull(final int[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static long[] batchOrNull(final long[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static float[] batchOrNull(final float[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    static double[] batchOrNull(final double[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    @FunctionalInterface
    interface ArrayElement<A> {
        long read(A array, int index);
    }

    static <A> Workers arrays(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final int count, final MutableBoolean stopped,
            final IntFunction<? extends Supplier<A>> mapped, final ToIntFunction<A> length, final ArrayElement<A> element) {
        return new Workers(source, count, stopped, worker -> new Worker(stopped) {
            private final Supplier<A> inputs = mapped.apply(worker);
            private A current;
            private int index;
            private int end;

            @Override
            boolean read() {
                if (current == null) {
                    final A batch = inputs.get();
                    if (batch == null || stopped.isTrue()) {
                        return false;
                    }

                    current = batch;
                    index = 0;
                    end = length.applyAsInt(batch);
                }

                final long value = element.read(current, index++);
                if (index == end) {
                    current = null;
                }
                return emit(value);
            }
        });
    }

    static ByteStream concatByte(final List<? extends ByteIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return ByteStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final ByteIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromByteRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static CharStream concatChar(final List<? extends CharIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return CharStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final CharIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromCharRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static ShortStream concatShort(final List<? extends ShortIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return ShortStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final ShortIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromShortRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static IntStream concatInt(final List<? extends IntIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return IntStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final IntIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromIntRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static LongStream concatLong(final List<? extends LongIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return LongStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final LongIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromLongRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static FloatStream concatFloat(final List<? extends FloatIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return FloatStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final FloatIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromFloatRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    static DoubleStream concatDouble(final List<? extends DoubleIterator> iterators, final boolean cancelUncompletedThreads,
            final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return DoubleStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final DoubleIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        return fromDoubleRing(new PrimitiveRing(workers, cancelUncompletedThreads, asyncExecutor));
    }

    private static CharStream fromCharRing(final PrimitiveRing buffer) {
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static ByteStream fromByteRing(final PrimitiveRing buffer) {
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static ShortStream fromShortRing(final PrimitiveRing buffer) {
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static IntStream fromIntRing(final PrimitiveRing buffer) {
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static LongStream fromLongRing(final PrimitiveRing buffer) {
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static FloatStream fromFloatRing(final PrimitiveRing buffer) {
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    private static DoubleStream fromDoubleRing(final PrimitiveRing buffer) {
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    // One stage per parallel flatMap, one worker per slice or shared-cursor reader.
    // Keep typed accessors here so no child needs a boxing or conversion iterator.
    static abstract class FlatMapStage<S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> {
        // Ring shutdown stops new claims before cancelling futures, closing active children
        // or running upstream close handlers, even if startup failed partway through.
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source;
        private final I sourceIterator;
        // Workers start lazily. Record the result cursor before the stream escapes.
        volatile I resultIterator;

        private FlatMapStage(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final I sourceIterator) {
            this.source = source;
            this.sourceIterator = sourceIterator;
        }

        // Reading a view of the source would bypass the shared cursor lock. Reading a view
        // of the result would block the worker waiting for the very buffer it is filling.
        final boolean sharesCursor(final I iterator) {
            return iterator == sourceIterator || iterator == resultIterator;
        }

        final boolean isAlias(final S mapped) {
            return mapped == source || isCursorAlias(mapped);
        }

        abstract boolean isCursorAlias(S mapped);

        abstract I open(S mapped);

        // The ring consumes hasNext/nextLong as a pair, both on a worker and on an inline executor.
        // Read the child once here to keep the two primitive calls together at a typed call site.
        abstract boolean read(I it, FlatMapWorker<?, ?> worker);

        abstract S result(Workers workers);

        final S mapArray(final int fromIndex, final int toIndex, final IntFunction<? extends S> mapAt) {
            final int threadNum = Math.min(source.maxThreadNum(), toIndex - fromIndex);
            // The caller handles empty ranges. Rounding slice size up can leave trailing slices empty.
            final int sliceSize = source.splitStrategy() == BaseStream.SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
            final int workerNum = sliceSize == 0 ? threadNum : Math.ceilDiv(toIndex - fromIndex, sliceSize);
            final AtomicLong shared = sliceSize == 0 ? new AtomicLong(fromIndex) : null;

            return fromWorkers(workerNum, sliceIndex -> new FlatMapWorker<>(this, true) {
                private int cursor = shared == null ? StreamBase.arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize) : 0;
                private final int to = shared == null ? StreamBase.arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize) : toIndex;

                @Override
                S mapNext() {
                    // Concurrent claims can overshoot even when the valid indices all fit in an int.
                    final long index = shared == null ? cursor++ : shared.getAndIncrement();
                    return index < to ? mapAt.apply((int) index) : finish();
                }
            });
        }

        final S fromWorkers(final int count, final IntFunction<? extends LongIteratorEx> factory) {
            final StreamBase.WorkerGroup children = new StreamBase.WorkerGroup(count);
            return result(new Workers(source, count, onGoing::setFalse, i -> children.register(factory.apply(i)), children));
        }

        static FlatMapStage<CharStream, CharIteratorEx> ofChar(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorCharStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final CharStream mapped) {
                    return mapped instanceof final IteratorCharStream view && sharesCursor(view.elements);
                }

                @Override
                CharIteratorEx open(final CharStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final CharIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = it.nextChar();
                    return true;
                }

                @Override
                CharStream result(final Workers workers) {
                    final CharStream result = workers.asCharStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<ByteStream, ByteIteratorEx> ofByte(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorByteStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final ByteStream mapped) {
                    return mapped instanceof final IteratorByteStream view && sharesCursor(view.elements);
                }

                @Override
                ByteIteratorEx open(final ByteStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final ByteIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = it.nextByte();
                    return true;
                }

                @Override
                ByteStream result(final Workers workers) {
                    final ByteStream result = workers.asByteStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<ShortStream, ShortIteratorEx> ofShort(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorShortStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final ShortStream mapped) {
                    return mapped instanceof final IteratorShortStream view && sharesCursor(view.elements);
                }

                @Override
                ShortIteratorEx open(final ShortStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final ShortIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = it.nextShort();
                    return true;
                }

                @Override
                ShortStream result(final Workers workers) {
                    final ShortStream result = workers.asShortStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<IntStream, IntIteratorEx> ofInt(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorIntStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final IntStream mapped) {
                    return mapped instanceof final IteratorIntStream view && sharesCursor(view.elements);
                }

                @Override
                IntIteratorEx open(final IntStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final IntIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = it.nextInt();
                    return true;
                }

                @Override
                IntStream result(final Workers workers) {
                    final IntStream result = workers.asIntStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<LongStream, LongIteratorEx> ofLong(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorLongStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final LongStream mapped) {
                    return mapped instanceof final IteratorLongStream view && sharesCursor(view.elements);
                }

                @Override
                LongIteratorEx open(final LongStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final LongIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = it.nextLong();
                    return true;
                }

                @Override
                LongStream result(final Workers workers) {
                    final LongStream result = workers.asLongStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<FloatStream, FloatIteratorEx> ofFloat(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorFloatStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final FloatStream mapped) {
                    return mapped instanceof final IteratorFloatStream view && sharesCursor(view.elements);
                }

                @Override
                FloatIteratorEx open(final FloatStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final FloatIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = Float.floatToRawIntBits(it.nextFloat());
                    return true;
                }

                @Override
                FloatStream result(final Workers workers) {
                    final FloatStream result = workers.asFloatStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }

        static FlatMapStage<DoubleStream, DoubleIteratorEx> ofDouble(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> upstream) {
            return new FlatMapStage<>(upstream, upstream instanceof final IteratorDoubleStream input ? input.elements : null) {
                @Override
                boolean isCursorAlias(final DoubleStream mapped) {
                    return mapped instanceof final IteratorDoubleStream view && sharesCursor(view.elements);
                }

                @Override
                DoubleIteratorEx open(final DoubleStream mapped) {
                    return mapped.iteratorEx();
                }

                @Override
                boolean read(final DoubleIteratorEx it, final FlatMapWorker<?, ?> worker) {
                    if (!it.hasNext() || onGoing.isFalse()) {
                        return false;
                    }
                    worker.next = Double.doubleToRawLongBits(it.nextDouble());
                    return true;
                }

                @Override
                DoubleStream result(final Workers workers) {
                    final DoubleStream result = workers.asDoubleStream();
                    resultIterator = result.iteratorEx();
                    return result;
                }
            };
        }
    }

    static abstract class FlatMapWorker<S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> extends LongIteratorEx {
        final FlatMapStage<S, I> stage;
        // Each worker publishes its own children sequentially. Only pipeline close competes for them.
        private final StreamBase.SequentialMappedStreamHolder child = new StreamBase.SequentialMappedStreamHolder();
        private final boolean arraySource;
        private I current;
        private long next;
        private boolean ready;
        private boolean done;

        FlatMapWorker(final FlatMapStage<S, I> stage, final boolean arraySource) {
            this.stage = stage;
            this.arraySource = arraySource;
        }

        // A null mapping means an empty child. End of input must be signalled separately.
        abstract S mapNext();

        final S finish() {
            done = true;
            return null;
        }

        @Override
        public final boolean hasNext() {
            if (ready) {
                return true;
            }

            try {
                // A shared-input worker also checks before probing an open child. Both kinds
                // check again after a probe, which can itself close the stage.
                ready = hasCurrent() || advanceChild();
                return ready;
            } catch (final Throwable failure) {
                abort(failure);
                throw failure;
            }
        }

        private boolean hasCurrent() {
            return current != null && (arraySource || stage.onGoing.isTrue()) && stage.read(current, this);
        }

        private boolean advanceChild() {
            closeCurrent();

            while (!done && stage.onGoing.isTrue() && !child.isClosed()) {
                final S mapped = mapNext();
                if (mapped != null) {
                    openChild(mapped);
                    // Even for array sources, re-check stage.onGoing before entering a brand-new child:
                    // a sibling failure or ring shutdown may have cleared onGoing while mapNext() or openChild()
                    // ran, before pipeline close() sets child.closed.
                    if (stage.onGoing.isTrue() && hasCurrent()) {
                        return true;
                    }
                    closeCurrent();
                }
            }

            return false;
        }

        private void openChild(final S mapped) {
            // Check aliases first so a worker never closes source, result, or a cursor-sharing view.
            if (stage.isAlias(mapped)) {
                throw new IllegalStateException("Cannot flatMap a stream into itself");
            }

            // Close late children directly without requesting their iterator if the stage already stopped or closed.
            if (stage.onGoing.isFalse() || child.isClosed()) {
                done = true;
                mapped.close();
                return;
            }

            final I iterator;
            try {
                // Open before publishing ownership. A racing close then either finds the child,
                // or prevents its adoption and leaves this worker responsible for closing it.
                iterator = stage.open(mapped);
            } catch (final Throwable failure) {
                // Signal before cleanup. A slow child close must not let siblings keep invoking the mapper.
                stage.onGoing.setFalse();
                try {
                    mapped.close();
                } catch (final Throwable cleanup) {
                    StreamBase.addSuppressedIfDistinct(failure, cleanup);
                }
                throw failure;
            }

            if (iterator == null) {
                mapped.close();
                return;
            }

            if (child.adoptOrClose(mapped)) {
                current = iterator;
            } else {
                done = true;
            }
        }

        @Override
        public final long nextLong() {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            ready = false;
            return next;
        }

        private void abort(final Throwable failure) {
            stage.onGoing.setFalse();
            try {
                closeCurrent();
            } catch (final Throwable cleanup) {
                StreamBase.addSuppressedIfDistinct(failure, cleanup);
            }
        }

        private void closeCurrent() {
            if (current != null) {
                current = null;
                child.release();
            }
        }

        @Override
        public final void closeResource() {
            // The consumer can close from another thread. Only the worker owns current and ready.
            stage.onGoing.setFalse();
            child.close();
        }
    }

    private static PrimitiveRing zipRing(final int count, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor,
            final Function<MutableBoolean, ZipWorker> factory) {
        final MutableBoolean onGoing = MutableBoolean.of(true);
        return new PrimitiveRing(List.of(), count, ignored -> factory.apply(onGoing), onGoing::setFalse, cancelUncompletedThreads, asyncExecutor);
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;

        return fromByteRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private byte nextA;
            private byte nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextByte();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextByte();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsByte(nextA, nextB);
            }
        }));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC, final ByteTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final ByteIterator itC = iterC == null ? ByteIterator.empty() : iterC;

        return fromByteRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private byte nextA;
            private byte nextB;
            private byte nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextByte();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextByte();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextByte();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsByte(nextA, nextB, nextC);
            }
        }));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final byte valueForNoneA, final byte valueForNoneB,
            final ByteBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromByteRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private byte nextA;
            private byte nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextByte();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextByte();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsByte(nextA, nextB);
            }
        }));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC, final byte valueForNoneA,
            final byte valueForNoneB, final byte valueForNoneC, final ByteTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final ByteIterator itC = iterC == null ? ByteIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromByteRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private byte nextA;
            private byte nextB;
            private byte nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextByte();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextByte();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextByte();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsByte(nextA, nextB, nextC);
            }
        }));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;

        return fromCharRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private char nextA;
            private char nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextChar();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextChar();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsChar(nextA, nextB);
            }
        }));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC, final CharTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final CharIterator itC = iterC == null ? CharIterator.empty() : iterC;

        return fromCharRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private char nextA;
            private char nextB;
            private char nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextChar();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextChar();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextChar();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsChar(nextA, nextB, nextC);
            }
        }));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final char valueForNoneA, final char valueForNoneB,
            final CharBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromCharRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private char nextA;
            private char nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextChar();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextChar();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsChar(nextA, nextB);
            }
        }));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC, final char valueForNoneA,
            final char valueForNoneB, final char valueForNoneC, final CharTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final CharIterator itC = iterC == null ? CharIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromCharRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private char nextA;
            private char nextB;
            private char nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextChar();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextChar();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextChar();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsChar(nextA, nextB, nextC);
            }
        }));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;

        return fromShortRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private short nextA;
            private short nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextShort();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextShort();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsShort(nextA, nextB);
            }
        }));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC, final ShortTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final ShortIterator itC = iterC == null ? ShortIterator.empty() : iterC;

        return fromShortRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private short nextA;
            private short nextB;
            private short nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextShort();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextShort();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextShort();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsShort(nextA, nextB, nextC);
            }
        }));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final short valueForNoneA, final short valueForNoneB,
            final ShortBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromShortRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private short nextA;
            private short nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextShort();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextShort();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsShort(nextA, nextB);
            }
        }));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC, final short valueForNoneA,
            final short valueForNoneB, final short valueForNoneC, final ShortTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final ShortIterator itC = iterC == null ? ShortIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromShortRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private short nextA;
            private short nextB;
            private short nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextShort();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextShort();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextShort();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsShort(nextA, nextB, nextC);
            }
        }));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;

        return fromIntRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private int nextA;
            private int nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextInt();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextInt();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsInt(nextA, nextB);
            }
        }));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC, final IntTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final IntIterator itC = iterC == null ? IntIterator.empty() : iterC;

        return fromIntRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private int nextA;
            private int nextB;
            private int nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextInt();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextInt();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextInt();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsInt(nextA, nextB, nextC);
            }
        }));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final int valueForNoneA, final int valueForNoneB,
            final IntBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromIntRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private int nextA;
            private int nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextInt();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextInt();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsInt(nextA, nextB);
            }
        }));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC, final int valueForNoneA, final int valueForNoneB,
            final int valueForNoneC, final IntTernaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads,
            final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final IntIterator itC = iterC == null ? IntIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromIntRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private int nextA;
            private int nextB;
            private int nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextInt();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextInt();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextInt();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsInt(nextA, nextB, nextC);
            }
        }));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;

        return fromLongRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private long nextA;
            private long nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextLong();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextLong();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsLong(nextA, nextB);
            }
        }));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC, final LongTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final LongIterator itC = iterC == null ? LongIterator.empty() : iterC;

        return fromLongRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private long nextA;
            private long nextB;
            private long nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextLong();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextLong();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextLong();
                return true;
            }

            @Override
            long zip() {
                return zipFunction.applyAsLong(nextA, nextB, nextC);
            }
        }));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final long valueForNoneA, final long valueForNoneB,
            final LongBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromLongRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private long nextA;
            private long nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextLong();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextLong();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsLong(nextA, nextB);
            }
        }));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC, final long valueForNoneA,
            final long valueForNoneB, final long valueForNoneC, final LongTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final LongIterator itC = iterC == null ? LongIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromLongRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private long nextA;
            private long nextB;
            private long nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextLong();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextLong();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextLong();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return zipFunction.applyAsLong(nextA, nextB, nextC);
            }
        }));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;

        return fromFloatRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private float nextA;
            private float nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextFloat();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextFloat();
                return true;
            }

            @Override
            long zip() {
                return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB));
            }
        }));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC, final FloatTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final FloatIterator itC = iterC == null ? FloatIterator.empty() : iterC;

        return fromFloatRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private float nextA;
            private float nextB;
            private float nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextFloat();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextFloat();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextFloat();
                return true;
            }

            @Override
            long zip() {
                return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB, nextC));
            }
        }));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final float valueForNoneA, final float valueForNoneB,
            final FloatBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromFloatRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private float nextA;
            private float nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextFloat();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextFloat();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB));
            }
        }));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC, final float valueForNoneA,
            final float valueForNoneB, final float valueForNoneC, final FloatTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final FloatIterator itC = iterC == null ? FloatIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromFloatRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private float nextA;
            private float nextB;
            private float nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextFloat();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextFloat();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextFloat();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB, nextC));
            }
        }));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;

        return fromDoubleRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private double nextA;
            private double nextB;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextDouble();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextDouble();
                return true;
            }

            @Override
            long zip() {
                return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB));
            }
        }));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC, final DoubleTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final DoubleIterator itC = iterC == null ? DoubleIterator.empty() : iterC;

        return fromDoubleRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private double nextA;
            private double nextB;
            private double nextC;

            @Override
            boolean pull() {
                // Check every source before advancing the first one.
                if (!itA.hasNext() || !active() || !itB.hasNext() || !active() || !itC.hasNext() || !active()) {
                    return false;
                }

                nextA = itA.nextDouble();
                if (!active()) {
                    return false;
                }
                nextB = itB.nextDouble();
                if (!active()) {
                    return false;
                }
                nextC = itC.nextDouble();
                return true;
            }

            @Override
            long zip() {
                return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB, nextC));
            }
        }));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final boolean[] done = new boolean[2];

        return fromDoubleRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private double nextA;
            private double nextB;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextDouble();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextDouble();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                return found;
            }

            @Override
            long zip() {
                return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB));
            }
        }));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC, final double valueForNoneA,
            final double valueForNoneB, final double valueForNoneC, final DoubleTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final DoubleIterator itC = iterC == null ? DoubleIterator.empty() : iterC;
        final boolean[] done = new boolean[3];

        return fromDoubleRing(zipRing(threadNum, cancelUncompletedThreads, asyncExecutor, signal -> new ZipWorker(signal) {
            private double nextA;
            private double nextB;
            private double nextC;

            @Override
            boolean pull() {
                boolean found = false;

                if (!done[0] && itA.hasNext() && active()) {
                    nextA = itA.nextDouble();
                    found = true;
                } else {
                    done[0] = true;
                    nextA = valueForNoneA;
                }

                if (!done[1] && active() && itB.hasNext() && active()) {
                    nextB = itB.nextDouble();
                    found = true;
                } else {
                    done[1] = true;
                    nextB = valueForNoneB;
                }

                if (!done[2] && active() && itC.hasNext() && active()) {
                    nextC = itC.nextDouble();
                    found = true;
                } else {
                    done[2] = true;
                    nextC = valueForNoneC;
                }

                return found;
            }

            @Override
            long zip() {
                return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB, nextC));
            }
        }));
    }

    private static LongIterator toLongIterator(final ByteIterator iterator) {
        if (iterator == null || iterator == ByteIterator.EMPTY || iterator == ByteIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return iterator.nextByte();
            }
        };
    }

    private static LongIterator toLongIterator(final CharIterator iterator) {
        if (iterator == null || iterator == CharIterator.EMPTY || iterator == CharIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return iterator.nextChar();
            }
        };
    }

    private static LongIterator toLongIterator(final ShortIterator iterator) {
        if (iterator == null || iterator == ShortIterator.EMPTY || iterator == ShortIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return iterator.nextShort();
            }
        };
    }

    private static LongIterator toLongIterator(final IntIterator iterator) {
        if (iterator == null || iterator == IntIterator.EMPTY || iterator == IntIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return iterator.nextInt();
            }
        };
    }

    private static LongIterator toLongIterator(final LongIterator iterator) {
        return iterator == null ? LongIteratorEx.EMPTY : iterator;
    }

    private static LongIterator toLongIterator(final FloatIterator iterator) {
        if (iterator == null || iterator == FloatIterator.EMPTY || iterator == FloatIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return Float.floatToRawIntBits(iterator.nextFloat());
            }
        };
    }

    private static LongIterator toLongIterator(final DoubleIterator iterator) {
        if (iterator == null || iterator == DoubleIterator.EMPTY || iterator == DoubleIteratorEx.EMPTY) {
            return LongIteratorEx.EMPTY;
        }

        return new LongIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public long nextLong() {
                return Double.doubleToRawLongBits(iterator.nextDouble());
            }
        };
    }

    private static ByteIteratorEx ringByteIterator(final PrimitiveRing buffer) {
        return new ByteIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public byte nextByte() {
                return (byte) buffer.nextLong();
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    private static CharIteratorEx ringCharIterator(final PrimitiveRing buffer) {
        return new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public char nextChar() {
                return (char) buffer.nextLong();
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    private static ShortIteratorEx ringShortIterator(final PrimitiveRing buffer) {
        return new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public short nextShort() {
                return (short) buffer.nextLong();
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    private static IntIteratorEx ringIntIterator(final PrimitiveRing buffer) {
        return new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public int nextInt() {
                return (int) buffer.nextLong();
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    // Wrap PrimitiveRing in a distinct LongIteratorEx so downstream ParallelIteratorLongStream workers
    // synchronizing on `elements` never hold PrimitiveRing's monitor across `notEmpty.await()`.
    private static LongIteratorEx ringLongIterator(final PrimitiveRing buffer) {
        return new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public long nextLong() {
                return buffer.nextLong();
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    private static FloatIteratorEx ringFloatIterator(final PrimitiveRing buffer) {
        return new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public float nextFloat() {
                return Float.intBitsToFloat((int) buffer.nextLong());
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    private static DoubleIteratorEx ringDoubleIterator(final PrimitiveRing buffer) {
        return new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return buffer.hasNext();
            }

            @Override
            public double nextDouble() {
                return Double.longBitsToDouble(buffer.nextLong());
            }

            @Override
            public void closeResource() {
                buffer.closeResource();
            }
        };
    }

    /**
     * A worker of a parallel zip. {@link #pull()} reads a tuple into typed fields under the lock shared by
     * the workers. {@link #zip()} then runs outside that lock. A source or function failure, exhaustion or
     * cancellation stops new claims. A tuple already claimed can still be emitted after a sibling observes
     * the end.
     */
    private abstract static class ZipWorker extends LongIterator {
        private final MutableBoolean zipOnGoing;
        private boolean hasNext = false;

        ZipWorker(final MutableBoolean zipOnGoing) {
            this.zipOnGoing = zipOnGoing;
        }

        // A source method can close the result. Check before another probe or read in the same tuple.
        final boolean active() {
            return zipOnGoing.isTrue();
        }

        /**
         * Reads the next tuple into this worker's fields; called under the lock.
         *
         * @return {@code false} if the sources have no further tuple
         */
        abstract boolean pull();

        /**
         * Applies the zip function to the tuple read by the last {@link #pull()}, encoded as a {@code long} for the ring.
         *
         * @return the encoded result
         */
        abstract long zip();

        @Override
        public final boolean hasNext() {
            if (!hasNext && zipOnGoing.isTrue()) {
                // Each zip owns its flag. Using it as the source lock avoids retaining the startup list in every worker.
                synchronized (zipOnGoing) {
                    if (zipOnGoing.isFalse()) {
                        return false;
                    }

                    try {
                        // Check before releasing the tuple lock. A later stop may be a sibling
                        // reaching the end, in which case this complete row must still be emitted.
                        if (!pull() || !active()) {
                            zipOnGoing.setFalse();
                            return false;
                        }
                    } catch (final Throwable e) {
                        zipOnGoing.setFalse();
                        throw e;
                    }

                    hasNext = true;
                }
            }

            return hasNext;
        }

        @Override
        public final long nextLong() throws NoSuchElementException {
            if (!hasNext && !hasNext()) {
                throw new NoSuchElementException(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            hasNext = false;

            try {
                return zip();
            } catch (final Throwable e) {
                zipOnGoing.setFalse();
                throw e;
            }
        }
    }

    /**
     * Integral values and floating-point raw bits share storage without wrapper objects. The worker futures and any
     * temporary executor are released when the ring runs out of values, when it reports a worker failure, when starting
     * the workers fails, or when its stream is closed, whichever comes first.
     * The ring is bounded: pool workers wait for free space. A source whose worker the executor ran on the starting
     * thread itself (an inline executor, or CallerRunsPolicy) is not drained into the ring; the consumer pulls from it
     * one element at a time whenever the ring is empty, so nothing is read ahead. Such a source is read on the
     * consumer's own thread: a callback of it that blocks (for example until another worker of the same pipeline makes
     * progress) blocks the consumer, even if a pool worker publishes a value meanwhile.
     * Closing preserves values already published for the consumer. Observing an empty queue after publication stops
     * releases its backing array; a value cached by {@code hasNext()} remains available to {@code nextLong()}.
     */
    private static final class PrimitiveRing extends LongIteratorEx implements StreamBase.LocalRunnable {
        // Hand-off cost (deep review 2026-11-30, measured 2026-12-04 on 16 cores; a possible change, NOT applied - the
        // owner may ask for it later): about 200 ns per value. 2,000,000 ints, 4 workers:
        // IntStream.of(a).parallel(4).map(x -> x + 1).sum() 189 ns per element, filter(even) 94, DoubleStream map 192,
        // parallel(2) 223, concatInt with one worker 295 (the sequential map + sum: 1 ns). Most of it is thread
        // wake-ups, not the lock: with 64 slots per worker the ring flips between full and empty (the reader drains it
        // and parks, a writer fills it before the reader is awake and parks), so every ring-full costs a wake-up on
        // each side, about 11 us each; the per-value lock and signal are about 60 ns of it.
        //
        // Prototype (scripts/deep_review_20261130/round22/ring): (1) 1,024 slots per worker, at most MAX_BUFFERED_SIZE,
        // in start(); (2) hasNext() takes up to 1,024 values per lock into a reader-local long[] (two System.arraycopy
        // calls at most when the ring wraps; notFull.signalAll() when more than one slot was freed) and serves the rest
        // of that run without locking. Same pipelines: 41, 28, 55, 48 and 75 ns (3.4-4.7x faster); a mapper with 1 us
        // of work per element was unchanged (about 500 ns per element either way). Both parts are needed (JDK-only
        // replica of this protocol, 4 writers): runs with 256 slots 167 -> 159 ns, 4,096 slots without runs 55 ns, both
        // 27 ns.
        //
        // Writers stay one value per lock: publishing runs reached 12-17 ns in the replica but would break "Publish
        // every value immediately" in the worker loop of start() (a following callback may wait for its consumer).
        // Costs of the prototype: workers read up to 1,024 values per worker ahead of the reader (64 now), so a
        // findFirst / limit / anyMatch stop is seen later and side effects of upstream lambdas run further ahead; and
        // 40 KB of arrays per 4-worker stage (ring 32 KB, run 8 KB) instead of 2 KB. Stream tests on the prototype:
        // 26,512 of 26,516 passed (two are the usual symlink aborts); two failed only because they pin the 64-slot ring
        // and would need the new capacity:
        // DeepReview20261127G19Test#testRingThatWrapsAroundTheArrayEndKeepsPublicationOrder and
        // ParallelPrimitiveBufferTest#testExternalWorkerInterruptWhileOnGoingStillSurfacesExecutionException (its 512
        // values no longer fill the ring, so the worker never blocks and the interrupt hits nothing). The object
        // streams' buffer, Stream.buffered(..), has the same shape and would need its own version (see the note there).
        private List<? extends LongIterator> iterators;
        private IntFunction<? extends LongIterator> workerFactory;
        private final Runnable stopSource;
        private final boolean cancelUncompletedThreads;
        private final AsyncExecutor requestedExecutor;
        private final MutableBoolean onGoing = MutableBoolean.of(true);
        private final Holder<Throwable> failure = new Holder<>();
        private final AtomicInteger remaining;
        private List<ContinuableFuture<Void>> futures;
        private final ReentrantLock queueLock = new ReentrantLock();
        private final Condition notEmpty = queueLock.newCondition();
        private final Condition notFull = queueLock.newCondition();
        private final Object lifecycleLock = new Object();
        private long[] values;
        private int head;
        private int size;
        private boolean started;
        // Written last by a successful start(), which leaves values and executor safely published. Until then
        // hasNext() enters the start() monitor; afterwards it skips that monitor on every element.
        private volatile boolean initialized;
        private boolean closed;
        private AsyncExecutor executor;
        // True only while start() submits the workers. A worker that finds itself on the submitting thread during that
        // time was run inline by the executor (Runnable::run, CallerRunsPolicy on a saturated pool).
        private boolean starting;
        // Sources of workers the executor ran inline. They are not drained into the ring (the consumer could never
        // take from it while start() is still running); hasNext() pulls from them one element at a time instead, so
        // the ring stays bounded and nothing is read ahead. Guarded by queueLock. Null means empty:
        // regular pool submissions need no deque, and a closed ring can release its backing array.
        private ArrayDeque<LongIterator> inlineIterators;
        // Only the consumer owns the lookahead. A concurrent close leaves any buffered value intact.
        private byte state = StreamBase.UNBUFFERED;
        private long next;

        private PrimitiveRing(final List<? extends LongIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor requestedExecutor) {
            this(iterators, iterators.size(), null, StreamBase.EMPTY_CLOSE_HANDLER, cancelUncompletedThreads, requestedExecutor);
        }

        private PrimitiveRing(final List<? extends LongIterator> iterators, final int count, final IntFunction<? extends LongIterator> workerFactory,
                final Runnable stopSource, final boolean cancelUncompletedThreads, final AsyncExecutor requestedExecutor) {
            this.iterators = iterators;
            this.workerFactory = workerFactory;
            this.stopSource = stopSource;
            this.cancelUncompletedThreads = cancelUncompletedThreads;
            this.requestedExecutor = requestedExecutor;
            remaining = new AtomicInteger(count);
        }

        @SuppressWarnings("removal") // ThreadDeath: kept as a fatal error alongside VirtualMachineError, as StreamBase does
        private void start() {
            synchronized (lifecycleLock) {
                if (initialized) {
                    return;
                }

                // The lifecycle lock excludes other starters, so started && !initialized holds iff the
                // current thread is re-entering start() from an executor callback — even after a reentrant
                // closeResource() set closed = true while preserving already-published values in values[].
                // Check reentrancy before closed so a nested hasNext()/nextLong() cannot bypass this guard
                // and pop a buffered value that the outer hasNext() would overwrite when start() returns.
                StreamBase.checkSelection(started);

                if (closed) {
                    return;
                }

                started = true;
                final int threadNum = remaining.get();

                if (threadNum == 0) {
                    // An empty array partner bounds an unpadded zip at zero tuples. No handoff is needed.
                    closeResource();
                    initialized = true;
                    return;
                }

                final Thread startingThread = Thread.currentThread();

                try {
                    // Inside the try: if either of these fails, the catch below leaves the ring closed and empty
                    // instead of started-but-never-initialized, where the next hasNext() waited forever.
                    values = new long[StreamBase.calculateBufferedSize(threadNum, threadNum)];
                    futures = cancelUncompletedThreads ? new ArrayList<>(Math.min(threadNum, 64)) : null;
                    executor = StreamBase.checkAsyncExecutor(requestedExecutor, threadNum);
                    starting = true;

                    for (int i = 0; i < threadNum && !closed; i++) {
                        final LongIterator iterator = workerFactory == null ? iterators.get(i) : workerFactory.apply(i);
                        executor = StreamBase.execute(executor, threadNum, i, futures, () -> {
                            // Run inline by the executor while start() is still submitting: publishing here would
                            // block forever once the ring is full, because the consumer is this very thread. Hand the
                            // source to hasNext() instead. (`starting` is read only when the thread matches, so only
                            // by the thread that writes it.)
                            if (Thread.currentThread() == startingThread && starting) {
                                queueLock.lock();
                                try {
                                    // Not once publication has stopped: an executor that re-entered closeResource() before
                                    // running this task has already cleared the queue, and the source would stay
                                    // referenced by the closed ring (closeResource() stops onGoing before it takes
                                    // queueLock to clear; review 2026-11-27).
                                    if (onGoing.value()) {
                                        if (inlineIterators == null) {
                                            inlineIterators = new ArrayDeque<>();
                                        }

                                        inlineIterators.add(iterator);
                                    }
                                } finally {
                                    queueLock.unlock();
                                }

                                return;
                            }

                            try {
                                while (onGoing.value() && iterator.hasNext()) {
                                    final long value = iterator.nextLong();

                                    queueLock.lockInterruptibly();
                                    try {
                                        while (size == values.length && onGoing.value()) {
                                            notFull.await();
                                        }

                                        if (!onGoing.value()) {
                                            break;
                                        }

                                        int tail = head + size;
                                        if (tail >= values.length) {
                                            tail -= values.length;
                                        }
                                        values[tail] = value;
                                        size++;
                                        // Publish every value immediately: a following callback may wait for its consumer.
                                        notEmpty.signal();
                                    } finally {
                                        queueLock.unlock();
                                    }
                                }
                            } catch (final InterruptedException e) {
                                // Restore the worker's interrupt flag and wrap in ExecutionException so the consumer thread
                                // does not interrupt itself when ExceptionUtil.toRuntimeException unwraps the failure.
                                Thread.currentThread().interrupt();
                                // Ignore cancellation interrupts triggered after closeResource() or start() cleanup stopped publication.
                                // Checked under the failure monitor, like the catch below (see there).
                                //noinspection SynchronizationOnLocalVariableOrMethodParameter
                                synchronized (failure) { //NOSONAR
                                    if (onGoing.value()) {
                                        StreamBase.setError(failure, new ExecutionException(e), onGoing);
                                        stopSource.run();
                                    }
                                }
                            } catch (final Throwable e) {
                                // Ignore failures raised after publication stopped (closeResource() or a sibling's failure):
                                // in a multi-stage pipeline close() cancels a downstream worker while it waits inside the
                                // upstream ring's hasNext(), which then throws UncheckedInterruptedException; recording it
                                // would fail the drain of the values close() kept. A sibling's earlier failure is already
                                // recorded, so only its suppressed attachment is skipped.
                                // The check and the record are one step under the failure monitor: start()'s failure path
                                // clears onGoing and then drains `failure` under the same monitor, so a failure is either
                                // drained there or not recorded at all - never left behind for a later hasNext() to rethrow
                                // on the closed, empty ring (review 2026-11-27).
                                //noinspection SynchronizationOnLocalVariableOrMethodParameter
                                synchronized (failure) { //NOSONAR
                                    if (onGoing.value()) {
                                        StreamBase.setError(failure, e, onGoing);
                                        stopSource.run();
                                    }
                                }
                            } finally {
                                remaining.decrementAndGet();
                                queueLock.lock();
                                try {
                                    notEmpty.signalAll();
                                    notFull.signalAll();
                                } finally {
                                    queueLock.unlock();
                                }
                            }
                        });
                    }

                    // Each submitted task now owns its iterator. Release the factory and any list of pre-built workers.
                    workerFactory = null;
                    iterators = List.of();
                    starting = false;
                    initialized = true;
                } catch (final Throwable e) {
                    // Discard any partial values enqueued before a later worker submission failed, and mark initialized
                    // without recording e in failure so later calls observe a closed empty ring instead of rethrowing e.
                    starting = false;
                    stopSource.run();
                    //noinspection SynchronizationOnLocalVariableOrMethodParameter
                    synchronized (failure) { //NOSONAR
                        onGoing.setFalse();
                    }
                    queueLock.lock();
                    try {
                        size = 0;
                        values = N.EMPTY_LONG_ARRAY;
                        head = 0;
                        inlineIterators = null;
                        notEmpty.signalAll();
                        notFull.signalAll();
                    } finally {
                        queueLock.unlock();
                    }
                    initialized = true;
                    closeResource();

                    // A worker that already failed before the submission failure wins, as everywhere else in the parallel
                    // code (the first recorded failure is primary, StreamBase.setError): it is thrown with e suppressed.
                    // Draining it leaves the ring closed and empty, so later calls report exhaustion instead of rethrowing.
                    final Throwable workerFailure;
                    //noinspection SynchronizationOnLocalVariableOrMethodParameter
                    synchronized (failure) { //NOSONAR
                        workerFailure = failure.getAndSet(null);
                    }

                    // A fatal error of this thread (out of memory, thread death) is never buried under the worker failure.
                    if (workerFailure != null && !(e instanceof VirtualMachineError || e instanceof ThreadDeath)) {
                        StreamBase.addSuppressedIfDistinct(workerFailure, e);
                        // deep review 2026-12-04 coordinator (T8): rethrown by the rule of the other paths that rethrow a
                        // worker failure (StreamBase.setStopFlagAndThrowException): a sneaky checked exception as it is.
                        throw StreamBase.workerFailureToThrow(workerFailure);
                    }

                    StreamBase.addSuppressedIfDistinct(e, workerFailure);
                    throw StreamBase.toRuntimeException(e);
                }
            }
        }

        @Override
        public boolean hasNext() {
            if (state != StreamBase.UNBUFFERED) {
                StreamBase.checkSelection(state == StreamBase.SELECTING);
                return true;
            }

            if (!initialized) {
                start();
            }

            while (true) {
                LongIterator inline = null;

                queueLock.lock();
                try {
                    try {
                        // Take what the pool workers published first; when the ring is empty, do not wait for them
                        // while an inline source can be pulled from: the executor ran that work on the caller, so the
                        // caller does it. (No order can avoid every stall: this thread can either wait for the ring or
                        // run an inline source's callback, so a callback that blocks here blocks the consumer.)
                        while (size == 0 && onGoing.value() && remaining.get() > 0 && inlineIterators == null) {
                            notEmpty.await();
                        }
                    } catch (final InterruptedException e) {
                        // Restore interrupt status immediately in case a concurrent publication leaves size > 0 and returns true.
                        Thread.currentThread().interrupt();
                        StreamBase.setError(failure, e, onGoing);
                        stopSource.run();
                        notFull.signalAll();
                    }

                    // Drain successful publications before surfacing a later worker failure.
                    if (size > 0) {
                        next = values[head];
                        head = head + 1 == values.length ? 0 : head + 1;
                        size--;
                        state = StreamBase.BUFFERED;
                        notFull.signal();
                    } else if (onGoing.value() && inlineIterators != null) {
                        inline = inlineIterators.peekFirst();
                    } else {
                        // The wait ended with no possible publication. Release the backing storage even when an
                        // earlier close left published values available for the consumer to drain.
                        values = N.EMPTY_LONG_ARRAY;
                        head = 0;
                    }
                } finally {
                    queueLock.unlock();
                }

                if (inline == null) {
                    break;
                }

                // Pull one element from the inline source on this (the consumer's) thread, outside the lock.
                // A nested probe could fill the single lookahead and have this read overwrite it.
                boolean published = false;
                state = StreamBase.SELECTING;

                try {
                    if (inline.hasNext()) {
                        final long value = inline.nextLong();

                        // An inline source can close its own result. Discard an unpublished value in that case.
                        if (onGoing.value()) {
                            next = value;
                            published = true;
                        }
                    }
                } catch (final Throwable e) {
                    // Same handling as a failing pool worker: record it atomically with onGoing under the failure monitor.
                    //noinspection SynchronizationOnLocalVariableOrMethodParameter
                    synchronized (failure) { //NOSONAR
                        if (onGoing.value()) {
                            StreamBase.setError(failure, e, onGoing);
                            stopSource.run();
                        }
                    }
                } finally {
                    state = published ? StreamBase.BUFFERED : StreamBase.UNBUFFERED;
                }

                if (published) {
                    break;
                }

                queueLock.lock();
                try {
                    // closeResource() may have cleared the queue meanwhile.
                    if (inlineIterators != null && inlineIterators.peekFirst() == inline) {
                        inlineIterators.pollFirst();
                        if (inlineIterators.isEmpty()) {
                            inlineIterators = null;
                        }
                        remaining.decrementAndGet();
                    }

                    notFull.signalAll();
                } finally {
                    queueLock.unlock();
                }
            }

            if (state != StreamBase.BUFFERED) {
                // Nothing more will be produced: every worker has finished, a worker failed, or the ring is already
                // closed. Release the futures and any temporary executor now, as the replaced flatMap-based
                // concatenation did when its inner stream ran out, and as start() does when submitting fails: a caller
                // that drains iterator(), or abandons it on a failure, without closing the stream must not keep the
                // pool threads alive. A pending worker failure is still the exception that is thrown.
                try {
                    if (failure.value() != null) {
                        StreamBase.setStopFlagAndThrowException(failure, onGoing);
                    }
                } finally {
                    closeResource();
                }
            }

            return state == StreamBase.BUFFERED;
        }

        @Override
        public long nextLong() {
            if (state != StreamBase.BUFFERED && !hasNext()) {
                throw new NoSuchElementException(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            state = StreamBase.UNBUFFERED;
            return next;
        }

        @Override
        public void run() {
            closeResource();
        }

        @Override
        public void closeResource() {
            synchronized (lifecycleLock) {
                if (closed) {
                    return;
                }

                closed = true;
                // Signal source readers before cancelling futures or running upstream close handlers.
                stopSource.run();
                //noinspection SynchronizationOnLocalVariableOrMethodParameter
                synchronized (failure) { //NOSONAR
                    onGoing.setFalse();
                }
                queueLock.lock();
                try {
                    if (size == 0) {
                        // Preserve buffered values after close, but keep no allocation when the queue is empty.
                        // Workers can still reach their locked stop check, so use an empty array instead of null.
                        values = N.EMPTY_LONG_ARRAY;
                        head = 0;
                    }
                    inlineIterators = null;
                    notEmpty.signalAll();
                    notFull.signalAll();
                } finally {
                    queueLock.unlock();
                }

                try {
                    if (cancelUncompletedThreads && futures != null) {
                        for (final ContinuableFuture<Void> future : futures) {
                            if (future != null && !future.isDone()) {
                                try {
                                    future.cancelAll(true);
                                } catch (final RuntimeException ignored) {
                                    // Match parallel concatenation's best-effort cancellation policy.
                                }
                            }
                        }
                    }
                } finally {
                    workerFactory = null;
                    iterators = List.of();
                    // A reentrant close during submission can leave one last future appended to the old list.
                    // Detach the whole list so the closed ring cannot retain that future or its backing array.
                    futures = List.of();
                    if (executor != null) {
                        StreamBase.shutdownTempExecutor(executor, requestedExecutor);
                    }
                }
            }
        }
    }
}
