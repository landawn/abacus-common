package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Seq;

@Tag("unit")
class StreamLimitedCountTest {
    private static final long MAX = Long.MAX_VALUE;

    @Test
    void onlyNewInputCanStartAnotherSlidingWindow() throws Exception {
        assertEquals(0, StreamBase.countSlidingWindows(0, 4, 1, 3));
        assertEquals(1, StreamBase.countSlidingWindows(1, 4, 1, 3));
        assertEquals(MAX, StreamBase.countSlidingWindows(MAX, Integer.MAX_VALUE, 1, Integer.MAX_VALUE - 1));
        assertEquals(MAX - 2, StreamBase.countSlidingWindows(MAX, 3, 1));
        assertEquals(4_294_967_299L, StreamBase.countSlidingWindows(MAX, 1, Integer.MAX_VALUE));

        for (int size = 1; size <= 6; size++) {
            for (int step = 1; step <= 8; step++) {
                final long total = StreamBase.countSlidingWindows(MAX, size, step);
                assertEquals(total, Stream.repeat(1, MAX).sliding(size, step).count());
                assertEquals(total, Seq.repeat(1, MAX).sliding(size, step).count());
                assertEquals(total - 1, Stream.repeat(1, MAX).sliding(size, step).skip(1).count());
                assertEquals(total - 1, Seq.repeat(1, MAX).sliding(size, step).skip(1).count());
            }
        }
    }

