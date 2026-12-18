package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Array;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class CycleTraversalTest {
    @Test
    void windowCountIncludesTheBufferedPrefixAndDeliversTheLastCallbackOnce() {
        final long rounds = Long.MAX_VALUE;
        try (Stream<Integer> values = Stream.of(7).cycled(rounds).dropWhile(v -> false)) {
            // Reading the first nonmatch takes the source below the wide-count threshold.
            final ObjIteratorEx<Integer> cursor = values.iteratorEx();
            assertEquals(BigInteger.valueOf(rounds), cursor.wideRemainingForCount());
            assertEquals(rounds, values.sliding(1, 1).count());
            assertFalse(cursor.hasNext());
        }

        final List<Integer> seen = new ArrayList<>();
        assertEquals(rounds, Stream.of(0, 1).cycled(rounds).dropWhile(v -> false).onLast(seen::add).sliding(2, 2).count());
        assertEquals(List.of(1), seen);

        final List<Long> last = new ArrayList<>();
        assertEquals(1L << 62, LongStream.rangeClosed(Long.MIN_VALUE, rounds).boxed().onLast(last::add).split(4).count());
        assertEquals(List.of(rounds), last);
    }

    @Test
    void groupedCountsMeasureTheRemainingInputAfterTheFirstMapperRuns() {
        final long rounds = Long.MAX_VALUE;
        for (final Stream<Integer> cycle : List.of(Stream.of(0, 1, 2).cycled(rounds), IntStream.of(0, 1, 2).cycled(rounds).boxed(),
                Stream.of(List.of(0, 1, 2).iterator()).cycled(rounds), Stream.defer(() -> Stream.of(0, 1, 2).cycled(rounds)))) {
            final ObjIteratorEx<Integer> source = cycle.iteratorEx();
            final AtomicInteger calls = new AtomicInteger();
            final long result = cycle.mapFirst(value -> {
                calls.incrementAndGet();
                source.advance(3);
                return value;
            }).split(3).count();

            assertEquals(rounds - 1, result);
            assertEquals(1, calls.get());
            assertFalse(source.hasNext());
        }
    }

    @Test
    void anOverflowingWindowCountRetainsANullFirstResultForRetry() {
        for (final Stream<Integer> input : List.of(Stream.of(0, 1, 2), Stream.of(List.of(0, 1, 2).iterator()))) {
            final AtomicInteger first = new AtomicInteger();
            final AtomicInteger last = new AtomicInteger();
            try (Stream<List<Integer>> groups = input.cycled(Long.MAX_VALUE).mapFirst(value -> {
                first.incrementAndGet();
                return null;
            }).onLast(v -> last.incrementAndGet()).sliding(2, 2)) {
                final ObjIteratorEx<List<Integer>> cursor = groups.iteratorEx();
                assertThrows(ArithmeticException.class, cursor::count);
                assertThrows(ArithmeticException.class, cursor::count);
                assertEquals(Arrays.asList(null, 1), cursor.next());
                assertEquals(List.of(2, 0), cursor.next());
                assertEquals(1, first.get());
                assertEquals(0, last.get());
            }
        }
    }

    @Test
    void jumpingAcrossGroupedLookaheadLeavesTheLastValueForItsMapper() {
        final class Positions extends ObjIteratorEx<Long> {
            long position;
            int reads;
            int jumps;

            @Override
            public boolean hasNext() {
                return position < Long.MAX_VALUE;
            }

            @Override
            public Long next() {
                // Bound the work even if a regression attempts to walk the entire range.
                assertTrue(++reads < 64 && hasNext());
                return position++;
            }

            @Override
            public void advance(final long n) {
                assertTrue(++jumps < 64);
                position += Math.min(n, Long.MAX_VALUE - position);
            }

            @Override
            long remainingForCount() {
                return Long.MAX_VALUE - position;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }
        }

        final Positions range = new Positions();
        final List<List<Long>> last = new ArrayList<>();
        final long count = Stream.of(range).mapLast(v -> -1L).dropWhile(v -> v == 0).sliding(3, 3).onLast(last::add).count();
        assertEquals(Long.MAX_VALUE / 3, count);
        assertEquals(List.of(List.of(Long.MAX_VALUE - 3, Long.MAX_VALUE - 2, -1L)), last);
        assertFalse(range.hasNext());

        final Positions stepped = new Positions();
        final List<Long> mapped = new ArrayList<>();
        final List<List<Long>> values = Stream.of(stepped).dropWhile(v -> false).onLast(mapped::add).sliding(1, 1).step(Long.MAX_VALUE).toList();
        assertEquals(List.of(List.of(0L)), values);
        assertEquals(List.of(Long.MAX_VALUE - 1), mapped);
        assertFalse(stepped.hasNext());
    }

    @ParameterizedTest
    @ValueSource(longs = { 2, Long.MAX_VALUE })
    void takingTheTailIncludesDropWhileLookaheadAndMapsOnlyTheLastValue(final long rounds) {
        final AtomicInteger predicates = new AtomicInteger();
        final AtomicInteger mappings = new AtomicInteger();
        // mapLast probes one value ahead. With two rounds only this pending value is
        // skipped. With MAX rounds the remaining distance exceeds a signed long.
        final List<Integer> tail = Stream.of(0, 1, 2).cycled(rounds).dropWhile(value -> {
            predicates.incrementAndGet();
            return value < 1;
        }).mapLast(value -> {
            mappings.incrementAndGet();
            return value + 10;
        }).takeLast(3).toList();

        assertEquals(List.of(0, 1, 12), tail);
        assertEquals(2, predicates.get());
        assertEquals(1, mappings.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void stepResumesTheUnfinishedGapAfterACycleReadFails(final boolean finite) {
        checkInterruptedGap(finite, onRead -> ByteStream.of(new byte[] { 0, 1, 2, 3, 4 }).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> CharStream.of(new char[] { 0, 1, 2, 3, 4 }).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> ShortStream.of(new short[] { 0, 1, 2, 3, 4 }).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> IntStream.of(0, 1, 2, 3, 4).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> LongStream.of(0, 1, 2, 3, 4).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> FloatStream.of(0, 1, 2, 3, 4).onEach(v -> onRead.run()));
        checkInterruptedGap(finite, onRead -> DoubleStream.of(0, 1, 2, 3, 4).onEach(v -> onRead.run()));
    }

    private static void checkInterruptedGap(final boolean finite, final Function<Runnable, ? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> input) {
        final AtomicInteger reads = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("interrupted gap");
        final var source = input.apply(() -> {
            if (reads.incrementAndGet() == 3) {
                throw failure;
            }
        });

        try (var result = (finite ? source.cycled(2) : source.cycled()).step(4)) {
            final Iterator<?> values = result.iterator();
            final Object first = values.next();
            assertSame(failure, assertThrows(IllegalStateException.class, values::hasNext));
            // Only 1 reached the cache before 2 failed. The retry skips 3 and 4, then replays 0.
            assertEquals(first, values.next());
            assertEquals(5, reads.get());
            assertEquals(!finite, values.hasNext());
        }
    }

    @Test
    void boxedGroupsDivideTheExactPrimitiveCycleSizeBeforeCheckingForOverflow() {
        final long rounds = Long.MAX_VALUE;
        final AtomicInteger visits = new AtomicInteger();
        for (final Stream<?> cycle : List.of(ByteStream.of((byte) 1, (byte) 2).cycled(rounds).asIntStream().boxed(),
                CharStream.of('a', 'b').cycled(rounds).boxed(), ShortStream.of((short) 1, (short) 2).cycled(rounds).boxed(),
                IntStream.of(1, 2).cycled(rounds).boxed(), LongStream.of(1, 2, 3).cycled(rounds).skip(rounds).boxed(),
                FloatStream.of(1, 2).onEach(v -> visits.incrementAndGet()).cycled(rounds).boxed(), DoubleStream.of(1, 2).cycled(rounds).boxed(),
                IntStream.range(0, 2).cycled(rounds).boxed(), Stream.defer(() -> LongStream.of(1, 2).cycled(rounds).boxed()))) {
            final ObjIteratorEx<?> retained = cycle.iteratorEx();
            assertEquals(rounds, cycle.split(2).count());
            assertFalse(retained.hasNext());
        }
        assertEquals(2, visits.get());
        assertEquals(rounds, DoubleStream.of(1, 2, 3).cycled(rounds).boxed().sliding(3, 3).count());
        assertEquals(1L << 62, LongStream.rangeClosed(Long.MIN_VALUE, rounds).asDoubleStream().boxed().split(4).count());
        assertEquals(1L << 62, LongStream.rangeClosed(Long.MIN_VALUE, rounds).cycled(2).boxed().split(8).count());

        try (Stream<Integer> result = IntStream.of(1, 2, 3).cycled(rounds).boxed()) {
            final ObjIteratorEx<Integer> values = result.iteratorEx();
            final ObjIteratorEx<?> groups = result.split(2).iteratorEx();
            assertThrows(ArithmeticException.class, groups::count);
            assertEquals(1, values.next());
        }
    }

    @Test
    void aWideStrideIncludesTheBufferedDropWhileBoundaryExactlyOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final long rounds = Long.MAX_VALUE;
        try (Stream<Integer> result = Stream.of(0, 1, 2, 3).cycled(rounds).dropWhile(value -> {
            calls.incrementAndGet();
            return value < 2;
        })) {
            final ObjIteratorEx<Integer> values = result.iteratorEx();
            assertTrue(values.hasNext());
            final BigInteger remaining = BigInteger.valueOf(rounds).multiply(BigInteger.valueOf(4)).subtract(BigInteger.TWO);
            assertEquals(remaining, values.wideRemainingForCount());
            assertEquals(remaining, values.seekableSize());
            // MAX is congruent to -1 modulo 4, so the selections are 2, 1, 0, 3.
            assertEquals(List.of(0, 3), result.step(rounds).skip(2).toList());
            assertFalse(values.hasNext());
            assertEquals(3, calls.get());
        }
    }

    @Test
    void wideTailPositionAndArrayRoundOffsetsPreserveTheNextElement() {
        final long rounds = Long.MAX_VALUE;
        try (LongStream cycle = LongStream.rangeClosed(Long.MIN_VALUE, rounds).cycled(rounds)) {
            // Check the seek first so a regression cannot fall back to billions of advances.
            final LongIteratorEx values = cycle.iteratorEx();
            assertTrue(values instanceof AbstractStream.WidePosition);
            final BigInteger total = BigInteger.valueOf(rounds).shiftLeft(64);
            assertEquals(total, ((AbstractStream.WidePosition) values).wideSize());
            assertEquals(rounds, cycle.last().get());
            assertFalse(values.hasNext());
        }

        try (Stream<Integer> cycle = IntStream.of(new int[] { -1, 1, 2, 3, -1 }, 1, 4).cycled(rounds).boxed()) {
            final ObjIteratorEx<Integer> values = cycle.iteratorEx();
            assertEquals(BigInteger.valueOf(rounds).multiply(BigInteger.valueOf(3)), values.wideRemainingForCount());
            assertEquals(1, cycle.step(3).skip(rounds - 1).limit(1).count());
            assertArrayEquals(new Object[] { 2, 3 }, values.toArray());
        }
    }

    @Test
    void wideningPreservesAReplayCursorAcrossLimitedCounts() {
        try (DoubleStream source = LongStream.range(10, 13).cycled(2).asDoubleStream()) {
            final DoubleIteratorEx saved = source.iteratorEx();
            assertEquals(2, DoubleStream.of(saved).limit(2).count());
            assertEquals(12, saved.nextDouble());
        }

        try (Stream<Double> source = ByteStream.range((byte) 1, (byte) 4).cycled(2).skip(1).asIntStream().asLongStream().asDoubleStream().boxed()) {
            final ObjIteratorEx<Double> saved = source.iteratorEx();
            assertEquals(2, Stream.of(saved).limit(2).count());
            assertArrayEquals(new Object[] { 1d, 2d, 3d }, saved.toArray());
        }
    }

    @Test
    void splitDiscardsAllRemainingRoundsThroughSelectedPrimitiveViews() {
        final long max = Long.MAX_VALUE;
        final Supplier<LongStream> cycles = () -> LongStream.rangeClosed(Long.MIN_VALUE, max).cycled(max);
        for (final LongStream source : List.of(cycles.get(), cycles.get().skip(1), LongStream.defer(cycles), LongStream.empty().appendIfEmpty(cycles),
                cycles.get().ifEmpty(() -> {
                    throw new AssertionError();
                }))) {
            try (Stream<Double> boxed = source.asDoubleStream().boxed()) {
                final ObjIteratorEx<Double> saved = boxed.iteratorEx();
                assertTrue(saved.hasNext());
                // Check the dispatch before asking for more than Long.MAX_VALUE whole rounds of advance().
                assertEquals(ObjIteratorEx.SplitTraversal.CYCLE, saved.traversalForSplit(false));
                try (var parts = boxed.splitAt(1)) {
                    parts.iteratorEx().advance(2);
                    assertFalse(saved.hasNext());
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void splitCanCancelAFirstPeriodBehindWidening(final boolean finite) {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<Stream<Double>> active = new AtomicReference<>();
        final LongStream source = LongStream.generate(() -> {
            final int read = reads.incrementAndGet();
            if (read == 10) {
                active.get().close();
            }
            if (read > StreamBase.SCAN_CLOSED_CHECK_INTERVAL) {
                throw new AssertionError("The split kept filling a closed cycle");
            }
            return read;
        });

        try (Stream<Double> boxed = LongStream.defer(() -> finite ? source.cycled(2) : source.cycled()).asDoubleStream().boxed()) {
            active.set(boxed);
            try (var parts = boxed.splitAt(1)) {
                parts.iteratorEx().advance(2);
                assertTrue(reads.get() >= 10 && reads.get() <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void longStepOverAnUnfinishedCycleChecksForClose(final boolean finite) {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<IntStream> active = new AtomicReference<>();
        final IntStream source = IntStream.generate(() -> {
            final int read = reads.incrementAndGet();
            if (read == 10) {
                active.get().close();
            }
            if (read > 1024) {
                throw new AssertionError("The step kept filling a closed cycle");
            }
            return read;
        });

        try (IntStream result = (finite ? source.cycled(2) : source.cycled()).step(Long.MAX_VALUE)) {
            active.set(result);
            final IntIteratorEx cursor = result.iteratorEx();
            assertEquals(1, cursor.nextInt());
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::nextInt);
            assertTrue(reads.get() >= 10 && reads.get() <= 1024);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void firstRoundCallbacksCannotConsumeLaterElements(final boolean finite) {
        checkFirstRound(finite, check -> Stream.of(1, 2, 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> ByteStream.of((byte) 1, (byte) 2, (byte) 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> CharStream.of((char) 1, (char) 2, (char) 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> ShortStream.of((short) 1, (short) 2, (short) 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> IntStream.of(1, 2, 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> LongStream.of(1, 2, 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> FloatStream.of(1, 2, 3).onEach(x -> check.run()));
        checkFirstRound(finite, check -> DoubleStream.of(1, 2, 3).onEach(x -> check.run()));
    }

    private static void checkFirstRound(final boolean finite, final Function<Runnable, ? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> input) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final var source = input.apply(() -> {
            if (calls.incrementAndGet() == 2) {
                final IteratorEx<?> cursor = active.get();
                cursor.advance(0);
                assertThrows(IllegalStateException.class, cursor::hasNext);
                assertThrows(IllegalStateException.class, cursor::next);
                assertThrows(IllegalStateException.class, () -> cursor.advance(1));
                if (finite) {
                    assertThrows(IllegalStateException.class, cursor::count);
                }
            }
        });

        try (var result = finite ? source.cycled(2) : source.cycled()) {
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            assertEquals(0, calls.get());
            cursor.advance(2);
            final List<Integer> values = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final Object value = cursor.next();
                values.add(value instanceof Character c ? (int) c : ((Number) value).intValue());
            }

            assertEquals(List.of(3, 1, 2, 3), values);
            assertEquals(3, calls.get());
            assertEquals(!finite, cursor.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void recursiveProbeCannotFreezeTheCacheWhileTheSourceReportsExhaustion(final boolean finite) {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final Iterator<Integer> input = new Iterator<>() {
            private final Iterator<Integer> values = Arrays.asList(1, null, 3).iterator();
            private boolean checked;

            @Override
            public boolean hasNext() {
                if (!values.hasNext() && !checked) {
                    checked = true;
                    assertThrows(IllegalStateException.class, active.get()::hasNext);
                }

                return values.hasNext();
            }

            @Override
            public Integer next() {
                return values.next();
            }
        };

        final Stream<Integer> source = Stream.of(input);
        try (Stream<Integer> result = finite ? source.cycled(2) : source.cycled()) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            final List<Integer> values = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                values.add(cursor.next());
            }

            assertEquals(Arrays.asList(1, null, 3, 1, null, 3), values);
            assertEquals(!finite, cursor.hasNext());
        }
    }

    @Test
    void aFailedBulkReadLeavesPendingValuesForTheNextAttempt() {
        final AtomicReference<IntIteratorEx> active = new AtomicReference<>();
        final AtomicInteger attempts = new AtomicInteger();
        final IntIteratorEx input = new IntIteratorEx() {
            private int value;

            @Override
            public boolean hasNext() {
                return value < 4;
            }

            @Override
            public int nextInt() {
                final int call = attempts.incrementAndGet();
                if (call == 3) {
                    active.get().nextInt();
                } else if (call == 4) {
                    // The failed count has buffered 1 and 2, but this second drain still owns them.
                    assertThrows(IllegalStateException.class, active.get()::nextInt);
                }

                return ++value;
            }
        };

        try (IntStream result = IntStream.of(input).cycled(2)) {
            final IntIteratorEx cursor = result.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::count);
            cursor.advance(1);
            assertArrayEquals(new int[] { 2, 3, 4, 1, 2, 3, 4 }, cursor.toArray());
            assertEquals(5, attempts.get());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aPartiallyConsumedCycleChecksTheFullResultBeforeReadingMore() {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                assertTrue(reads.get() < 2, "The size check must never materialize a large cycle");
                return reads.incrementAndGet();
            }

            @Override
            long remainingForCount() {
                assertThrows(IllegalStateException.class, active.get()::hasNext);
                return Integer.MAX_VALUE - reads.get();
            }
        };

        try (Stream<Integer> result = Stream.of(input).cycled(2)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(1, cursor.next());
            final String message = "Cannot create array larger than MAX_ARRAY_SIZE: 4294967293";
            assertEquals(message, assertThrows(IllegalStateException.class, cursor::toArray).getMessage());
            assertEquals(message, assertThrows(IllegalStateException.class, cursor::toList).getMessage());
            assertEquals(message, assertThrows(IllegalStateException.class, () -> cursor.toArray(new Integer[0])).getMessage());
            assertEquals(1, reads.get());
            assertEquals(2, cursor.next());
        }
    }

    @Test
    void aFailedSizeProbePreservesThePendingSuffixAndExactOverflowBoundary() {
        final AtomicInteger reads = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException();
        final LongIteratorEx input = new LongIteratorEx() {
            private boolean failed;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                assertTrue(reads.get() < 2);
                return reads.incrementAndGet();
            }

            @Override
            long remainingForCount() {
                if (!failed) {
                    failed = true;
                    throw failure;
                }

                return Long.MAX_VALUE / 2 + 1 - reads.get();
            }
        };

        try (LongStream result = LongStream.of(input).cycled(2)) {
            final LongIteratorEx cursor = result.iteratorEx();
            cursor.advance(1);
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::toArray));
            final String message = "Cannot create array larger than MAX_ARRAY_SIZE: " + Long.MAX_VALUE;
            assertEquals(message, assertThrows(IllegalStateException.class, cursor::toList).getMessage());
            assertEquals(1, reads.get());
            assertEquals(2, cursor.nextLong());
        }
    }

    @Test
    void aPartialCountCanUseAnExactSizeWithoutReadingAnotherElement() {
        for (final int mode : new int[] { 0, 1, 2, 3 }) {
            final AtomicInteger first = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
                private long left = Integer.MAX_VALUE;

                @Override
                public boolean hasNext() {
                    return left != 0;
                }

                @Override
                public Integer next() {
                    assertEquals(1, reads.incrementAndGet(), "The source must be counted without a replay cache");
                    left--;
                    return 5;
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    return true;
                }

                @Override
                long remainingForCount() {
                    return left;
                }

                @Override
                public void advance(final long n) {
                    assertEquals(left, n);
                    left = 0;
                }
            };

            final Stream<Integer> result = Stream.of(input).cycled(2).onFirst(first::set);
            final long size = 2L * Integer.MAX_VALUE;
            switch (mode) {
                case 0 -> assertEquals(size, result.count());
                case 1 -> assertEquals(size - 5, result.skip(5).count());
                case 2 -> assertEquals(3, result.takeLast(3).count());
                case 3 -> assertEquals(3, result.skip(1).takeLast(3).count());
                default -> throw new AssertionError();
            }
            assertEquals(5, first.get());
            assertEquals(1, reads.get());
            assertFalse(input.hasNext());
        }
    }

    @Test
    void aFailedAtomicAdvanceLeavesTheCyclePositionAvailableForRetry() {
        final AtomicReference<IntIteratorEx> active = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        final AtomicInteger advances = new AtomicInteger();
        final IntIteratorEx input = new IntIteratorEx() {
            private int position;

            @Override
            public boolean hasNext() {
                return position < 4;
            }

            @Override
            public int nextInt() {
                return ++position;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                assertThrows(IllegalStateException.class, active.get()::nextInt);
                return true;
            }

            @Override
            long remainingForCount() {
                return 4 - position;
            }

            @Override
            public void advance(final long n) {
                assertThrows(IllegalStateException.class, active.get()::count);
                if (advances.getAndIncrement() == 0) {
                    throw failure;
                }
                position += (int) n;
            }
        };

        try (IntStream cycle = IntStream.of(input).cycled(3)) {
            final IntIteratorEx cursor = cycle.iteratorEx();
            active.set(cursor);
            assertEquals(1, cursor.nextInt());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::count));
            assertEquals(2, cursor.nextInt());
            assertEquals(10, cursor.count());
            assertEquals(2, advances.get());
            assertFalse(input.hasNext());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void anOverflowingManualCountCanResumeAtTheSameElement() {
        try (LongStream cycle = LongStream.range(20, 24).cycled(Long.MAX_VALUE)) {
            final LongIteratorEx cursor = cycle.iteratorEx();
            assertEquals(20, cursor.nextLong());
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(21, cursor.nextLong());
            cursor.advance(2);
            assertEquals(20, cursor.nextLong());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void closingATailDuringTheFirstMapperLeavesTheSourceSuffix(final boolean take) {
        final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
        final Stream<Integer> source = Stream.repeat(3, 16);
        final ObjIteratorEx<Integer> original = source.iteratorEx();
        final Stream<Integer> mapped = source.cycled(3).onFirst(v -> active.get().close()).skip(4);

        try (Stream<Integer> tail = take ? mapped.takeLast(2) : mapped.skipLast(2)) {
            active.set(tail);
            assertEquals(0, tail.count());
            assertEquals(15, original.count());
        }
    }

    @Test
    void aFirstMapperCanShortenTheSourceBeforeTheTailCount() {
        final Stream<Integer> source = IntStream.range(0, 16).boxed();
        final ObjIteratorEx<Integer> original = source.iteratorEx();
        final AtomicInteger first = new AtomicInteger();
        final long count = source.cycled(3).mapFirst(value -> {
            first.incrementAndGet();
            original.advance(2);
            return value;
        }).skipLast(3).count();
        assertEquals(39, count);
        assertEquals(1, first.get());
        assertFalse(original.hasNext());
    }

    @Test
    void aLimitedCountStillLeavesReplayableValuesForARetainedCursor() {
        final Stream<Integer> cycle = Stream.repeat(7, 12).cycled(2);
        final ObjIteratorEx<Integer> cursor = cycle.iteratorEx();
        final AtomicInteger first = new AtomicInteger();
        assertEquals(4, cycle.onFirst(first::set).limit(4).count());
        assertEquals(7, first.get());
        assertEquals(7, cursor.next());
        assertEquals(19, cursor.count());
    }

    @Test
    void ordinaryFallbackCountsStillUseThePublicIteratorMethod() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            private int remaining = 6;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                return remaining--;
            }

            @Override
            public long count() {
                calls.incrementAndGet();
                final int total = remaining;
                remaining = 0;
                return total;
            }

            @Override
            protected long countForTerminal(final long skipped, final long cap) {
                throw new AssertionError("Unexpected terminal delegation to a custom iterator");
            }
        };

        assertEquals(4, Stream.of(input).onFirst(x -> calls.incrementAndGet()).appendIfEmpty(42).skip(2).count());
        assertEquals(2, calls.get());
        assertFalse(input.hasNext());

        final Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(Long.MAX_VALUE).onFirst(x -> calls.incrementAndGet());
        assertEquals(Long.MAX_VALUE, cycle.appendIfEmpty(42).skip(Long.MAX_VALUE).count());
        assertEquals(3, calls.get());
    }

    // The virtual source can report billions of values. A second read fails immediately.
    private static final class CompactInput extends IntIteratorEx implements StreamBase.PrimitiveSeries<Integer> {
        private long left;
        private int reads;

        CompactInput(final long size) {
            left = size;
        }

        @Override
        public boolean hasNext() {
            return left > 0;
        }

        @Override
        public int nextInt() {
            assertEquals(1, ++reads);
            left--;
            return 7;
        }

        @Override
        long remainingForCount() {
            return left;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            left = Math.max(0, left - n);
        }

        @Override
        public long count() {
            final long remaining = left;
            left = 0;
            return remaining;
        }

        @Override
        public Integer boxedAt(final long index) {
            throw new AssertionError("No rank lookup is needed for a count");
        }

        @Override
        public StreamBase.PrimitiveSeries<Integer> detachForLookup() {
            throw new AssertionError("No array is needed for a count");
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError("No rank selection is needed for a count");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aCompoundSkipCountsCompactCyclesWithoutReadingPastAClose(final boolean boxFirst) {
        for (final boolean close : new boolean[] { false, true }) {
            final CompactInput input = new CompactInput(16);
            final IntStream source = IntStream.of(input);
            // The total is 2 * Long.MAX_VALUE + 18. The two skips and skipLast together remove all but 14.
            final long rounds = Long.MAX_VALUE / 8 + 2;
            final Stream<Integer> cycle = boxFirst ? source.boxed().cycled(rounds) : source.cycled(rounds).boxed();
            final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> result = cycle.onFirst(value -> {
                assertEquals(7, value);
                calls.incrementAndGet();
                if (close) {
                    active.get().close();
                }
            }).skip(Long.MAX_VALUE).skipLast(4).skip(Long.MAX_VALUE);
            active.set(result);

            assertEquals(close ? 0 : 14, result.count());
            assertEquals(1, calls.get());
            assertEquals(1, input.reads);
            assertEquals(close ? 15 : 0, input.left);
        }
    }

    @Test
    void aFullLongRangeKeepsItsUnsignedLengthUntilTheCompoundSkipIsSubtracted() {
        try (Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).cycled(2).boxed()) {
            final ObjIteratorEx<Long> cursor = cycle.iteratorEx();
            assertEquals(Long.MIN_VALUE, cursor.next());
            // Two full rounds contain 2^65 elements. An overflowing count must leave this position intact.
            assertThrows(ArithmeticException.class, () -> cursor.tryCountCycleRemainder(0, Long.MAX_VALUE, BigInteger.ONE.shiftLeft(64)));
            final BigInteger skipped = BigInteger.ONE.shiftLeft(65).subtract(BigInteger.valueOf(8));
            assertEquals(7, cursor.tryCountCycleRemainder(0, Long.MAX_VALUE, skipped));
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void adjacentSkipsCanRemoveMoreThanLongMaxFromACompactCycle(final boolean boxFirst) {
        final CompactInput input = new CompactInput(Long.MAX_VALUE);
        final IntStream period = IntStream.of(input);
        final Stream<Integer> cycle = boxFirst ? period.boxed().cycled(3) : period.cycled(3).boxed();
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final Stream<Integer> skipped = cycle.onFirst(v -> assertThrows(IllegalStateException.class, active.get()::hasNext)).skip(Long.MAX_VALUE);
        active.set(skipped.iteratorEx());

        assertEquals(Long.MAX_VALUE, skipped.skip(Long.MAX_VALUE).count());
        assertEquals(1, input.reads);
        assertFalse(input.hasNext());
        assertFalse(active.get().hasNext());
    }

    @Test
    void aPrimitiveCycleSubtractsTheEntirePrefixBeforeCheckingForOverflow() {
        final CompactInput input = new CompactInput(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, IntStream.of(input).cycled(3).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());
        assertEquals(0, input.reads);
        assertFalse(input.hasNext());

        final CompactInput overflow = new CompactInput(Long.MAX_VALUE);
        final IntStream result = IntStream.of(overflow).cycled(4).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, result::count);
        assertEquals(Long.MAX_VALUE, overflow.left);
    }

    @Test
    void aFirstHookOnEachSideOfTheCycleStillVisitsOnlyTheRequestedPrefix() {
        final CompactInput input = new CompactInput(1_000_000_000L);
        final AtomicInteger inside = new AtomicInteger();
        final AtomicInteger outside = new AtomicInteger();
        final Stream<Integer> period = IntStream.of(input).boxed().mapFirst(x -> {
            inside.incrementAndGet();
            return x + 1;
        });
        final Stream<Integer> result = period.cycled(2).onFirst(outside::set).skip(999_999_983L).limit(7);

        assertEquals(7, result.count());
        assertEquals(1, input.reads);
        assertEquals(1, inside.get());
        assertEquals(8, outside.get());
        assertEquals(10, input.left);
    }

    @Test
    void choosingAFallbackOrOpeningADeferredStreamKeepsTheCycleCountBounds() {
        final CompactInput period = new CompactInput(Long.MAX_VALUE);
        final Stream<Integer> input = IntStream.of(period).boxed().cycled(2);
        assertEquals(Long.MAX_VALUE, input.appendIfEmpty(1).skip(Long.MAX_VALUE).count());
        assertFalse(period.hasNext());

        final CompactInput second = new CompactInput(Long.MAX_VALUE);
        final AtomicInteger first = new AtomicInteger();
        final Stream<Integer> deferred = Stream.defer(() -> IntStream.of(second).boxed().cycled(4).onFirst(first::set));
        assertEquals(11, deferred.skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).takeLast(11).count());
        assertEquals(7, first.get());
        assertEquals(1, second.reads);
        assertFalse(second.hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aRetainedCursorCanCrossTheEntireLongDomain(final boolean boxFirst) {
        final LongStream domain = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE);
        final Stream<Long> cycle = boxFirst ? domain.boxed().cycled(2) : domain.cycled(2).boxed();
        final ObjIteratorEx<Long> retained = cycle.iteratorEx();
        assertTrue(retained.hasNext());

        // Two maximum-length skips leave two elements in the first pass.
        assertEquals(3, cycle.skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).limit(3).count());
        assertEquals(Long.MIN_VALUE + 1, retained.next());
        assertThrows(ArithmeticException.class, retained::count);
        if (boxFirst) {
            assertThrows(IllegalStateException.class, retained::toArray);
            assertThrows(IllegalStateException.class, retained::toList);
        }

        retained.advance(Long.MAX_VALUE);
        retained.advance(Long.MAX_VALUE - 3);
        assertEquals(3, retained.remainingForCount());
        if (boxFirst) {
            assertThrows(ArrayStoreException.class, () -> retained.toArray(new String[3]));
            assertEquals(3, retained.remainingForCount());
        }
        assertArrayEquals(new Long[] { Long.MAX_VALUE - 2, Long.MAX_VALUE - 1, Long.MAX_VALUE, null, 9L }, retained.toArray(new Long[] { 5L, 6L, 7L, 8L, 9L }));
        assertFalse(retained.hasNext());
    }

    @Test
    void aLargeSkipRetainsFirstHookResultsAndRespectsTheRawSourceAlias() {
        final long length = Integer.MAX_VALUE + 93L;
        final LongStream raw = LongStream.range(0, length);
        final LongIteratorEx source = raw.iteratorEx();
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Long> cycle = raw.boxed().mapFirst(x -> {
            calls.incrementAndGet();
            return -1L;
        }).cycled(3);
        final ObjIteratorEx<Long> retained = cycle.iteratorEx();
        assertEquals(7, cycle.skip(length - 12).limit(7).count());
        assertEquals(length - 5, retained.next());
        assertEquals(length - 4, source.nextLong());
        assertEquals(length - 3, retained.next());
        retained.advance(2);

        // The raw alias removed one value, so the next pass is one element shorter.
        assertEquals(-1L, retained.next());
        retained.advance(length - 6);
        assertEquals(length - 5, retained.next());
        assertEquals(length - 3, retained.next());
        assertEquals(length + 1, retained.count());
        assertEquals(1, calls.get());
    }

    @Test
    void aHugeLimitedCountOpensEachPrimitiveSupplierOnce() {
        final long length = Integer.MAX_VALUE + 23L;
        for (int shape = 0; shape < 2; shape++) {
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<LongStream> open = () -> {
                calls.incrementAndGet();
                return LongStream.range(0, length);
            };
            final LongStream period = shape == 0 ? LongStream.defer(open) : LongStream.empty().appendIfEmpty(open);
            final LongStream cycle = period.cycled(3);
            final LongIteratorEx saved = cycle.iteratorEx();
            assertEquals(0, calls.get());
            assertEquals(7, cycle.skip(length).limit(7).count());
            assertEquals(1, calls.get());
            assertEquals(7, saved.nextLong());
            assertEquals(2 * length - 8, saved.count());
        }
    }

    @Test
    void aStoppedPeriodCanReplayOnlyThePrefixThatWasRead() {
        final long n = Integer.MAX_VALUE + 17L;
        final Stream<Long> cycle = Stream.defer(() -> LongStream.range(0, n + 100).boxed()).cycled(3);
        final ObjIteratorEx<Long> retained = cycle.iteratorEx();
        assertTrue(retained.hasNext());

        assertEquals(3, cycle.skip(n - 3).limit(3).count());
        assertEquals(0L, retained.next());
        assertEquals(2 * n - 1, retained.count());
    }

    @Test
    void directRepetitionsKeepTheOriginalReferenceAndFloatingPointBits() {
        final Object item = new Object();
        final Stream<Object> cycle = Stream.repeat(item, Long.MAX_VALUE).cycled(3);
        final ObjIteratorEx<Object> retained = cycle.iteratorEx();
        assertTrue(retained.hasNext());
        assertEquals(2, cycle.skip(Long.MAX_VALUE - 3).limit(2).count());
        assertSame(item, retained.next());
        assertSame(item, retained.next());

        final long bits = 0xfff0_57ac_eace_0001L;
        final Stream<Double> doubles = DoubleStream.repeat(Double.longBitsToDouble(bits), Long.MAX_VALUE).boxed().cycled(3);
        final ObjIteratorEx<Double> cursor = doubles.iteratorEx();
        assertTrue(cursor.hasNext());
        assertEquals(1, doubles.skip(Long.MAX_VALUE - 3).limit(1).count());
        final Double first = cursor.next();
        assertEquals(bits, Double.doubleToRawLongBits(first));
        assertNotSame(first, cursor.next());
        cursor.advance(Long.MAX_VALUE - 2);
        assertSame(first, cursor.next());
        cursor.advance(2);
        assertEquals(Long.MAX_VALUE - 1, cursor.count());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void compactReplaySurvivesLargeCountsAndMultipleAdvances(final boolean finite) {
        checkCompactReplay(finite, "value", Stream::repeat);
        checkCompactReplay(finite, (byte) -7, ByteStream::repeat);
        checkCompactReplay(finite, '\u4E2D', CharStream::repeat);
        checkCompactReplay(finite, (short) -800, ShortStream::repeat);
        checkCompactReplay(finite, 1_000, IntStream::repeat);
        checkCompactReplay(finite, -2_000L, LongStream::repeat);
        checkCompactReplay(finite, -0.0f, FloatStream::repeat);
        checkCompactReplay(finite, -0.0d, DoubleStream::repeat);
    }

    private static <T> void checkCompactReplay(final boolean finite, final T value,
            final BiFunction<T, Long, ? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> repeat) {
        // Keep a single period small enough for a failed optimization to finish. The requested prefix still exceeds an array.
        final long length = (1L << 20) + 17;
        final int rounds = 2_050;
        final var period = repeat.apply(value, length);
        try (var cycle = finite ? period.cycled(rounds) : period.cycled()) {
            final IteratorEx<?> saved = (IteratorEx<?>) cycle.iterator();
            assertEquals(5, cycle.skip(rounds * length - 7).limit(5).count());
            assertTrue(saved.hasNext());
            assertEquals(value, saved.next());
            saved.advance(1);
            assertEquals(!finite, saved.hasNext());
            if (finite) {
                assertThrows(NoSuchElementException.class, saved::next);
                assertEquals(0, saved.count());
            }
        }

        // A subsequent count on a cursor already in replay crosses into the next round.
        final var started = repeat.apply(value, length);
        try (var cycle = finite ? started.cycled(2) : started.cycled()) {
            final IteratorEx<?> saved = (IteratorEx<?>) cycle.iterator();
            saved.advance(length - 2);
            assertEquals(4, cycle.skip(1).limit(4).count());
            assertEquals(value, saved.next());
            if (finite) {
                assertEquals(length - 4, saved.count());
            }
        }

        final var input = repeat.apply(value, length);
        try (var cycle = finite ? input.cycled(2) : input.cycled()) {
            final IteratorEx<?> cursor = (IteratorEx<?>) cycle.iterator();
            assertEquals(value, cursor.next());
            cursor.advance(length - 2);
            cursor.advance(length - 3);
            assertTrue(cursor.hasNext());
            assertEquals(value, cursor.next());
            if (finite) {
                final Object suffix = cycle.toArray();
                assertEquals(3, Array.getLength(suffix));
                for (int i = 0; i < 3; i++) {
                    assertEquals(value, Array.get(suffix, i));
                }
                assertFalse(cursor.hasNext());
            } else {
                assertEquals(List.of(value, value, value), cycle.limit(3).toList());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aRepeatedRotationReplaysBothSidesOfTheWrap(final boolean finite) {
        final long length = (1L << 32) + 137;
        final Stream<Long> period = LongStream.range(0, length).boxed().rotated(4_097);
        try (Stream<Long> cycle = finite ? period.cycled(2) : period.cycled()) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            values.advance(4_095);
            assertTrue(values.supportsFailureAtomicAdvance());
            final Long beforeWrap = values.next();
            assertEquals(length - 2, beforeWrap);
            assertEquals(length - 1, values.next());
            assertEquals(0L, values.next());
            assertEquals(1L, values.next());

            // Cross the boundary in one skip, then revisit the same boxed positions.
            values.advance(length - 4);
            assertSame(beforeWrap, values.next());
            assertEquals(length - 1, values.next());
            assertEquals(0L, values.next());
            if (finite) {
                assertEquals(length - 4_098, values.count());
            }
        }
    }

    @Test
    void aLeftRotationCanReplayAnUnsignedPositionAndCopyItsLastValues() {
        try (Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().rotated(-2).cycled(2)) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            values.advance(Long.MAX_VALUE);
            values.advance(Long.MAX_VALUE - 2);
            final Long first = values.next();
            assertEquals(Long.MAX_VALUE - 1, first);
            assertEquals(Long.MAX_VALUE, values.next());
            assertEquals(Long.MIN_VALUE, values.next());
            assertEquals(Long.MIN_VALUE + 1, values.next());
            values.advance(Long.MAX_VALUE);
            values.advance(Long.MAX_VALUE - 2);
            final Long[] suffix = cycle.toArray(Long[]::new);
            assertArrayEquals(new Long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE + 1 }, suffix);
            assertSame(first, suffix[0]);
        }
    }

    @Test
    void anAliasMayAdvanceAcrossTheRotationBeforeAReplay() {
        final long length = (1L << 32) + 89;
        final Stream<Long> period = LongStream.range(0, length).boxed().rotated(4_097);
        final ObjIteratorEx<Long> alias = period.iteratorEx();
        try (Stream<Long> cycle = period.cycled(2)) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            values.advance(4_095);
            assertEquals(length - 2, values.next());
            assertEquals(length - 1, alias.next());
            assertEquals(0L, values.next());
            values.advance(length - 3);
            assertEquals(length - 2, values.next());
            assertEquals(0L, values.next());
        }
    }

    @Test
    void aFullLongRangeReplaysDistinctWrappersAcrossTheSignBoundary() {
        try (Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled(2)) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            values.advance(4_096);
            final Long negative = values.next();
            // Each read followed by this skip moves exactly 2^63 positions.
            values.advance(Long.MAX_VALUE);
            final Long positive = values.next();
            assertEquals(Long.MIN_VALUE + 4_096, negative);
            assertEquals(4_096L, positive);

            values.advance(Long.MAX_VALUE);
            assertSame(negative, values.next());
            values.advance(Long.MAX_VALUE);
            assertSame(positive, values.next());
            assertEquals(Long.MAX_VALUE - 4_096, values.count());
        }
    }

    @Test
    void copyingFromTheLastPageOfAFullLongRangeRestoresTheObservedValues() {
        try (Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled(2)) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            values.advance(Long.MAX_VALUE);
            values.advance(Long.MAX_VALUE - 18);
            final Long first = values.next();
            values.advance(6);
            final Long eighth = values.next();
            values.advance(Long.MAX_VALUE);
            values.advance(Long.MAX_VALUE - 6);

            final Long[] suffix = cycle.toArray(Long[]::new);
            assertEquals(20, suffix.length);
            assertSame(first, suffix[0]);
            assertSame(eighth, suffix[7]);
            for (int i = 0; i < suffix.length; i++) {
                assertEquals(Long.MAX_VALUE - 19 + i, suffix[i]);
            }
        }
    }

    @Test
    void copyingFromInsideAPagePreservesTheWrappedPositionsAndTheirIdentities() {
        // Force the same compact representation used by large count windows
        // with a small period so every possible starting offset can be checked.
        final int length = 37;
        for (int start = 0; start < length; start++) {
            try (Stream<Double> input = DoubleStream.repeat(-0.0, length).boxed()) {
                final var cycle = StreamBase.CycleReplay.forPrefix(input.iteratorEx(), 3);
                final Object[] first = new Object[length];
                for (int i = 0; i < length; i++) {
                    first[i] = cycle.next();
                    assertEquals(-0.0, first[i]);
                    if (i > 0) {
                        assertNotSame(first[i - 1], first[i]);
                    }
                }

                cycle.advance(start);
                final Double[] rest = new Double[2 * length - start];
                cycle.copyTo(rest, rest.length);
                for (int i = 0; i < rest.length; i++) {
                    assertSame(first[(start + i) % length], rest[i]);
                }
                assertFalse(cycle.hasNext());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void replayKeepsRangeGapsAndBoxedIdentityWhenCollectingTheSuffix(final boolean asArray) {
        final int length = (1 << 20) + 100;
        final IntStream range = IntStream.range(0, length);
        final IntIteratorEx raw = range.iteratorEx();
        try (Stream<Integer> cycle = range.boxed().cycled(2)) {
            final ObjIteratorEx<Integer> cursor = cycle.iteratorEx();
            cursor.advance(4_096);
            final Integer observed = cursor.next();
            assertEquals(4_096, observed);
            // Moving the source separately removes three values from both the current and replayed period.
            raw.advance(3);
            assertEquals(4_100, cursor.next());
            final long period = length - 3L;
            cursor.advance(period - 4_098);
            assertEquals(0, cursor.next());
            cursor.advance(4_095);
            assertSame(observed, cursor.next());
            assertEquals(4_100, cursor.next());
            cursor.advance(period - 4_100);
            if (asArray) {
                assertArrayEquals(new Integer[] { length - 2, length - 1 }, cycle.toArray(Integer[]::new));
            } else {
                assertEquals(List.of(length - 2, length - 1), cycle.toList());
            }
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aSteppedUnboundedCycleCanCrossTheWholeLongRangeAndResume() {
        final Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().reversed().cycled();
        final ObjIteratorEx<Long> values = cycle.iteratorEx();
        assertTrue(values.hasNext());
        assertEquals(StreamBase.UNBOUNDED_SIZE, values.remainingForCount());

        assertEquals(72, cycle.step(2).skip(Long.MAX_VALUE).limit(72).count());
        // The last selected index is 2 * (MAX_VALUE + 71), or 140 in the next round.
        // The gap after that value belongs to the next step, so the alias sees index 141.
        assertEquals(Long.MAX_VALUE - 141, values.next());
    }

    @Test
    void aSteppedCycleCanSeekBehindCompletedSkipsAndBoundaryCallbacks() {
        final AtomicInteger first = new AtomicInteger(-1);
        final AtomicInteger last = new AtomicInteger(-1);
        final Stream<Integer> period = Stream.of(10, 11, 12, 13, 14).cycled();
        assertTrue(period.iteratorEx().wideSeekPosition() instanceof StreamBase.UnboundedCycle);

        // MAX_VALUE mod 5 is 2. Start at 2 * (1 + MAX_VALUE * MAX_VALUE) mod 5 and stride by 4.
        final List<Integer> selected = period.onFirst(first::set).step(2).skip(1).onLast(last::set).step(Long.MAX_VALUE).skip(Long.MAX_VALUE).limit(3).toList();
        assertEquals(List.of(10, 14, 13), selected);
        assertEquals(10, first.get());
        assertEquals(-1, last.get());
    }

    @Test
    void aLongGapCanFinishCachingTheFirstPeriodBehindALastCallback() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger last = new AtomicInteger(-1);
        final Stream<Integer> period = Stream.of(0, 1, 2, 3, 4).onEach(v -> reads.incrementAndGet()).cycled();
        final ObjIteratorEx<Integer> values = period.iteratorEx();
        assertTrue(values.wideSeekPosition() instanceof StreamBase.UnboundedCycle);
        assertEquals(-1, values.remainingForCount());

        assertEquals(List.of(0, -1, 2, -1, 4), period.onLast(last::set).step(Long.MAX_VALUE).intersperse(-1).limit(5).toList());
        assertEquals(5, reads.get());
        assertEquals(-1, last.get());
    }

    @Test
    void aWideSeekCanOpenAnUnboundedPeriodBeforeItsFirstProbe() {
        try (Stream<Long> cycle = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled()) {
            final ObjIteratorEx<Long> values = cycle.iteratorEx();
            assertTrue(values.wideSeekPosition() instanceof StreamBase.UnboundedCycle);
            values.wideSeekPosition().advanceWide(BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(7)));
            assertEquals(Long.MIN_VALUE + 7, values.next());
        }
    }

    @Test
    void aFirstHookCanCancelAnUnboundedCycleDuringAHugeSkip() {
        final long length = (1L << 20) + 13;
        final LongStream input = LongStream.range(0, length);
        final LongIteratorEx cursor = input.iteratorEx();
        final AtomicReference<Stream<Long>> ref = new AtomicReference<>();
        final Stream<Long> result = input.boxed().mapFirst(v -> {
            ref.get().close();
            return -1L;
        }).cycled().skip(1L << 31).limit(3);
        ref.set(result);

        assertEquals(0, result.count());
        assertEquals(length - StreamBase.SCAN_CLOSED_CHECK_INTERVAL, cursor.remainingForCount());
    }

    @Test
    void pendingSkipsOnAnUnboundedCycleDoNotBuildAnArraySizedCache() {
        final long length = Integer.MAX_VALUE + 9L;
        final Stream<Long> cycle = LongStream.range(0, length).cycled().boxed();
        final ObjIteratorEx<Long> retained = cycle.iteratorEx();
        assertEquals(3, cycle.skip(length - 2).limit(3).count());
        assertEquals(1L, retained.next());
        retained.advance(Long.MAX_VALUE);
        assertEquals(2 + Long.MAX_VALUE % length, retained.next());

        try (IntStream repeated = IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).cycled()) {
            // Check the skip path before asking it to cross an entire unsigned period.
            assertTrue(repeated.iteratorEx().supportsFailureAtomicAdvance());
            final IntIteratorEx it = repeated.skip(1L << 32).iteratorEx();
            assertEquals(Integer.MIN_VALUE, it.nextInt());
            assertEquals(Integer.MIN_VALUE + 1, it.nextInt());
        }
    }

    @Test
    void aSingleRemainingArrayElementNeedsNoBulkCopyBuffer() {
        final var threads = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean);
        final var memory = (com.sun.management.ThreadMXBean) threads;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported() && memory.isThreadAllocatedMemoryEnabled());

        long minimum = Long.MAX_VALUE;
        for (int attempt = 0; attempt < 10; attempt++) {
            try (Stream<String> values = Stream.of("a", "b", "c").cycled(2)) {
                final ObjIteratorEx<String> cursor = values.iteratorEx();
                cursor.advance(5);
                final long before = memory.getCurrentThreadAllocatedBytes();
                final List<String> result = cursor.toList();
                minimum = Math.min(minimum, memory.getCurrentThreadAllocatedBytes() - before);
                assertEquals(List.of("c"), result);
                assertFalse(cursor.hasNext());
            }
        }

        // Even with compressed references, a 128-slot temporary array alone takes over 512 bytes.
        assertTrue(minimum <= 512, "Allocated " + minimum + " bytes to copy one remaining element");
    }

    @ParameterizedTest
    @ValueSource(ints = { 3, 128, 129, 1023, 1024, 1025 })
    void arrayCycleListPreservesThePartialRoundAndSubsequentSlices(final int length) {
        final Object[] input = new Object[length + 2];
        Arrays.setAll(input, i -> i == 2 ? null : new Object());
        final int rounds = 1024 / length + 4;
        try (Stream<Object> values = Stream.of(input, 1, length + 1).cycled(rounds)) {
            final ObjIteratorEx<Object> cursor = values.iteratorEx();
            cursor.advance(1);
            final List<Object> result = cursor.toList();
            assertEquals(rounds * length - 1, result.size());
            for (int i = 0; i < result.size(); i++) {
                assertSame(input[1 + (i + 1) % length], result.get(i));
            }
            assertFalse(cursor.hasNext());
            assertTrue(cursor.toList().isEmpty());
            final Object first = input[1];
            result.set(length - 1, null);
            assertSame(first, input[1]);
        }
    }

    @Test
    void anOversizedArrayCycleListLeavesThePartialRoundAvailable() {
        try (Stream<Integer> values = Stream.of(1, 2, 3).cycled(Long.MAX_VALUE)) {
            final ObjIteratorEx<Integer> cursor = values.iteratorEx();
            cursor.advance(2);
            assertThrows(IllegalStateException.class, cursor::toList);
            assertEquals(3, cursor.next());
            assertEquals(1, cursor.next());
        }
    }

    @Test
    void boxedPrimitiveCyclePreflightsMaterializationBeforeWalkingTheSource() {
        final CompactInput source = new CompactInput(Integer.MAX_VALUE);
        try (Stream<Integer> values = IntStream.of(source).cycled(3).boxed()) {
            final ObjIteratorEx<Integer> it = values.iteratorEx();
            assertThrows(IllegalStateException.class, it::toList);
            assertThrows(IllegalStateException.class, it::toArray);
            assertThrows(IllegalStateException.class, () -> it.toArray(new Integer[3]));
            assertEquals(0, source.reads);
            assertEquals(7, it.next());
        }
    }

    @Test
    void aRetainedCycleCanReplayAfterCountingALargeLimitedPrefix() {
        final Stream<Integer> cycle = IntStream.range(0, 1_100).boxed().cycled(4);
        final ObjIteratorEx<Integer> cursor = cycle.iteratorEx();
        final AtomicInteger first = new AtomicInteger(-1);
        assertEquals(11, cycle.onFirst(first::set).skip(1_027).limit(11).count());
        assertEquals(0, first.get());
        assertEquals(1_038, cursor.next());
        assertEquals(3_361, cursor.count());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aTailBeforeALargeSkipKeepsTheArrayCyclePosition(final boolean boxFirst) {
        final Stream<Integer> cycle = boxFirst ? Stream.of(11, 22, 33).cycled(Long.MAX_VALUE) : IntStream.of(11, 22, 33).cycled(Long.MAX_VALUE).boxed();
        final ObjIteratorEx<Integer> retained = cycle.iteratorEx();
        try (Stream<Integer> result = cycle.skipLast(4).skip(Long.MAX_VALUE).limit(11)) {
            // Test the bulk path directly so a regression fails without walking Long.MAX_VALUE rows.
            assertEquals(11, result.iteratorEx().tryCountCyclePrefix(0, Long.MAX_VALUE));
            assertEquals(22, retained.next());
        }
    }

    @ParameterizedTest
    @ValueSource(longs = { 1_024, 1_025 })
    void aRetainedCursorCanResumeInAShortPrefixOfAnOversizedPeriod(final long limit) {
        for (final boolean boxFirst : new boolean[] { false, true }) {
            final LongStream period = LongStream.range(0, Integer.MAX_VALUE + 10L);
            final Stream<Long> cycle = boxFirst ? period.boxed().cycled(3) : period.cycled(3).boxed();
            final ObjIteratorEx<Long> saved = cycle.iteratorEx();
            assertTrue(saved.hasNext());
            assertEquals(limit, cycle.limit(limit).count());
            assertEquals(limit, saved.next());
        }

        final Stream<Long> supplied = LongStream.range(0, Long.MAX_VALUE).boxed().mapFirst(v -> v + 1).cycled(3);
        final AtomicReference<ObjIteratorEx<Long>> alias = new AtomicReference<>();
        final Stream<Long> view = Stream.defer(() -> supplied);
        assertEquals(limit, view.onFirst(v -> {
            assertEquals(1L, v);
            alias.set(supplied.iteratorEx());
        }).limit(limit).count());
        assertEquals(limit, alias.get().next());
    }

    @Test
    void closingTheSelectedSourceInAFirstHookStillCountsTheCommittedRow() {
        for (int i = 0; i < 3; i++) {
            final Stream<Integer> cycle = IntStream.range(0, 1_056).boxed().cycled(3);
            final ObjIteratorEx<Integer> saved = cycle.iteratorEx();
            final Stream<Integer> selected = switch (i) {
                case 0 -> Stream.defer(() -> cycle);
                case 1 -> cycle.appendIfEmpty(9);
                default -> cycle.skipLast(2);
            };

            assertEquals(1, selected.onFirst(v -> selected.close()).limit(1_025).count());
            assertEquals(i == 2 ? 3 : 1, saved.next());
        }

        final Stream<Integer> cycle = IntStream.range(0, 1_056).boxed().cycled(3);
        final ObjIteratorEx<Integer> saved = cycle.iteratorEx();
        assertEquals(1_025, cycle.skip(1).onFirst(v -> cycle.close()).limit(1_025).count());
        assertEquals(1_026, saved.next());
    }

    @Test
    void closeDuringTailLookaheadLeavesTheNextRowUntouched() {
        final Stream<Integer> cycle = IntStream.range(0, 1_056).boxed().cycled(3);
        final ObjIteratorEx<Integer> saved = cycle.iteratorEx();
        final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
        final Stream<Integer> result = cycle.onFirst(v -> owner.get().close()).skipLast(1).limit(1_025);
        owner.set(result);

        assertEquals(0, result.count());
        assertEquals(1, saved.next());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void closeHandlersOnAChosenCycleDoNotForceAReplayCache(final boolean deferred) {
        final CompactInput input = new CompactInput(1_000_000_000L);
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> cycle = IntStream.of(input).boxed().cycled(2).onClose(closed::incrementAndGet);
        final Stream<Integer> head = cycle.onFirst(v -> calls.incrementAndGet()).onClose(closed::incrementAndGet);
        final Stream<Integer> selected = deferred ? Stream.defer(() -> head.skipLast(4)) : Stream.<Integer> empty().appendIfEmpty(() -> head.skip(4));

        assertEquals(11, selected.onClose(closed::incrementAndGet).skip(999_999_954).limit(11).count());
        assertEquals(1, calls.get());
        assertEquals(1, input.reads);
        assertEquals(31, input.left);
        assertEquals(3, closed.get());
    }
}
