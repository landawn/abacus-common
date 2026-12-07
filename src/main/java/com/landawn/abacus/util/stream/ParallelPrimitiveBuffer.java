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
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.DoubleBinaryOperator;
import java.util.function.IntBinaryOperator;
import java.util.function.LongBinaryOperator;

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
 * counterpart of the object stream's parallel concat and zip buffers, used by the parallel primitive streams.
 *
 * <p>{@code concatXxx(iterators, ...)} runs one worker per iterator; each worker drains its iterator into a shared
 * bounded ring ({@link PrimitiveRing}) that the returned stream reads. {@code parallelZip(...)} runs {@code threadNum}
 * workers ({@link ZipWorker}) that take the next tuple from the shared sources under one lock and apply the zip
 * function outside it, so only the zip function runs in parallel. For both families:
 * <ul>
 *   <li>nothing is read from the sources, and no worker is submitted, before the returned stream is first traversed;</li>
 *   <li>the encounter order of the returned stream is unspecified: workers publish values as they produce them;</li>
 *   <li>a {@code null} iterator is treated as empty, and {@code concatXxx} of a {@code null} or empty list returns an
 *       empty stream;</li>
 *   <li>the returned stream owns the ring only. Closing it, exhausting it or a failure it reports stops the workers and
 *       releases their futures and any temporary executor, but never closes the sources: the caller attaches the close
 *       handlers of the streams the iterators came from;</li>
 *   <li>a failure of a source or of the zip function is rethrown to the consumer once the values published before it
 *       have been drained; a failure to submit a worker is thrown by the traversal call that starts the workers.</li>
 * </ul>
 * Values of every element type travel through the ring as {@code long}: the integral types by widening, {@code float}
 * and {@code double} as their raw bits, so NaN payloads and {@code -0.0} are preserved.
 */
final class ParallelPrimitiveBuffer {
    private ParallelPrimitiveBuffer() {
    }