    @Test
    void aLimitedCycleCountNeedsNoReplayEvenAtLongMaxValue() {
        final var shortRead = knownSize();
        assertEquals(2, Stream.of(shortRead).cycled().skip(1).limit(2).count());
        assertEquals(2, shortRead.remainingForCount());
        assertEquals(MAX, Stream.of(knownSize()).cycled(MAX).skip(MAX).limit(MAX).count());
        assertEquals(0, Stream.of(knownSize()).cycled(2).skip(10).limit(MAX).count());
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(8).skip(MAX / 7).limit(MAX).count());
        assertEquals(MAX - 1, IntStream.of(knownLongSize()).cycled().limit(MAX).skip(1).count());
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(9).boxed().limit(MAX).count());
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(9).indexed().limit(MAX).count());
        assertEquals(MAX, Stream.defer(() -> Stream.of(knownSize()).cycled(MAX)).limit(MAX).count());
        assertEquals(MAX, LongStream.rangeClosed(Long.MIN_VALUE, MAX).cycled(2).skip(MAX).limit(MAX).count());
    }

    @Test
    void closingDuringALimitedCycleCountStillStopsTheSource() {
        final AtomicReference<IntStream> stream = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        stream.set(IntStream.generate(() -> {
            final int seen = reads.incrementAndGet();
            if (seen == 1) {
                stream.get().close();
            }
            if (seen > 1024) {
                throw new AssertionError("continued reading after close");
            }
            return seen;
        }).cycled().skip(MAX).limit(2));
        assertEquals(0, stream.get().count());
        assertTrue(reads.get() > 0 && reads.get() <= 1024);
    }

    @Test
    void aLimitedCycleCountRunsOnlyThePrefixCallbacksAndClosesOnFailure() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(3, Stream.generate(reads::incrementAndGet).onClose(closes::incrementAndGet).cycled().skipAndLimit(2, 3).count());
        assertEquals(5, reads.getAndSet(0));
        assertEquals(3, IntStream.generate(reads::incrementAndGet).onClose(closes::incrementAndGet).cycled(MAX).limit(7).skip(2).limit(3).count());
        assertEquals(5, reads.getAndSet(0));
        assertEquals(0, Stream.generate(reads::incrementAndGet).cycled().skip(MAX).limit(0).count());
        assertEquals(0, reads.get());

        final IllegalArgumentException failure = new IllegalArgumentException("source");
        final var source = IntStream.generate(() -> {
            if (reads.incrementAndGet() == 3) {
                throw failure;
            }
            return 1;
        }).onClose(closes::incrementAndGet).cycled().skip(2).limit(1);
        assertEquals(failure, assertThrows(IllegalArgumentException.class, source::count));
        assertEquals(3, reads.get());
        assertEquals(3, closes.get());
    }

    @Test
    void indexingDoesNotMaterializeACountedObjectCycle() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(12, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(3).indexed().skip(3).count());
        assertEquals(4, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(2, closes.get());
    }

    @Test
    void indexingDoesNotMaterializeACountedPrimitiveCycle() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(MAX, IntStream.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(8).indexed().skip(MAX / 7).count());
        assertEquals(4, IntStream.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(2, closes.get());
    }

    @Test
    void indexedPositionTracksSuccessfulReadsBeforeARetryableCountFailure() {
        final IntIteratorEx input = new IntIteratorEx() {
            private int calls;

            @Override
            public boolean hasNext() {
                return calls < 4;
            }

            @Override
            public int nextInt() {
                if (++calls == 3) {
                    throw new IllegalStateException("third read");
                }
                return calls;
            }
        };

        try (var indexed = IntStream.of(input).indexed()) {
            final var cursor = indexed.iteratorEx();
            assertThrows(IllegalStateException.class, cursor::count);
            final var item = cursor.next();
            assertEquals(2, item.longIndex());
            assertEquals(4, item.value());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aBoundedReplayLeavesTheFinalValueForTheOuterCallback() {
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> cycle = Stream.defer(() -> Stream.of(1, 2, 3, 4, 5).cycled());
        final Stream<Integer> source = Stream.concat(Stream.of(0), cycle).onLast(seen::add);
        try (Stream<Integer> limited = source.limit(MAX).onLast(seen::add)) {
            final ObjIteratorEx<Integer> it = limited.iteratorEx();
            assertEquals(0, it.next());
            assertTrue(it.hasNext());
            assertEquals(MAX - 2, it.skipBeforeLast(MAX));
            assertTrue(seen.isEmpty());
            assertEquals(1, it.next());
            assertEquals(List.of(1), seen);
            assertFalse(it.hasNext());
        }
    }

    @Test
    void aLimitCanBoundAnEndlessRunOfOverlappingOrGappedWindows() {
        for (final int step : new int[] { 2, 3, 7 }) {
            final Stream<Integer> cycle = Stream.of(1, 2, 3, 4, 5).cycled();
            try (Stream<List<Integer>> stream = cycle.sliding(3, step).limit(MAX)) {
                final ObjIteratorEx<List<Integer>> it = stream.iteratorEx();
                assertEquals(List.of(1, 2, 3), it.next());
                assertTrue(it.hasNext());
                assertEquals(MAX - 2, it.skipBeforeLast(MAX));
                // The last window starts at (MAX - 1) * step. Reduce before multiplying.
                final int offset = (int) ((MAX - 1) % 5 * step % 5);
                assertEquals(List.of(offset + 1, (offset + 1) % 5 + 1, (offset + 2) % 5 + 1), it.next());
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    void anIndexedSeekStaysInTheSelectedCycleAndRespectsIndexOverflow() {
        final Stream<Integer> cycle = Stream.of(1, 2, 3, 4, 5).cycled();
        final ObjIteratorEx<Integer> raw = cycle.iteratorEx();
        try (var indexed = Stream.concat(Stream.of(0), cycle).indexed()) {
            final var it = indexed.iteratorEx();
            assertEquals(0, it.next().value());
            assertTrue(it.hasNext());
            assertEquals(MAX - 1, it.skipBufferedResults(MAX - 1));
            final var last = it.next();
            assertEquals(MAX, last.longIndex());
            assertEquals(2, last.value());
            assertEquals(0, it.skipBufferedResults(1));
            assertThrows(ArithmeticException.class, it::next);
            assertEquals(3, raw.next());
        }

        final AtomicInteger opened = new AtomicInteger();
        final Stream<Integer> suffix = Stream.defer(() -> Stream.of(opened.incrementAndGet()));
        try (var indexed = Stream.concat(Stream.of(3, 4).cycled(2), suffix).indexed()) {
            final var it = indexed.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(4, it.skipBufferedResults(10));
            assertEquals(0, opened.get());
            assertEquals(4, it.next().longIndex());
            assertEquals(1, opened.get());
        }
    }

    @Test
    void lastStopsBeforeConsumingTheFirstUnrepresentableInnerIndex() {
        for (final boolean boxed : new boolean[] { false, true }) {
            final LongStream values = LongStream.rangeClosed(Long.MIN_VALUE, MAX);
            final LongIteratorEx raw = values.iteratorEx();
            final Stream<?> indexed = boxed ? values.boxed().indexed() : values.indexed();
            indexed.iteratorEx().advance(MAX - 3);

            // The outer index starts at zero. Only four values still have valid inner indexes.
            assertThrows(ArithmeticException.class, () -> indexed.indexed().last());
            assertEquals(0L, raw.nextLong());
        }
    }

    @Test
    void indexedBulkSkipsKeepTheLastRepresentablePositionAndRejectOverflow() {
        try (var indexed = IntStream.of(6, 7).cycled().indexed().skip(MAX)) {
            final var cursor = indexed.iteratorEx();
            final var item = cursor.next();
            assertEquals(MAX, item.longIndex());
            assertEquals(7, item.value());
            assertThrows(ArithmeticException.class, cursor::next);
            cursor.advance(MAX);
            cursor.advance(1);
            assertThrows(ArithmeticException.class, cursor::next);
        }
        assertEquals(MAX - 1, Stream.repeat("value", MAX).indexed().skip(MAX - 1).first().get().longIndex());
        assertEquals(MAX, Stream.of("first", "second").cycled().indexed().skip(MAX).first().get().longIndex());
        assertEquals(0, LongStream.rangeClosed(Long.MIN_VALUE, MAX).indexed().limit(0).count());
        assertEquals(2, LongStream.rangeClosed(Long.MIN_VALUE, MAX).indexed().takeLast(2).count());
    }

    @Test
    void indexedCountPreservesCallbacksAndOrderAcrossPrimitiveSpecializations() {
        final List<Integer> seen = new ArrayList<>();
        assertEquals(2, Stream.of(1, 2, 3, 4).onEach(seen::add).indexed().skip(1).limit(2).count());
        assertEquals(List.of(1, 2, 3), seen);
        seen.clear();
        assertEquals(2, IntStream.of(1, 2, 3, 4).onEach(seen::add).indexed().skip(1).limit(2).count());
        assertEquals(List.of(1, 2, 3), seen);

        assertEquals(4, ByteStream.repeat((byte) 1, 3).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(4, CharStream.repeat('x', 3).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(4, ShortStream.repeat((short) 1, 3).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(4, LongStream.repeat(1L, 3).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(4, FloatStream.repeat(1F, 3).cycled(MAX).indexed().takeLast(4).count());
        assertEquals(4, DoubleStream.repeat(1D, 3).cycled(MAX).indexed().takeLast(4).count());
        assertThrows(ArithmeticException.class, () -> DoubleStream.repeat(1D, 3).cycled(MAX).indexed().count());

        final var indexed = IntStream.range(10, 1500).parallel(3).indexed().toList();
        for (final var item : indexed) {
            assertEquals(item.value() - 10, item.index());
        }
    }

    @Test
    void terminalBoundsAreAppliedBeforeCycleSizeOverflowOrBuffering() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(9, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(3).skip(6).count());
        assertEquals(4, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(MAX).takeLast(4).count());
        assertEquals(3, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(MAX).skip(MAX).takeLast(3).count());
        assertEquals(MAX, Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(MAX / 5 + 1).skip(5 - MAX % 5).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(knownSize()).onClose(closes::incrementAndGet).cycled(MAX / 5 + 1).skip(4 - MAX % 5).count());
        assertEquals(5, closes.get());
    }

    @Test
    void primitiveAndBoxedCycleBoundsCountWithoutBuffering() {
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(8).skip(MAX / 7).count());
        assertEquals(0, IntStream.of(knownLongSize()).cycled(6).skip(MAX).count());
        assertEquals(3, IntStream.of(knownLongSize()).cycled(MAX).boxed().takeLast(3).count());
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(8).boxed().skip(MAX / 7).count());
        assertThrows(ArithmeticException.class, () -> IntStream.of(knownLongSize()).cycled(8).skip(MAX / 7 - 1).count());
    }

    @Test
    void boxedCycleCountsKeepDeferredAndWidenedPeriodsUnbuffered() {
        final IntIteratorEx deferred = knownLongSize();
        assertEquals(3, IntStream.defer(() -> IntStream.of(deferred).cycled(MAX)).asDoubleStream().boxed().takeLast(3).count());
        assertFalse(deferred.hasNext());

        final IntIteratorEx skipped = knownLongSize();
        assertEquals(MAX - 2, Stream.defer(() -> IntStream.of(skipped).cycled(7).skip(1).boxed()).skipLast(1).count());
        assertFalse(skipped.hasNext());

        try (IntStream raw = IntStream.of(knownLongSize()).cycled(MAX)) {
            assertEquals(3, Stream.of(raw.iterator()).takeLast(3).count());
        }

        try (Stream<Integer> raw = Stream.of(knownSize()).cycled(MAX)) {
            assertEquals(3, Stream.of(raw.iterator()).takeLast(3).count());
        }

        final IntIteratorEx split = knownLongSize();
        assertEquals(2, IntStream.of(split).cycled(MAX).asLongStream().boxed().splitAt(1).count());
        assertFalse(split.hasNext());
    }

    @Test
    void closingABoundedBoxedCycleCountStopsAnEndlessFirstPeriod() {
        for (final boolean primed : new boolean[] { false, true }) {
            for (final boolean keepTail : new boolean[] { false, true }) {
                final AtomicInteger reads = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final AtomicReference<Stream<Double>> result = new AtomicReference<>();
                final IntStream cycle = IntStream.generate(() -> {
                    final int read = reads.incrementAndGet();
                    if (read == 1) {
                        result.get().close();
                    } else if (read > 1024) {
                        throw new AssertionError("continued reading a cancelled cycle");
                    }
                    return read;
                }).onClose(closes::incrementAndGet).cycled(3);

                if (primed) {
                    assertTrue(cycle.iteratorEx().hasNext());
                }

                final Stream<Double> values = cycle.asDoubleStream().boxed();
                result.set(keepTail ? values.takeLast(3) : values.skipLast(1));
                assertEquals(0, result.get().count());
                assertTrue(reads.get() > 0 && reads.get() <= 1024);
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    void aNewOwnerCanCancelTheWalkOfAnExposedCycle() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<Stream<Integer>> tail = new AtomicReference<>();

        final java.util.function.IntSupplier next = () -> {
            final int read = reads.incrementAndGet();
            if (read == 1) {
                tail.get().close();
            } else {
                throw new AssertionError("raw owner cannot see the tail's close");
            }
            return read;
        };

        try (IntStream raw = IntStream.generate(next::getAsInt).cycled(2)) {
            tail.set(Stream.of(raw.iterator()).takeLast(3));
            assertEquals(0, tail.get().count());
            assertEquals(1, reads.get());
        }

        reads.set(0);
        try (Stream<Integer> raw = Stream.generate(next::getAsInt).cycled(2)) {
            tail.set(Stream.of(raw.iterator()).skipLast(1));
            assertEquals(0, tail.get().count());
            assertEquals(1, reads.get());
        }
    }

    @Test
    void aCappedTailCanCountCyclesOfTheFullLongDomain() {
        assertEquals(3, LongStream.rangeClosed(Long.MIN_VALUE, MAX).cycled(2).boxed().takeLast(3).count());
        assertEquals(3, LongStream.rangeClosed(Long.MIN_VALUE, MAX).boxed().cycled(2).takeLast(3).count());
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, MAX).cycled(2).skip(MAX).count());
    }

    @Test
    void checkingCallbackSafetyDoesNotForceACycleReplayBuffer() {
        assertEquals(MAX - 1, IntStream.of(knownLongSize()).cycled(7).boxed().skipLast(1).count());
        assertEquals(MAX - 2, IntStream.of(knownLongSize()).cycled(7).skip(1).boxed().skipLast(1).count());
        assertEquals(14, Stream.of(knownSize()).cycled(3).skipLast(1).count());
    }

    @Test
    void closingDuringALongCycleSkipStillStopsAnUnboundedSource() {
        final AtomicReference<IntStream> pipeline = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        pipeline.set(IntStream.generate(() -> {
            final int n = reads.incrementAndGet();
            if (n == 1) {
                pipeline.get().close();
            }
            if (n > 1024) {
                throw new AssertionError("continued an unbounded skip after close");
            }
            return n;
        }).onClose(closes::incrementAndGet).cycled(2).skip(MAX));
        assertEquals(0, pipeline.get().count());
        assertTrue(reads.get() > 0 && reads.get() <= 1024);
        assertEquals(1, closes.get());
    }

    @Test
    void countingACycleWithPrefixOrTailStillRunsEachRequiredCallback() {
        final List<Integer> calls = new ArrayList<>();
        assertEquals(0, Stream.of(1, 2, 3).onEach(calls::add).cycled(3).skip(99).count());
        assertEquals(List.of(1, 2, 3), calls);
        calls.clear();
        assertEquals(4, Stream.of(1, 2, 3).onEach(calls::add).cycled(MAX).skip(MAX).takeLast(4).count());
        assertEquals(List.of(1, 2, 3), calls);
        calls.clear();
        assertEquals(1, IntStream.of(1, 2, 3).onEach(calls::add).cycled(MAX).skip(1).limit(1).count());
        assertEquals(List.of(1, 2), calls);
        calls.clear();
        assertEquals(0, IntStream.of(1, 2, 3).onEach(calls::add).cycled(MAX).skip(2).limit(0).count());
        assertTrue(calls.isEmpty());
    }

    @Test
    void countingAFreshCycleDoesNotRequireAReplayCache() {
        final ObjIteratorEx<Integer> source = knownSize();
        assertEquals(15, Stream.of(source).cycled(3).count());
        assertFalse(source.hasNext());
    }

    @Test
    void countingAFreshPrimitiveCycleUsesTheKnownLongSize() {
        final IntIteratorEx source = knownLongSize();
        assertEquals(MAX, IntStream.of(source).cycled(7).count());
        assertFalse(source.hasNext());
    }

    @Test
    void wideningPreservesKnownSizesAndAvoidsFirstRoundBuffers() {
        assertEquals(MAX, ByteStream.repeat((byte) 2, MAX).asIntStream().iteratorEx().remainingForCount());
        assertEquals(MAX, CharStream.repeat('a', MAX).asIntStream().iteratorEx().remainingForCount());
        assertEquals(MAX, ShortStream.repeat((short) 1, MAX).asIntStream().iteratorEx().remainingForCount());
        assertEquals(MAX, IntStream.repeat(1, MAX).asLongStream().iteratorEx().remainingForCount());
        assertEquals(MAX, IntStream.repeat(1, MAX).asFloatStream().iteratorEx().remainingForCount());
        assertEquals(MAX, IntStream.repeat(1, MAX).asDoubleStream().iteratorEx().remainingForCount());
        assertEquals(MAX, LongStream.repeat(1, MAX).asFloatStream().iteratorEx().remainingForCount());
        assertEquals(MAX, LongStream.repeat(1, MAX).asDoubleStream().iteratorEx().remainingForCount());
        assertEquals(MAX, FloatStream.repeat(1, MAX).asDoubleStream().iteratorEx().remainingForCount());

        assertEquals(3, IntStream.of(knownLongSize(true)).asLongStream().limit(3).count());
        assertEquals(MAX, IntStream.of(knownLongSize()).asFloatStream().cycled(7).count());
    }

    @Test
    void wideningForwardsBoundedAndOverflowingCycleCounts() {
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(MAX, IntStream.of(knownLongSize()).cycled(8).asLongStream().asDoubleStream().skip(MAX / 7).limit(MAX).count());
        assertEquals(4, IntStream.of(knownLongSize()).cycled(MAX).asFloatStream().boxed().takeLast(4).count());
        assertThrows(ArithmeticException.class, () -> IntStream.of(knownLongSize()).cycled(8).asDoubleStream().onClose(closed::incrementAndGet).count());
        assertEquals(1, closed.get());
    }

    @Test
    void closingAnEndlessWidenedSourceStopsADeferredStepGap() {
        final AtomicReference<LongStream> pipeline = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        pipeline.set(IntStream.generate(() -> {
            final int n = reads.incrementAndGet();
            if (n == 2) {
                pipeline.get().close();
            }
            if (n > 1025) {
                throw new AssertionError("continued an unbounded widened gap after close");
            }
            return n;
        }).onClose(closes::incrementAndGet).asLongStream().step(MAX));
        final var iter = pipeline.get().iteratorEx();
        assertEquals(1, iter.nextLong());
        assertFalse(iter.hasNext());
        assertTrue(reads.get() > 1 && reads.get() <= 1025);
        assertEquals(1, closes.get());
    }

    @Test
    void wideningRunsOnlyCallbacksInTheRequestedPrefix() {
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(0, IntStream.generate(reads::incrementAndGet).cycled().asFloatStream().limit(0).count());
        assertEquals(0, reads.get());
        assertEquals(7, IntStream.generate(reads::incrementAndGet).cycled().asLongStream().asDoubleStream().skip(2).limit(7).count());
        assertEquals(9, reads.get());

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> IntStream.generate(() -> {
            throw new IllegalStateException();
        }).onClose(closed::incrementAndGet).cycled(3).asDoubleStream().limit(1).count());
        assertEquals(1, closed.get());
    }

    @Test
    void aSteppedCountDoesNotMaterializeAnUncachedKnownPeriod() {
        for (final boolean atomic : new boolean[] { false, true }) {
            // The period reports its size and rejects every attempted element read.
            // Fourteen periods contain twice Long.MAX_VALUE elements before selection.
            assertEquals(MAX, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).count());
            assertEquals(1, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).skip(MAX - 1).count());
            assertEquals(MAX / 4, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).limit(MAX / 4).count());
            assertEquals(MAX / 3 + 1, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).step(3).count());
            assertEquals(MAX, IntStream.of(knownLongSize(atomic)).limit(MAX).cycled(14).step(2).count());
            assertEquals(MAX, IntStream.of(knownLongSize(atomic)).cycled(14).asDoubleStream().step(2).count());
            assertEquals(MAX - 3, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).asDoubleStream().boxed().skipLast(3).count());
            assertEquals(2, IntStream.of(knownLongSize(atomic)).cycled(14).step(2).boxed().splitAt(2).count());
        }
    }

    @Test
    void anOversizedWrappedPeriodStopsAtTheExactSelectedPrefix() {
        assertEquals(MAX / 7, IntStream.of(knownLongSize()).cycled(MAX).step(MAX).limit(MAX / 7).count());
        assertEquals(MAX, IntStream.repeat(7, MAX).limit(MAX).cycled(MAX).step(MAX).limit(MAX).count());
        assertEquals(MAX / 2, IntStream.repeat(7, MAX).limit(MAX).cycled(MAX).step(2).step(MAX).limit(MAX / 2).count());

        final LongStream period = LongStream.rangeClosed(Long.MIN_VALUE, MAX);
        final LongIteratorEx alias = period.iteratorEx();

        // Three selections span 2 * MAX + 1 inputs, leaving the last value of the first period.
        assertEquals(3, period.asDoubleStream().cycled(2).step(MAX).limit(3).count());
        assertEquals(MAX, alias.nextLong());
        assertFalse(alias.hasNext());
    }

    @Test
    void anOverlongLimitCanCountTheWholePeriodWithoutASeek() {
        final IntIteratorEx period = knownLongSize();

        try (IntStream limited = IntStream.of(period).limit(MAX)) {
            assertEquals(MAX / 7, limited.iteratorEx().count());
            assertFalse(period.hasNext());
        }
    }

    private static IntIteratorEx knownLongSize() {
        return knownLongSize(false);
    }

    private static IntIteratorEx knownLongSize(final boolean atomic) {
        return new IntIteratorEx() {
            private long remaining = MAX / 7;

            @Override
            boolean supportsFailureAtomicAdvance() {
                return atomic;
            }

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public int nextInt() {
                throw new AssertionError("a terminal count must not materialize the first round");
            }

            @Override
            public void advance(final long n) {
                remaining -= Math.min(n, remaining);
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public long count() {
                final long size = remaining;
                remaining = 0;
                return size;
            }
        };
    }

    @Test
    void primitiveCopiesCheckTheSelectedSizeBeforeTheFirstOutput() {
        // The synthetic source fails on any read, so a missing preflight cannot exhaust the test heap.
        final AtomicInteger closes = new AtomicInteger();
        final IntIteratorEx source = knownLongSize(true);
        assertThrows(IllegalStateException.class, () -> IntStream.of(source).onClose(closes::incrementAndGet).step(3).toArray());
        assertEquals(MAX / 7, source.remainingForCount());
        assertEquals(1, closes.get());
        assertThrows(IllegalStateException.class, () -> IntStream.of(knownLongSize()).limit(MAX).toIntList());
        assertThrows(IllegalStateException.class, () -> IntStream.of(knownLongSize()).step(3).limit(MAX).toList());
        assertThrows(IllegalStateException.class, () -> IntStream.defer(() -> IntStream.of(knownLongSize())).asDoubleStream().step(3).toArray());

        final List<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> streams = List.of(ByteStream.repeat((byte) 1, MAX), CharStream.repeat('v', MAX),
                ShortStream.repeat((short) 1, MAX), IntStream.repeat(1, MAX), LongStream.repeat(1L, MAX), FloatStream.repeat(1F, MAX),
                DoubleStream.repeat(1D, MAX));

        for (final var stream : streams) {
            try (stream) {
                assertThrows(IllegalStateException.class, () -> stream.step(3).limit(MAX).toArray());
            }
        }

        try (IntStream selections = IntStream.repeat(7, MAX).cycled(MAX).step(2).step(MAX)) {
            final IntIteratorEx cursor = selections.iteratorEx();
            assertTrue(cursor.hasNext());
            // A second stride divides the exact size of the inner step, which exceeds Long.MAX_VALUE.
            assertThrows(IllegalStateException.class, () -> StreamBase.primitiveCopyCapacity(cursor, "array"));
            assertEquals(7, cursor.nextInt());
        }
    }

    @Test
    void primitiveCopiesRespectWideSelectionsDeferredReadsAndCustomDestinations() {
        assertEquals(List.of(Long.MIN_VALUE, -1L, MAX - 1), LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(MAX).toList());
        assertEquals(334, IntStream.range(0, 1_001).step(3).toIntList().internalArray().length);
        assertEquals(List.of(7, 7), IntStream.repeat(7, MAX).step(3).skip(MAX / 3 - 1).toList());

        final AtomicInteger starts = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(List.of(1, 6, 11), IntStream.defer(() -> {
            starts.incrementAndGet();
            return IntStream.generate(reads::incrementAndGet);
        }).step(5).limit(3).toList());
        assertEquals(1, starts.get());
        assertEquals(11, reads.get());

        // An ArrayList subclass may reject the very first add or store fewer values.
        assertThrows(UnsupportedOperationException.class, () -> IntStream.repeat(7, MAX).step(3).toCollection(() -> new ArrayList<Integer>() {
            @Override
            public boolean add(final Integer value) {
                assertEquals(7, value);
                throw new UnsupportedOperationException();
            }
        }));
    }

    @Test
    void oversizedCycleArraysRejectKnownSizesBeforeReadingOrAllocatingTheFirstRound() {
        final AtomicInteger closed = new AtomicInteger();
        final String tooLong = "Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE";
        final String tooLarge = "Cannot create array larger than MAX_ARRAY_SIZE: 5368709120";

        try (Stream<Integer> cycle = Stream.of(knownSize(1)).onClose(closed::incrementAndGet).cycled(1L << 30)) {
            final ObjIteratorEx<Integer> iter = cycle.iteratorEx();
            assertEquals(tooLarge, assertThrows(IllegalStateException.class, iter::toList).getMessage());
            assertEquals(tooLarge, assertThrows(IllegalStateException.class, iter::toArray).getMessage());
            assertEquals(1, iter.next());
        }

        assertEquals(tooLong,
                assertThrows(IllegalStateException.class, () -> Stream.of(knownSize()).onClose(closed::incrementAndGet).cycled(MAX).toArray(Integer[]::new))
                        .getMessage());
        assertEquals(tooLong,
                assertThrows(IllegalStateException.class, () -> IntStream.of(knownLongSize()).onClose(closed::incrementAndGet).cycled(8).toArray())
                        .getMessage());
        assertEquals(3, closed.get());
    }

    @Test
    void knownCycleCountsUseExactLongArithmeticAndCloseOnOverflow() {
        final long rounds = MAX / 7;
        assertEquals(MAX, Stream.repeat("v", 7).cycled(rounds).count());
        assertEquals(MAX, ByteStream.repeat((byte) 1, 7).cycled(rounds).count());
        assertEquals(MAX, CharStream.repeat('v', 7).cycled(rounds).count());
        assertEquals(MAX, ShortStream.repeat((short) 1, 7).cycled(rounds).count());
        assertEquals(MAX, IntStream.repeat(1, 7).cycled(rounds).count());
        assertEquals(MAX, LongStream.repeat(1L, 7).cycled(rounds).count());
        assertEquals(MAX, FloatStream.repeat(1F, 7).cycled(rounds).count());
        assertEquals(MAX, DoubleStream.repeat(1D, 7).cycled(rounds).count());

        final AtomicInteger closes = new AtomicInteger();
        assertThrows(ArithmeticException.class, () -> Stream.repeat("v", 8).onClose(closes::incrementAndGet).cycled(rounds).count());
        assertThrows(ArithmeticException.class, () -> LongStream.repeat(1L, 8).onClose(closes::incrementAndGet).cycled(rounds).count());
        assertEquals(2, closes.get());
    }

    @Test
    void cycleCountsVisitCallbacksOnceAndRespectDownstreamLimits() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(15, Stream.of(1, 2, 3).onEach(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet).cycled(5).count());
        assertEquals(3, reads.get());
        assertEquals(2, IntStream.of(1, 2, 3).onEach(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet).cycled(5).limit(2).count());
        assertEquals(5, reads.get());
        assertEquals(0, Stream.of(1, 2, 3).onEach(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet).cycled(5).limit(0).count());
        assertEquals(5, reads.get());
        assertEquals(3, closes.get());
    }

    @Test
    void cycleCountsPreserveCallbacksAndCloseWhenASourceFails() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final IntIteratorEx source = new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (reads.incrementAndGet() == 2) {
                    throw new IllegalStateException("stopped");
                }
                return 1;
            }

            @Override
            public long count() {
                throw new AssertionError("delegating count would bypass nextInt callbacks");
            }
        };

        final IntStream cycle = IntStream.of(source).onClose(closes::incrementAndGet).cycled(MAX);
        assertEquals("stopped", assertThrows(IllegalStateException.class, cycle::count).getMessage());
        assertEquals(2, reads.get());
        assertEquals(1, closes.get());
        cycle.close();
        assertEquals(1, closes.get());
    }

    @Test
    void countingTheTailOfAHugeFiniteSourceDoesNotRequireAnExactTotal() {
        assertEquals(4, Stream.of(1, 2).cycled(MAX).takeLast(4).count());
        assertEquals(4, Stream.of(List.of(1, 2).iterator()).cycled(MAX).takeLast(4).count());
        assertEquals(4, LongStream.rangeClosed(Long.MIN_VALUE, MAX).boxed().takeLast(4).count());
        assertEquals(2, IntStream.of(IntIteratorEx.of(1, 2, 3)).cycled(MAX).boxed().takeLast(2).count());
    }

    @Test
    void nestedTailBoundsAlsoPreserveCallbacksAndOverflowChecks() {
        final AtomicInteger seen = new AtomicInteger();
        assertEquals(4, Stream.of(1, 2).cycled(MAX).skipRange(2, 7).takeLast(4).count());
        assertEquals(4, Stream.of(1, 2).cycled(MAX).skipLast(2).takeLast(4).count());
        assertEquals(4, Stream.of(1, 2).cycled(MAX).mapFirst(x -> seen.incrementAndGet()).takeLast(4).count());
        assertEquals(1, seen.get());
        assertEquals(4, Stream.concat(Stream.repeat(1, MAX), Stream.repeat(2, 1)).takeLast(4).count());
        assertThrows(ArithmeticException.class, () -> Stream.concat(Stream.repeat(1, MAX), Stream.repeat(2, 1)).count());
    }

    @Test
    void concatCountsSizedInputsInBulkAcrossNestedPrefixesAndTailBounds() {
        final List<Integer> seen = new ArrayList<>();
        final var first = knownSize();
        final var last = knownSize(1);
        final Stream<Integer> tail = Stream.concat(Stream.of(8, 9).onEach(seen::add), Stream.of(last).mapFirst(i -> {
            seen.add(i);
            return i;
        }));

        assertEquals(3, Stream.concat(Stream.of(first).onClose(() -> seen.add(-1)), tail).skip(7).takeLast(3).count());
        assertEquals(List.of(-1, 8, 9, 1), seen);
        assertFalse(first.hasNext());
        assertFalse(last.hasNext());
        assertEquals(MAX / 7 - 3, Stream.concat(IntStream.of(knownLongSize()).boxed(), Stream.just(2)).skipLast(4).count());
    }

    @Test
    void concatSkipsOnlyTheCurrentlySelectedSeriesWithoutOpeningTheNextInput() {
        final AtomicInteger opened = new AtomicInteger();
        try (Stream<Integer> stream = Stream.concat(Stream.repeat(1, 4), Stream.defer(() -> {
            opened.incrementAndGet();
            return Stream.just(9);
        }))) {
            final var cursor = stream.iteratorEx();
            assertEquals(0, cursor.skipBufferedResults(5));
            assertTrue(cursor.hasNext());
            assertEquals(4, cursor.skipBufferedResults(5));
            assertEquals(0, opened.get());
            assertEquals(9, cursor.next());
            assertFalse(cursor.hasNext());
            assertEquals(1, opened.get());
        }

        try (Stream<Integer> stream = Stream.concat(Stream.just(-1), Stream.concat(Stream.range(0, 5000)))) {
            final var cursor = stream.iteratorEx();
            assertEquals(-1, cursor.next());
            assertEquals(0, cursor.next());
            assertEquals(3999, cursor.skipBufferedResults(3999));
            assertEquals(4000, cursor.next());
        }
    }

    @Test
    void skipLastSubtractsBothEndsBeforeCheckingForOverflow() {
        final long rounds = 1L << 62;
        assertEquals(MAX, Stream.of(1, 2).cycled(rounds).skipLast(1).count());
        assertEquals(MAX, Stream.of(List.of(1, 2)).cycled(rounds + 1).skipLast(2).skip(1).count());
        assertEquals(MAX, LongStream.rangeClosed(Long.MIN_VALUE, MAX).boxed().skipLast(2).skip(MAX).count());
        assertEquals(MAX - 1, Stream.repeat("item", MAX).skipLast(1).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(1, 2).cycled(rounds + 1).skipLast(2).count());
    }

    @Test
    void skipLastOnlyBulkCountsSourcesWithNoOutstandingCallbacks() {
        assertEquals(3, Stream.of(knownSize()).skipLast(2).count());
        assertEquals(3, Stream.of(knownSize()).takeLast(4).skipLast(1).count());
        assertEquals(3, Stream.defer(() -> Stream.of(knownSize()).takeLast(4)).skipLast(1).count());

        final AtomicInteger reads = new AtomicInteger();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).onEach(i -> reads.incrementAndGet()).skipLast(2).count());
        assertEquals(5, reads.get());
    }

    private static ObjIteratorEx<Integer> knownSize() {
        return knownSize(0);
    }

    private static ObjIteratorEx<Integer> knownSize(final int allowedReads) {
        return new ObjIteratorEx<>() {
            private int remaining = 5;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                if (remaining > 5 - allowedReads) {
                    remaining--;
                    return 5 - remaining;
                }
                throw new AssertionError("the remaining count is already known");
            }

            @Override
            public void advance(final long n) {
                remaining -= (int) Math.min(n, remaining);
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public long count() {
                final int total = remaining;
                remaining = 0;
                return total;
            }
        };
    }

    @Test
    void skipLastPassesThroughAPrefixWithoutForcingTheTail() {
        assertEquals(2, Stream.of(knownSize()).takeLast(4).skip(1).skipLast(1).count());
        assertEquals(2, Stream.defer(() -> Stream.of(knownSize()).takeLast(4).skip(1)).skipLast(1).count());
    }

    @Test
    void overflowingSkipsStillCountAnUntouchedTailWithoutBufferingIt() {
        assertEquals(0, Stream.of(knownSize()).takeLast(4).skip(1).skip(MAX).count());
        assertEquals(0, Stream.of(knownSize()).takeLast(4).skipLast(1).skip(MAX).count());
        assertEquals(0, Stream.defer(() -> Stream.of(knownSize()).takeLast(4)).skip(1).skipLast(1).skip(MAX).count());
        assertEquals(0, Stream.of(1, 2).cycled(MAX).takeLast(4).skip(MAX).skip(1).count());

        final AtomicInteger callbacks = new AtomicInteger();
        assertEquals(0, Stream.of(1, 2, 3).onEach(i -> callbacks.incrementAndGet()).takeLast(2).skip(1).skip(MAX).count());
        assertEquals(3, callbacks.get());
    }

    @Test
    void skipLastEvaluatesTheFirstMapperBeforeCountingTheRest() {
        final AtomicInteger first = new AtomicInteger();
        assertEquals(4, Stream.of(knownSize(1)).mapFirst(first::addAndGet).skipLast(1).count());
        assertEquals(1, first.get());
        assertEquals(4, Stream.of(1, 2).cycled(MAX).mapFirst(first::addAndGet).skipLast(1).takeLast(4).count());
        assertEquals(2, first.get());

        final List<Integer> order = new ArrayList<>();
        assertEquals(3, Stream.of(List.of(1, 2).iterator()).onEach(order::add).cycled(2).mapFirst(i -> {
            order.add(10 * i);
            return i;
        }).skipLast(1).count());
        assertEquals(List.of(1, 10, 2), order);
    }

    @Test
    void skipLastWalksUnknownSourcesEvenThroughDelegatingStages() {
        final AtomicInteger reads = new AtomicInteger();
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return reads.get() < 5;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }

            @Override
            public long count() {
                throw new AssertionError("count would skip the source's next callbacks");
            }
        };
        assertEquals(3, Stream.defer(() -> Stream.of(source).takeLast(4)).skipLast(1).count());
        assertEquals(5, reads.get());
    }

    @Test
    void skipLastCountsNestedTailsAndConcatenationsWithoutMaterializingTheInput() {
        assertEquals(3, Stream.of(1, 2).cycled(MAX).takeLast(4).skipLast(1).count());
        assertEquals(MAX, Stream.concat(Stream.repeat(1, MAX), Stream.just(2)).skipLast(1).count());
        assertEquals(MAX - 1, Stream.concat(Stream.repeat(1, MAX), Stream.just(2)).skipLast(1).skipLast(1).count());
    }

    @Test
    void countUsesOnlyTheBoundedPartOfAKnownSource() {
        final IntIteratorEx source = new IntIteratorEx() {
            private long remaining = MAX;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public int nextInt() {
                throw new AssertionError("a sized source should be advanced in bulk");
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                assertTrue(n <= remaining);
                remaining -= n;
            }
        };
        try (IntStream limited = IntStream.of(source).limit(MAX - 2).skip(1).limit(MAX)) {
            final IntIteratorEx iter = limited.iteratorEx();
            assertEquals(MAX - 3, iter.count());
            assertEquals(2, source.remainingForCount());
            assertEquals(0, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void immutableStringSlicesExposeTheirRemainingUtf16Length() {
        try (var stream = CharStream.of("z\uD83D\uDE00ab", 1, 5)) {
            final var iter = stream.iteratorEx();
            assertEquals(4, iter.remainingForCount());
            iter.advance(2);
            assertEquals(2, iter.remainingForCount());
            assertEquals('a', iter.nextChar());
            assertEquals(1, iter.remainingForCount());
            assertEquals(1, iter.count());
            assertEquals(0, iter.remainingForCount());
        }
        assertEquals(0, CharStream.of("abc", 1, 1).limit(MAX).count());
        assertEquals(2, CharStream.of("abc", 1, 3).limit(MAX).count());
    }

    @Test
    void repeatedValuesSupportEveryElementType() {
        assertEquals(MAX - 7, Stream.repeat(null, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, ByteStream.repeat((byte) 1, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, CharStream.repeat('a', MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, ShortStream.repeat((short) 1, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, IntStream.repeat(1, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, LongStream.repeat(1, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, FloatStream.repeat(Float.NaN, MAX).limit(MAX - 7).count());
        assertEquals(MAX - 7, DoubleStream.repeat(-0.0, MAX).limit(MAX - 7).count());
    }

    @Test
    void boxedCyclesApplySkipsBeforeCountingAnUncachedFirstRound() {
        final long rounds = 1L << 62;
        assertEquals(MAX, IntStream.of(IntIteratorEx.of(1, 2)).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, ByteStream.of(ByteIteratorEx.of((byte) 1, (byte) 2)).cycled(rounds).boxed().skipRange(1, 2).count());
        assertEquals(MAX, CharStream.of(CharIteratorEx.of('a', 'b')).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, ShortStream.of(ShortIteratorEx.of((short) 1, (short) 2)).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, LongStream.of(LongIteratorEx.of(1, 2)).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, FloatStream.of(FloatIteratorEx.of(1, 2)).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, DoubleStream.of(DoubleIteratorEx.of(1, 2)).cycled(rounds).boxed().skip(1).count());
        assertEquals(MAX, IntStream.defer(() -> IntStream.of(IntIteratorEx.of(1, 2)).cycled(rounds + 1)).skip(1).boxed().skip(2).count());
        assertEquals(MAX, Stream.defer(() -> Stream.of(List.of(1, 2).iterator()).cycled(rounds)).skip(1).count());
        assertThrows(ArithmeticException.class, () -> IntStream.of(IntIteratorEx.of(1, 2)).cycled(rounds + 1).boxed().skip(2).count());
    }

    @Test
    void deferredSizesRespectTheLimitAndDoNotForceAnUnusedSupplier() {
        final AtomicInteger starts = new AtomicInteger();
        assertEquals(0, Stream.defer(() -> Stream.just(starts.incrementAndGet())).limit(0).count());
        assertEquals(0, IntStream.defer(() -> IntStream.of(starts.incrementAndGet())).limit(0).count());
        assertEquals(0, starts.get());

        try (IntStream source = IntStream.defer(() -> IntStream.repeat(starts.incrementAndGet(), MAX))) {
            assertEquals(MAX, source.iteratorEx().remainingForCount());
            assertEquals(MAX - 1, source.limit(MAX - 1).count());
        }
        try (Stream<Long> source = Stream.defer(() -> Stream.repeat((long) starts.incrementAndGet(), MAX))) {
            assertEquals(MAX, source.iteratorEx().remainingForCount());
            assertEquals(MAX - 2, source.limit(MAX - 2).count());
        }
        assertEquals(2, starts.get());

        final AtomicInteger reads = new AtomicInteger();
        assertEquals(2, Stream.defer(() -> IntStream.of(1, 2, 3).peek(x -> reads.incrementAndGet()).cycled(MAX).boxed()).limit(2).count());
        assertEquals(2, reads.get());
    }

    @Test
    void fullWidthRangesAreCappedBeforeOverflowChecks() {
        assertEquals(MAX, LongStream.rangeClosed(Long.MIN_VALUE, MAX).limit(MAX).count());
        assertEquals(MAX, LongStream.rangeClosed(MAX, Long.MIN_VALUE, -1).skip(MAX).limit(MAX).count());
        assertEquals(2, LongStream.rangeClosed(Long.MIN_VALUE, MAX).skip(MAX).skip(MAX).limit(MAX).count());
        assertEquals(1, LongStream.range(Long.MIN_VALUE, MAX).skip(MAX).skip(MAX).limit(MAX).count());
        assertEquals(MAX, Stream.rangeClosed(Long.MIN_VALUE, MAX).limit(MAX).count());
        assertEquals(MAX, Stream.rangeClosed(Long.MIN_VALUE, 0L).skip(2).count());
        assertEquals(MAX, Stream.rangeClosed(Long.MIN_VALUE, 0L).skipRange(2, 4).count());
        assertThrows(ArithmeticException.class, () -> Stream.rangeClosed(Long.MIN_VALUE, 0L).skip(1).count());

        assertEquals(1L << 32, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).limit(MAX).count());
        assertEquals(1L << 31, IntStream.range(Integer.MAX_VALUE, Integer.MIN_VALUE, -2).limit(MAX).count());
        assertEquals(3, ByteStream.rangeClosed((byte) 3, (byte) 1, (byte) -1).limit(9).count());
        assertEquals(4, CharStream.range('f', 'a', -1).skip(1).limit(9).count());
        assertEquals(2, ShortStream.range((short) 1, (short) 6, (short) 2).skip(1).limit(9).count());
    }

    @Test
    void limitedCountResumesAfterReadsAndStopsAtTheActualEnd() {
        final LongIteratorEx input = LongStream.rangeClosed(Long.MIN_VALUE, MAX).iteratorEx();
        try (LongStream limited = LongStream.of(input).limit(MAX)) {
            final LongIteratorEx iter = limited.iteratorEx();
            assertEquals(Long.MIN_VALUE, iter.nextLong());
            assertEquals(MAX - 1, iter.count());
            assertEquals(-1L, input.nextLong());
            assertFalse(iter.hasNext());
        }

        try (IntStream limited = IntStream.of(1, 2, 3).cycled(2).limit(20)) {
            final IntIteratorEx iter = limited.iteratorEx();
            iter.advance(2);
            assertEquals(3, iter.nextInt());
            assertEquals(3, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void cachedCyclesUseTheSaturatedCountOnlyAfterTheFirstRound() {
        assertEquals(MAX, Stream.of(1, 2).cycled().limit(MAX).count());
        assertEquals(MAX, Stream.of(List.of(1, 2, 3).iterator()).cycled(MAX).limit(MAX).count());
        assertEquals(MAX, IntStream.of(1, 2).cycled(MAX).skip(1).limit(MAX).count());
        assertEquals(MAX, IntStream.of(IntIteratorEx.of(1, 2)).cycled().limit(MAX).count());
        assertEquals(MAX - 1, DoubleStream.of(2, 3).cycled(MAX / 2).limit(MAX).count());
        assertEquals(MAX - 2, Stream.of(List.of(1, 2).iterator()).cycled(MAX / 2).skip(1).limit(MAX).count());
        assertEquals(0, Stream.of(List.of().iterator()).cycled(MAX).limit(MAX).count());
        assertEquals(0, IntStream.of(IntIteratorEx.empty()).cycled().limit(MAX).count());
    }

    @Test
    void callbacksAndShortCircuitsStayObservable() {
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(4, LongStream.rangeClosed(Long.MIN_VALUE, MAX).onEach(v -> calls.incrementAndGet()).skip(2).limit(4).count());
        assertEquals(6, calls.get());

        calls.set(0);
        assertEquals(3, Stream.generate(() -> {
            assertTrue(calls.incrementAndGet() <= 3, "must not try to complete the first round");
            return 1;
        }).cycled(MAX).limit(3).count());
        assertEquals(3, calls.get());
        assertEquals(0, IntStream.generate(() -> {
            throw new AssertionError("zero limit must not initialize a source");
        }).skip(1).limit(0).count());
    }

    @Test
    void throwingReadPreservesTheRemainingLimit() {
        final AtomicInteger calls = new AtomicInteger();
        try (var limited = Stream.generate(() -> {
            if (calls.incrementAndGet() == 2) {
                throw new IllegalStateException("transient read");
            }
            return calls.get();
        }).limit(3)) {
            final ObjIteratorEx<Integer> iter = limited.iteratorEx();
            assertThrows(IllegalStateException.class, iter::count);
            assertEquals(2, iter.count());
            assertEquals(4, calls.get());
        }
    }
}