    static ByteStream concatByte(final List<? extends ByteIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return ByteStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final ByteIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static CharStream concatChar(final List<? extends CharIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return CharStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final CharIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ShortStream concatShort(final List<? extends ShortIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return ShortStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final ShortIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static IntStream concatInt(final List<? extends IntIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return IntStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final IntIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static LongStream concatLong(final List<? extends LongIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return LongStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final LongIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static FloatStream concatFloat(final List<? extends FloatIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        if (N.isEmpty(iterators)) {
            return FloatStream.empty();
        }

        final List<LongIterator> workers = new ArrayList<>(iterators.size());

        for (final FloatIterator iterator : iterators) {
            workers.add(toLongIterator(iterator));
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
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

        final PrimitiveRing buffer = new PrimitiveRing(workers, null, cancelUncompletedThreads, asyncExecutor);
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private byte nextA;
                private byte nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextByte();
                        nextB = itB.nextByte();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsByte(nextA, nextB);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC, final ByteTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final ByteIterator itC = iterC == null ? ByteIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private byte nextA;
                private byte nextB;
                private byte nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextByte();
                        nextB = itB.nextByte();
                        nextC = itC.nextByte();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsByte(nextA, nextB, nextC);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final byte valueForNoneA, final byte valueForNoneB,
            final ByteBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private byte nextA;
                private byte nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextByte();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ByteStream parallelZip(final ByteIterator iterA, final ByteIterator iterB, final ByteIterator iterC, final byte valueForNoneA,
            final byte valueForNoneB, final byte valueForNoneC, final ByteTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ByteIterator itA = iterA == null ? ByteIterator.empty() : iterA;
        final ByteIterator itB = iterB == null ? ByteIterator.empty() : iterB;
        final ByteIterator itC = iterC == null ? ByteIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private byte nextA;
                private byte nextB;
                private byte nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextByte();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextByte();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorByteStream(ringByteIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private char nextA;
                private char nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextChar();
                        nextB = itB.nextChar();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsChar(nextA, nextB);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC, final CharTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final CharIterator itC = iterC == null ? CharIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private char nextA;
                private char nextB;
                private char nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextChar();
                        nextB = itB.nextChar();
                        nextC = itC.nextChar();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsChar(nextA, nextB, nextC);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final char valueForNoneA, final char valueForNoneB,
            final CharBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private char nextA;
                private char nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextChar();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static CharStream parallelZip(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC, final char valueForNoneA,
            final char valueForNoneB, final char valueForNoneC, final CharTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final CharIterator itA = iterA == null ? CharIterator.empty() : iterA;
        final CharIterator itB = iterB == null ? CharIterator.empty() : iterB;
        final CharIterator itC = iterC == null ? CharIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private char nextA;
                private char nextB;
                private char nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextChar();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextChar();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorCharStream(ringCharIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private short nextA;
                private short nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextShort();
                        nextB = itB.nextShort();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsShort(nextA, nextB);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC, final ShortTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final ShortIterator itC = iterC == null ? ShortIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private short nextA;
                private short nextB;
                private short nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextShort();
                        nextB = itB.nextShort();
                        nextC = itC.nextShort();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsShort(nextA, nextB, nextC);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final short valueForNoneA, final short valueForNoneB,
            final ShortBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private short nextA;
                private short nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextShort();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static ShortStream parallelZip(final ShortIterator iterA, final ShortIterator iterB, final ShortIterator iterC, final short valueForNoneA,
            final short valueForNoneB, final short valueForNoneC, final ShortTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final ShortIterator itA = iterA == null ? ShortIterator.empty() : iterA;
        final ShortIterator itB = iterB == null ? ShortIterator.empty() : iterB;
        final ShortIterator itC = iterC == null ? ShortIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private short nextA;
                private short nextB;
                private short nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextShort();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextShort();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorShortStream(ringShortIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private int nextA;
                private int nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextInt();
                        nextB = itB.nextInt();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsInt(nextA, nextB);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC, final IntTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final IntIterator itC = iterC == null ? IntIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private int nextA;
                private int nextB;
                private int nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextInt();
                        nextB = itB.nextInt();
                        nextC = itC.nextInt();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsInt(nextA, nextB, nextC);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final int valueForNoneA, final int valueForNoneB,
            final IntBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private int nextA;
                private int nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextInt();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static IntStream parallelZip(final IntIterator iterA, final IntIterator iterB, final IntIterator iterC, final int valueForNoneA, final int valueForNoneB,
            final int valueForNoneC, final IntTernaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads,
            final AsyncExecutor asyncExecutor) {
        final IntIterator itA = iterA == null ? IntIterator.empty() : iterA;
        final IntIterator itB = iterB == null ? IntIterator.empty() : iterB;
        final IntIterator itC = iterC == null ? IntIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private int nextA;
                private int nextB;
                private int nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextInt();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextInt();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorIntStream(ringIntIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private long nextA;
                private long nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextLong();
                        nextB = itB.nextLong();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsLong(nextA, nextB);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC, final LongTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final LongIterator itC = iterC == null ? LongIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private long nextA;
                private long nextB;
                private long nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextLong();
                        nextB = itB.nextLong();
                        nextC = itC.nextLong();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return zipFunction.applyAsLong(nextA, nextB, nextC);
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final long valueForNoneA, final long valueForNoneB,
            final LongBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private long nextA;
                private long nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextLong();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static LongStream parallelZip(final LongIterator iterA, final LongIterator iterB, final LongIterator iterC, final long valueForNoneA,
            final long valueForNoneB, final long valueForNoneC, final LongTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final LongIterator itA = iterA == null ? LongIterator.empty() : iterA;
        final LongIterator itB = iterB == null ? LongIterator.empty() : iterB;
        final LongIterator itC = iterC == null ? LongIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private long nextA;
                private long nextB;
                private long nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextLong();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextLong();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorLongStream(ringLongIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private float nextA;
                private float nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextFloat();
                        nextB = itB.nextFloat();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB));
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC, final FloatTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final FloatIterator itC = iterC == null ? FloatIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private float nextA;
                private float nextB;
                private float nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextFloat();
                        nextB = itB.nextFloat();
                        nextC = itC.nextFloat();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return Float.floatToRawIntBits(zipFunction.applyAsFloat(nextA, nextB, nextC));
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final float valueForNoneA, final float valueForNoneB,
            final FloatBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private float nextA;
                private float nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextFloat();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static FloatStream parallelZip(final FloatIterator iterA, final FloatIterator iterB, final FloatIterator iterC, final float valueForNoneA,
            final float valueForNoneB, final float valueForNoneC, final FloatTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final FloatIterator itA = iterA == null ? FloatIterator.empty() : iterA;
        final FloatIterator itB = iterB == null ? FloatIterator.empty() : iterB;
        final FloatIterator itC = iterC == null ? FloatIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private float nextA;
                private float nextB;
                private float nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextFloat();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextFloat();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorFloatStream(ringFloatIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleBinaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private double nextA;
                private double nextB;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext()) {
                        nextA = itA.nextDouble();
                        nextB = itB.nextDouble();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB));
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC, final DoubleTernaryOperator zipFunction,
            final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final DoubleIterator itC = iterC == null ? DoubleIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private double nextA;
                private double nextB;
                private double nextC;

                @Override
                boolean pull() {
                    // Check every source before advancing any of them so an exhausted later source
                    // does not drop an element already pulled from an earlier source.
                    if (itA.hasNext() && itB.hasNext() && itC.hasNext()) {
                        nextA = itA.nextDouble();
                        nextB = itB.nextDouble();
                        nextC = itC.nextDouble();
                        return true;
                    }

                    return false;
                }

                @Override
                long zip() {
                    return Double.doubleToRawLongBits(zipFunction.applyAsDouble(nextA, nextB, nextC));
                }
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final double valueForNoneA, final double valueForNoneB,
            final DoubleBinaryOperator zipFunction, final int threadNum, final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[2];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private double nextA;
                private double nextB;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextDouble();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
    }

    static DoubleStream parallelZip(final DoubleIterator iterA, final DoubleIterator iterB, final DoubleIterator iterC, final double valueForNoneA,
            final double valueForNoneB, final double valueForNoneC, final DoubleTernaryOperator zipFunction, final int threadNum,
            final boolean cancelUncompletedThreads, final AsyncExecutor asyncExecutor) {
        final DoubleIterator itA = iterA == null ? DoubleIterator.empty() : iterA;
        final DoubleIterator itB = iterB == null ? DoubleIterator.empty() : iterB;
        final DoubleIterator itC = iterC == null ? DoubleIterator.empty() : iterC;
        final MutableBoolean zipOnGoing = MutableBoolean.of(true);
        final List<LongIterator> workers = new ArrayList<>(threadNum);
        final boolean[] done = new boolean[3];

        for (int i = 0; i < threadNum; i++) {
            workers.add(new ZipWorker(workers, zipOnGoing) {
                private double nextA;
                private double nextB;
                private double nextC;

                @Override
                boolean pull() {
                    boolean found = false;

                    if (!done[0] && itA.hasNext()) {
                        nextA = itA.nextDouble();
                        found = true;
                    } else {
                        done[0] = true;
                        nextA = valueForNoneA;
                    }

                    if (!done[1] && itB.hasNext()) {
                        nextB = itB.nextDouble();
                        found = true;
                    } else {
                        done[1] = true;
                        nextB = valueForNoneB;
                    }

                    if (!done[2] && itC.hasNext()) {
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
            });
        }

        final PrimitiveRing buffer = new PrimitiveRing(workers, zipOnGoing, cancelUncompletedThreads, asyncExecutor);
        return new IteratorDoubleStream(ringDoubleIterator(buffer), StreamBase.LocalArrayDeque.of(buffer));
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
     * A worker of a parallel zip. {@link #pull()} takes the next tuple from the shared sources into this worker's own
     * fields, under the lock shared by all workers of the zip; {@link #zip()} applies the zip function to it outside that
     * lock. The subclasses read the typed sources and call the typed zip function directly, so a tuple costs two calls
     * on top of the sources and the function (review 2026-11-27: the previous adapters to {@code LongIterator} and
     * {@code LongBinaryOperator}/{@code LongTernaryOperator} cost two more calls per source and one per tuple). A source
     * or function failure, or the end of the sources, stops every worker of the zip.
     */
    private abstract static class ZipWorker extends LongIterator {
        private final Object lock;
        private final MutableBoolean zipOnGoing;
        private boolean hasNext = false;

        ZipWorker(final Object lock, final MutableBoolean zipOnGoing) {
            this.lock = lock;
            this.zipOnGoing = zipOnGoing;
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
                synchronized (lock) {
                    if (!zipOnGoing.isTrue()) {
                        return false;
                    }

                    try {
                        if (!pull()) {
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
        private final List<LongIterator> iterators;
        private final MutableBoolean sourceOnGoing;
        private final boolean cancelUncompletedThreads;
        private final AsyncExecutor requestedExecutor;
        private final MutableBoolean onGoing = MutableBoolean.of(true);
        private final Holder<Throwable> failure = new Holder<>();
        private final AtomicInteger remaining;
        private final List<ContinuableFuture<Void>> futures;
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
        // the ring stays bounded and nothing is read ahead. Guarded by queueLock.
        private final ArrayDeque<LongIterator> inlineIterators = new ArrayDeque<>();
        private boolean ready;
        private long next;

        // Not called by this class (the factories pass sourceOnGoing explicitly): the unit tests create rings through this
        // constructor reflectively, so it is not dead code.
        private PrimitiveRing(final List<LongIterator> iterators, final boolean cancelUncompletedThreads, final AsyncExecutor requestedExecutor) {
            this(iterators, null, cancelUncompletedThreads, requestedExecutor);
        }

        private PrimitiveRing(final List<LongIterator> iterators, final MutableBoolean sourceOnGoing, final boolean cancelUncompletedThreads,
                final AsyncExecutor requestedExecutor) {
            this.iterators = iterators;
            this.sourceOnGoing = sourceOnGoing;
            this.cancelUncompletedThreads = cancelUncompletedThreads;
            this.requestedExecutor = requestedExecutor;
            remaining = new AtomicInteger(iterators.size());
            futures = cancelUncompletedThreads ? new ArrayList<>(iterators.size()) : null;
        }

        @SuppressWarnings("removal") // ThreadDeath: kept as a fatal error alongside VirtualMachineError, as StreamBase does
        private void start() {
            synchronized (lifecycleLock) {
                if (started || closed) {
                    return;
                }

                started = true;
                final int threadNum = iterators.size();
                final Thread startingThread = Thread.currentThread();

                try {
                    // Inside the try: if either of these fails, the catch below leaves the ring closed and empty
                    // instead of started-but-never-initialized, where the next hasNext() waited forever.
                    values = new long[StreamBase.calculateBufferedSize(threadNum, threadNum)];
                    executor = StreamBase.checkAsyncExecutor(requestedExecutor, threadNum);
                    starting = true;

                    for (int i = 0; i < threadNum && !closed; i++) {
                        final LongIterator iterator = iterators.get(i);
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

                    // Submitted workers own their source references. Keeping this startup list would retain every
                    // source (including captured arrays and mapped collections) after the workers finish.
                    iterators.clear();
                    if (closed && futures != null) {
                        // An inline executor can reenter closeResource() before execute() appends its future.
                        futures.clear();
                    }
                    starting = false;
                    initialized = true;
                } catch (final Throwable e) {
                    // Discard any partial values enqueued before a later worker submission failed, and mark initialized
                    // without recording e in failure so later calls observe a closed empty ring instead of rethrowing e.
                    starting = false;
                    if (sourceOnGoing != null) {
                        sourceOnGoing.setFalse();
                    }
                    //noinspection SynchronizationOnLocalVariableOrMethodParameter
                    synchronized (failure) { //NOSONAR
                        onGoing.setFalse();
                    }
                    queueLock.lock();
                    try {
                        size = 0;
                        values = N.EMPTY_LONG_ARRAY;
                        head = 0;
                        inlineIterators.clear();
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
            if (ready) {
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
                        while (size == 0 && onGoing.value() && remaining.get() > 0 && inlineIterators.isEmpty()) {
                            notEmpty.await();
                        }
                    } catch (final InterruptedException e) {
                        // Restore interrupt status immediately in case a concurrent publication leaves size > 0 and returns true.
                        Thread.currentThread().interrupt();
                        StreamBase.setError(failure, e, onGoing);
                        notFull.signalAll();
                    }

                    // Drain successful publications before surfacing a later worker failure.
                    if (size > 0) {
                        next = values[head];
                        head = head + 1 == values.length ? 0 : head + 1;
                        size--;
                        ready = true;
                        notFull.signal();
                    } else if (onGoing.value() && !inlineIterators.isEmpty()) {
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
                boolean exhausted = false;

                try {
                    if (inline.hasNext()) {
                        final long value = inline.nextLong();

                        // Like a pool worker: a value read while the ring was being closed (possibly by the source
                        // itself) is not published.
                        if (onGoing.value()) {
                            next = value;
                            ready = true;
                        } else {
                            exhausted = true;
                        }
                    } else {
                        exhausted = true;
                    }
                } catch (final Throwable e) {
                    // Same handling as a failing pool worker: record it atomically with onGoing under the failure monitor.
                    //noinspection SynchronizationOnLocalVariableOrMethodParameter
                    synchronized (failure) { //NOSONAR
                        if (onGoing.value()) {
                            StreamBase.setError(failure, e, onGoing);
                        }
                    }

                    exhausted = true;
                }

                if (exhausted) {
                    queueLock.lock();
                    try {
                        // closeResource() may have cleared the queue meanwhile.
                        if (inlineIterators.peekFirst() == inline) {
                            inlineIterators.pollFirst();
                            remaining.decrementAndGet();
                        }

                        notFull.signalAll();
                    } finally {
                        queueLock.unlock();
                    }
                }

                if (ready) {
                    break;
                }
            }

            if (!ready) {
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

            return ready;
        }

        @Override
        public long nextLong() {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            ready = false;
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
                if (sourceOnGoing != null) {
                    // Stop zip workers from pulling new tuples before cancelling futures or running upstream close handlers.
                    sourceOnGoing.setFalse();
                }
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
                    inlineIterators.clear();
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
                    iterators.clear();
                    if (futures != null) {
                        // Cancellation has finished; the handoff no longer needs to keep completed task graphs alive.
                        futures.clear();
                    }
                    if (executor != null) {
                        StreamBase.shutdownTempExecutor(executor, requestedExecutor);
                    }
                }
            }
        }
    }
}
