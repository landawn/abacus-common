package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.Percentage;

@Tag("unit")
class StreamRangeAggregationTest {
    private static final long MIN = Long.MIN_VALUE;
    private static final long MAX = Long.MAX_VALUE;

    @Test
    void overflowMeansUseSignedLowWordsAndRoundTheQuotientOnce() {
        final long[] totals = { MIN, MIN + 1, -(1L << 54) - 2, -1, 0, 1, (1L << 54) + 2, MAX };
        final long[] counts = { 1, 2, 3, (1L << 53) + 1, MAX };
        for (final long carry : new long[] { MIN, MIN + 1, -1, 0, 1, MAX }) {
            for (final long low : totals) {
                for (final long count : counts) {
                    assertMean(carry, low, count);
                }
            }
        }

        // A midpoint at 2^64 + 2048 * 2,200,001. Moving the numerator by one bit in either
        // direction must break the tie even when the signed total needs one extra bit.
        final long divisor = 9_223_372_034_601_974_785L;
        final long middle = -8_296_519_170_744_256_512L;
        assertMean(MIN, middle - 1, divisor);
        assertMean(MIN, middle, divisor);
        assertMean(MIN, middle + 1, divisor);
        assertThrows(ArithmeticException.class, () -> StreamBase.exactMean(1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> StreamBase.exactMean(1, 1, -1));
    }

    private static void assertMean(final long carry, final long low, final long count) {
        final BigInteger total = BigInteger.valueOf(carry).shiftLeft(64).add(BigInteger.valueOf(low));
        final double expected = new BigDecimal(total).divide(BigDecimal.valueOf(count), new MathContext(90, RoundingMode.HALF_EVEN)).doubleValue();
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(StreamBase.exactMean(carry, low, count)));
        assertEquals(total.doubleValue() / count, StreamBase.narrowMean(carry, low, count));
    }

    @Test
    void integerRepetitionsStillRoundTheTotalBeforeDividing() {
        final long count = (1L << 32) + 1020;
        final BigInteger total = BigInteger.valueOf(Integer.MAX_VALUE).multiply(BigInteger.valueOf(count));
        final double expected = total.doubleValue() / count;
        assertNotEquals((double) Integer.MAX_VALUE, expected);
        assertEquals(expected, IntStream.repeat(Integer.MAX_VALUE, count).average().orElseThrow());
        assertEquals(-expected, IntStream.repeat(-Integer.MAX_VALUE, count).average().orElseThrow());
        assertEquals((double) Integer.MAX_VALUE, LongStream.repeat(Integer.MAX_VALUE, count).average().orElseThrow());
    }

    @Test
    void repeatedListsAreCountedAndSlicedWithoutExpandingTheirStorage() {
        final Object item = new Object();
        final int size = Integer.MAX_VALUE;
        final List<Object> copies = Collections.nCopies(size, item);
        for (final List<Object> values : List.of(copies, ImmutableList.copyOf(copies), ImmutableList.wrap(copies).reversed())) {
            for (final boolean reversed : List.of(false, true)) {
                try (Stream<Object> stream = reversed ? Stream.ofReversed(values) : Stream.of(values)) {
                    final ObjIteratorEx<Object> iter = stream.iteratorEx();
                    // Establish the compact representation before testing an impossible allocation.
                    assertTrue(iter instanceof Stream.ExactArraySource);
                    assertEquals(size, iter.remainingForCount());
                    assertEquals(size, ((ObjIteratorEx.BufferedIterator<?>) iter).max());
                    assertThrows(IllegalStateException.class, iter::toList);
                    assertThrows(IllegalStateException.class, iter::toArray);
                    assertSame(item, iter.next());
                    assertEquals(size - 1, iter.count());
                }
                final Stream<Object> source = reversed ? Stream.ofReversed(values) : Stream.of(values);
                assertEquals(List.of(item, item), source.skip(size - 3L).limit(2).toList());
                assertEquals(0, (reversed ? Stream.ofReversed(values) : Stream.of(values)).limit(0).count());
                assertEquals(size - 2, (reversed ? Stream.ofReversed(values) : Stream.of(values)).skip(2).limit(MAX).count());
                assertThrows(IllegalStateException.class, () -> (reversed ? Stream.ofReversed(values) : Stream.of(values)).skip(1).limit(size - 2L).toArray());
                assertEquals((size + 1L) / 2, (reversed ? Stream.ofReversed(values) : Stream.of(values)).step(2).count());
            }
            assertEquals(List.of(item, item), Stream.of(values, size - 2, size).toList());
            assertThrows(IllegalStateException.class, () -> Stream.of(values, 1, size - 1).toList());
            assertEquals(0, Stream.of(values, size, size).count());
            assertSame(item, Stream.of((Iterable<Object>) values).last().get());
            final AtomicInteger visits = new AtomicInteger();
            assertEquals(3, Stream.of(values).skip(size - 4L).onEach(value -> visits.incrementAndGet()).limit(3).count());
            assertEquals(3, visits.get());
        }
    }

    @Test
    void repeatedCollectionCursorsPreserveNullsArraysAndFailureProgress() {
        assertEquals(0, Stream.of(Collections.nCopies(0, "unused")).count());
        assertEquals(0, Stream.ofReversed(Collections.nCopies(0, "unused")).count());
        final List<Integer> nulls = Collections.nCopies(3, null);
        assertArrayEquals(new String[3], Stream.of(nulls).toArray(String[]::new));
        assertEquals(nulls, Stream.ofReversed(nulls).toList());

        final List<Integer> values = Collections.nCopies(3, 42);
        final Integer[] result = { 0, 0, 0, 4, 5 };
        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(values);
        assertSame(result, iter.toArray(result));
        assertArrayEquals(new Integer[] { 42, 42, 42, null, 5 }, result);
        assertFalse(iter.hasNext());

        for (final var stream : List.of(Stream.of(values), Stream.ofReversed(values))) {
            try (stream) {
                final var input = stream.iteratorEx();
                assertThrows(ArrayStoreException.class, () -> input.toArray(new String[0]));
                assertFalse(input.hasNext()); // A collection was drained before the failed store.
            }
        }
    }

    @Test
    void boxedRangesAndRepetitionsRejectOversizeDestinationsBeforeReading() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Long> longRange = Stream.rangeClosed(MIN, MAX).onClose(closes::incrementAndGet);
        final ObjIteratorEx<Long> rangeInput = longRange.iteratorEx();
        // Check the bounded path first so a regression cannot attempt to materialize the entire long domain.
        assertTrue(rangeInput instanceof Stream.ExactArraySource);
        final var failure = assertThrows(IllegalStateException.class, () -> longRange.toArray(n -> {
            throw new AssertionError("generator should not run");
        }));
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: 18446744073709551615 + 1", failure.getMessage());
        assertEquals(MIN, rangeInput.next());
        assertEquals(1, closes.get());

        final long large = Integer.MAX_VALUE - 7L;
        for (final var stream : List.<Stream<?>> of(Stream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE), ByteStream.repeat((byte) 3, large).boxed(),
                CharStream.repeat('x', large).boxed(), ShortStream.repeat((short) 4, large).boxed(), IntStream.repeat(5, large).boxed(),
                LongStream.repeat(6, large).boxed(), FloatStream.repeat(-0.0f, large).boxed(), DoubleStream.repeat(Double.NaN, large).boxed())) {
            final ObjIteratorEx<?> input = stream.iteratorEx();
            assertTrue(input instanceof Stream.ExactArraySource);
            final long remaining = input.remainingForCount();
            assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining,
                    assertThrows(IllegalStateException.class, input::toArray).getMessage());
            assertEquals("Cannot create list larger than MAX_ARRAY_SIZE: " + remaining, assertThrows(IllegalStateException.class, stream::toList).getMessage());
            assertEquals(remaining, input.count());
        }
    }

    @Test
    void plainArrayListsPreflightSizeWithoutConstrainingCustomCollections() {
        final AtomicInteger closed = new AtomicInteger();
        final LongStream direct = LongStream.rangeClosed(MIN, MAX).onClose(closed::incrementAndGet);
        final LongIteratorEx input = direct.iteratorEx();
        assertTrue(input instanceof StreamBase.PrimitiveSeries);
        assertThrows(IllegalStateException.class, direct::toList);
        assertEquals(MIN, input.nextLong());
        assertEquals(1, closed.get());

        final ArrayList<Integer> target = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> Stream.repeat(1, MAX).toCollection(() -> target));
        assertThrows(IllegalStateException.class, () -> IntStream.repeat(2, MAX).toCollection(() -> target));
        assertThrows(IllegalStateException.class, () -> Stream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toCollection(() -> target));
        assertTrue(target.isEmpty());

        final IllegalArgumentException rejected = new IllegalArgumentException("custom");
        final ArrayList<Integer> custom = new ArrayList<>() {
            @Override
            public void ensureCapacity(final int minCapacity) {
                throw new AssertionError("cannot assume standard ArrayList semantics");
            }

            @Override
            public boolean add(final Integer value) {
                assertEquals(3, value);
                throw rejected;
            }
        };
        assertSame(rejected, assertThrows(IllegalArgumentException.class, () -> IntStream.repeat(3, MAX).toCollection(() -> custom)));
        assertSame(rejected, assertThrows(IllegalArgumentException.class, () -> Stream.repeat(3, MAX).toCollection(() -> custom)));
    }

    @Test
    void boxedSeriesKeepCursorAndDestinationContracts() {
        final Stream<Long> range = Stream.rangeClosed(MAX, MIN, -1L);
        final ObjIteratorEx<Long> input = range.iteratorEx();
        input.advance(MAX);
        input.advance(MAX);
        final Number[] large = { 1, 2, 3 };
        assertSame(large, range.toArray(n -> {
            assertFalse(input.hasNext());
            assertEquals(2, n);
            return large;
        }));
        assertArrayEquals(new Number[] { MIN + 1, MIN, 3 }, large);

        try (Stream<Integer> ints = Stream.range(2, 10, 3)) {
            final Number[] dest = { 1, 1, 1, 1 };
            final ObjIteratorEx<Integer> iter = ints.iteratorEx();
            assertEquals(2, iter.next());
            assertSame(dest, iter.toArray(dest));
            assertArrayEquals(new Number[] { 5, 8, null, 1 }, dest);
            assertFalse(iter.hasNext());
        }

        final Stream<Integer> limited = Stream.range(0, 15).onEach(i -> {
            if (i > 2) {
                throw new AssertionError("read beyond limit");
            }
        }).limit(3);
        assertArrayEquals(new Integer[] { 0, 1, 2 }, limited.toArray(n -> new Integer[0]));
        final Stream<Long> full = Stream.rangeClosed(MIN, MAX);
        assertTrue(full.iteratorEx() instanceof StreamBase.DirectSelection);
        assertEquals(MAX, full.last().get());

        final IllegalStateException cleanup = new IllegalStateException("close");
        final Stream<Float> repeated = FloatStream.repeat(1.5f, 20).boxed().onClose(() -> {
            throw cleanup;
        });
        final ObjIteratorEx<Float> source = repeated.iteratorEx();
        final var problem = assertThrows(ArrayStoreException.class, () -> repeated.toArray(Integer[]::new));
        assertEquals(List.of(cleanup), Arrays.asList(problem.getSuppressed()));
        assertFalse(source.hasNext());
    }

    @Test
    void percentileRanksCoverUnsignedCountsDescendingRangesAndPartialReads() {
        final AtomicInteger closed = new AtomicInteger();
        final LongStream full = LongStream.rangeClosed(MIN, MAX).onClose(closed::incrementAndGet);
        final LongIteratorEx alias = full.iteratorEx();
        final var ranks = full.percentiles().get();
        assertEquals(-(1L << 62), ranks.get(Percentage._25));
        assertEquals(0L, ranks.get(Percentage._50));
        assertEquals(1L << 62, ranks.get(Percentage._75));
        assertEquals(ranks, LongStream.rangeClosed(MAX, MIN, -1).parallel(2).percentiles().get());
        assertFalse(alias.hasNext());
        assertEquals(1, closed.get());

        final LongStream suffix = LongStream.rangeClosed(MIN, MAX);
        suffix.iteratorEx().advance(MAX);
        assertEquals((1L << 62) - 1, suffix.percentiles().get().get(Percentage._50));
        assertEquals(MAX, LongStream.rangeClosed(MAX, -1, MIN).percentiles().get().get(Percentage._50));

        final IntStream exhausted = IntStream.range(0, 100);
        exhausted.iteratorEx().advance(100);
        assertTrue(exhausted.percentiles().isEmpty());
    }

    @Test
    void combinedRanksUseTheSameOverflowAndCloseRulesAsStatistics() {
        final var ints = IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).summaryStatisticsAndPercentiles();
        assertEquals(1L << 32, ints.left().getCount());
        assertEquals(Integer.MIN_VALUE, ints.left().getSum());
        assertEquals(0, ints.right().get().get(Percentage._50));
        final var longs = LongStream.repeat(MAX, MAX).summaryStatisticsAndPercentiles();
        assertEquals(1L, longs.left().getSum());
        assertEquals(MAX, longs.right().get().get(Percentage._99_9999));

        final IllegalArgumentException close = new IllegalArgumentException("close");
        final LongStream huge = LongStream.rangeClosed(MIN, MAX).onClose(() -> {
            throw close;
        });
        final LongIteratorEx input = huge.iteratorEx();
        final var overflow = assertThrows(ArithmeticException.class, huge::summaryStatisticsAndPercentiles);
        assertEquals(List.of(close), Arrays.asList(overflow.getSuppressed()));
        assertEquals(0L, input.nextLong());

        final ByteStream beyond = ByteStream.repeat(Byte.MIN_VALUE, (1L << 56) + 4);
        final ByteIteratorEx tail = beyond.iteratorEx();
        assertThrows(ArithmeticException.class, beyond::summaryStatisticsAndPercentiles);
        assertEquals(3, tail.count());
        assertThrows(ArithmeticException.class, () -> ShortStream.repeat(Short.MAX_VALUE, MAX).summaryStatisticsAndPercentiles());
        assertEquals(MAX, CharStream.repeat('\0', MAX).summaryStatisticsAndPercentiles().left().getCount());
    }

    @Test
    void repeatPercentilesPreserveFloatingPointBitsAndIndirectSourcesStillVisitEachValue() {
        final float nan = Float.intBitsToFloat(0x7fc00042);
        assertEquals(0x7fc00042, Float.floatToRawIntBits(FloatStream.repeat(nan, MAX).percentiles().get().get(Percentage._50)));
        assertEquals(MIN, Double.doubleToRawLongBits(DoubleStream.repeat(-0.0, MAX).percentiles().get().get(Percentage._95)));

        final AtomicInteger calls = new AtomicInteger();
        final var result = IntStream.range(0, 50).map(i -> {
            calls.incrementAndGet();
            return 49 - i;
        }).summaryStatisticsAndPercentiles();
        assertEquals(50, calls.get());
        assertEquals(1_225, result.left().getSum());
        assertEquals(25, result.right().get().get(Percentage._50));
    }

    @Test
    void narrowRangesMatchSortedValuesAtEveryPercentile() {
        final ByteStream bytes = ByteStream.rangeClosed((byte) 120, (byte) -120, (byte) -3);
        final CharStream chars = CharStream.rangeClosed('z', 'a', -2);
        final ShortStream shorts = ShortStream.rangeClosed((short) -16000, (short) 16000, (short) 251);
        bytes.iteratorEx().advance(2);
        chars.iteratorEx().nextChar();
        shorts.iteratorEx().advance(3);

        assertEquals(ByteStream.rangeClosed((byte) -120, (byte) 114, (byte) 3).map(i -> i).percentiles().get(),
                bytes.summaryStatisticsAndPercentiles().right().get());
        assertEquals(CharStream.rangeClosed('b', 'x', 2).map(i -> i).percentiles().get(), chars.summaryStatisticsAndPercentiles().right().get());
        assertEquals(ShortStream.rangeClosed((short) -15247, (short) 16000, (short) 251).map(i -> i).percentiles().get(),
                shorts.summaryStatisticsAndPercentiles().right().get());
    }

    @Test
    void reorderedPrimitiveRangesReachBothEndsOfTheUnsignedDomain() {
        assertArrayEquals(new long[] { MAX, MAX - 1, MAX - 2 }, LongStream.rangeClosed(MIN, MAX).reversed().limit(3).toArray());
        assertArrayEquals(new long[] { MAX, MIN, MIN + 1 }, LongStream.rangeClosed(MIN, MAX).rotated(1).limit(3).toArray());
        assertEquals(MIN + (1L << 31), LongStream.rangeClosed(MIN, MAX).rotated(Integer.MIN_VALUE).first().get());
        assertEquals(MIN, LongStream.rangeClosed(MAX, MIN, -1).parallel(2).sorted().first().get());
        assertEquals(MAX, LongStream.rangeClosed(MAX, MIN, -1).reverseSorted().first().get());
        assertEquals(List.of(MAX, 0L, MIN + 1), LongStream.rangeClosed(MIN, MAX).reversed().step(MAX).toList());
        assertEquals(List.of(MIN + 1, MIN), LongStream.rangeClosed(MIN, MAX).reversed().skip(MAX).skip(MAX).toList());
        assertEquals(MAX, LongStream.rangeClosed(MIN, MAX).rotated(-7).limit(MAX).count());
    }

    @Test
    void reorderedPrimitiveCopiesAndCountsRejectUnsupportedSizesWithoutDiscardingValues() {
        try (LongStream reversed = LongStream.rangeClosed(MIN, MAX).reversed()) {
            final LongIteratorEx input = reversed.iteratorEx();
            assertThrows(ArithmeticException.class, input::count);
            assertThrows(IllegalStateException.class, input::toArray);
            assertEquals(MAX, input.nextLong());
            input.advance(MAX);
            input.advance(MAX - 1);
            assertArrayEquals(new long[] { MIN + 1, MIN }, input.toArray());
            assertFalse(input.hasNext());
            assertThrows(NoSuchElementException.class, input::nextLong);
        }

        final IntStream rotated = IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).rotated(1);
        final IntIteratorEx suffix = rotated.iteratorEx();
        assertThrows(IllegalStateException.class, rotated::toIntList);
        assertEquals(Integer.MAX_VALUE, suffix.nextInt());
        assertEquals((1L << 32) - 1, suffix.count());

        final LongStream sorted = LongStream.rangeClosed(MAX, MIN, -1).sorted();
        final LongIteratorEx raw = sorted.iteratorEx();
        assertThrows(IllegalStateException.class, () -> sorted.boxed().toList());
        assertEquals(MIN, raw.nextLong());
    }

    @Test
    void rotatedSelectionUsesOnlyTheUnconsumedValuesAcrossTheWrap() {
        final LongStream ascending = LongStream.rangeClosed(MIN, MAX).rotated(4);
        ascending.iteratorEx().advance(2); // MAX-3 and MAX-2 are no longer candidates.
        assertEquals(MAX - 4, ascending.kthLargest(3).get());
        final LongStream descending = LongStream.rangeClosed(MAX, MIN, -1).rotated(-5);
        descending.iteratorEx().advance(1);
        assertEquals(MAX, descending.max().get());
        assertEquals(MIN, LongStream.rangeClosed(MAX, MIN, -1).rotated(4).min().get());
        assertEquals(MAX - 4, LongStream.rangeClosed(MIN, MAX).rotated(4).last().get());
        assertEquals(Integer.MAX_VALUE - 1, IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).sorted().kthLargest(2).get());

        final IntStream suffix = IntStream.range(0, 40).rotated(6);
        final IntIteratorEx input = suffix.iteratorEx();
        input.advance(3);
        assertEquals(IntStream.range(0, 40).filter(i -> i < 34 || i >= 37).percentiles().get(), suffix.percentiles().get());
        assertFalse(input.hasNext());
        assertEquals(0L, LongStream.rangeClosed(MIN, MAX).rotated(Integer.MIN_VALUE).percentiles().get().get(Percentage._50));
    }

    @Test
    void directReordersPreserveNarrowValuesFloatingPointBitsAndRepeatedCounts() {
        assertArrayEquals(new byte[] { -8, -3, 2, 7 }, ByteStream.rangeClosed((byte) 7, (byte) -8, (byte) -5).sorted().toArray());
        assertArrayEquals(new char[] { 'e', 'c', 'a' }, CharStream.rangeClosed('a', 'e', 2).reverseSorted().toArray());
        assertArrayEquals(new short[] { -1, 2, 5, -4 }, ShortStream.rangeClosed((short) -4, (short) 5, (short) 3).rotated(-1).toArray());
        assertEquals((byte) -6, ByteStream.repeat((byte) -6, MAX).rotated(1).last().get());
        assertEquals('x', CharStream.repeat('x', MAX).reversed().kthLargest(Integer.MAX_VALUE).get());
        assertEquals((short) 3, ShortStream.repeat((short) 3, MAX).reversed().min().get());
        assertEquals(12, IntStream.repeat(12, MAX).rotated(-2).skip(MAX - 1).first().get());
        assertEquals(MAX, LongStream.repeat(MAX, MAX).reverseSorted().max().get());

        final float nan = Float.intBitsToFloat(0x7fc00042);
        assertEquals(0x7fc00042, Float.floatToRawIntBits(FloatStream.repeat(nan, MAX).sorted().first().get()));
        assertEquals(MIN, Double.doubleToRawLongBits(DoubleStream.repeat(-0.0, MAX).rotated(-1).skip(MAX - 1).first().get()));
    }

    @Test
    void boxedCopiesPreflightPrimitiveReordersAfterTheFirstProbe() {
        for (int view = 0; view < 7; view++) {
            for (int target = 0; target < 3; target++) {
                final AtomicInteger closes = new AtomicInteger();
                try (LongStream order = LongStream.rangeClosed(MIN, MAX).onClose(closes::incrementAndGet).rotated(5)) {
                    final LongIteratorEx alias = order.iteratorEx();
                    final Stream<?> values = switch (view) {
                        case 0 -> order.boxed();
                        case 1 -> order.limit(MAX).boxed();
                        case 2 -> order.step(2).boxed();
                        case 3 -> order.step(2).limit(MAX).boxed();
                        case 4 -> order.asDoubleStream().boxed();
                        case 5 -> order.indexed();
                        default -> Stream.of(ObjIteratorEx.deferEx(() -> alias));
                    };
                    switch (target) {
                        case 0 -> assertThrows(IllegalStateException.class, values::toList);
                        case 1 -> assertThrows(IllegalStateException.class, values::toArray);
                        default -> assertThrows(IllegalStateException.class, () -> values.toCollection(ArrayList::new));
                    }
                    assertEquals(1, closes.get());
                    assertEquals(MAX - 4, alias.nextLong(), "view " + view + ", target " + target);
                }
            }
        }
    }

    @Test
    void listCapacityChecksDoNotRepeatProbesOrOverrideCustomDestinations() {
        for (int view = 0; view < 3; view++) {
            final IntIteratorEx input = new IntIteratorEx() {
                private int next;
                private boolean ready;

                @Override
                public boolean hasNext() {
                    assertFalse(ready);
                    ready = next < 3;
                    return ready;
                }

                @Override
                public int nextInt() {
                    assertTrue(ready);
                    ready = false;
                    return next++;
                }
            };
            final Stream<Integer> values = IntStream.of(input).boxed();
            assertEquals(List.of(0, 1, 2), switch (view) {
                case 0 -> values.toList();
                case 1 -> values.toCollection(ArrayList::new);
                default -> Stream.defer(() -> values).toCollection(ArrayList::new);
            });
        }

        final IllegalArgumentException rejection = new IllegalArgumentException("reject");
        final ArrayList<Integer> custom = new ArrayList<>() {
            @Override
            public void ensureCapacity(final int size) {
                throw new AssertionError("custom capacity");
            }

            @Override
            public boolean add(final Integer value) {
                throw rejection;
            }
        };
        final IntStream repeated = IntStream.repeat(42, MAX).reversed();
        final IntIteratorEx remainder = repeated.iteratorEx();
        assertSame(rejection, assertThrows(IllegalArgumentException.class, () -> repeated.boxed().toCollection(() -> custom)));
        assertEquals(MAX - 1, remainder.count());

        final AtomicInteger closes = new AtomicInteger();
        final Stream<?>[] owner = new Stream<?>[1];
        final Stream<Integer> empty = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                owner[0].close();
                return false;
            }

            @Override
            public Integer next() {
                throw new AssertionError("empty");
            }
        }).onClose(closes::incrementAndGet);
        owner[0] = empty;
        assertTrue(empty.toCollection(ArrayList::new).isEmpty());
        assertEquals(1, closes.get());
    }

    @Test
    void reorderedCycleCountsDoNotBuildOrWalkTheirFirstPeriod() {
        final long period = 1L << 34;
        assertEquals(period * 3, LongStream.range(0, period).rotated(5).cycled(3).count());
        assertEquals(period * 2, LongStream.range(0, period).reversed().step(2).cycled(4).count());
        assertEquals(period, LongStream.range(0, period).rotated(1).limit(period / 2).cycled(2).count());
        assertEquals(period * 2, LongStream.range(0, period).reversed().asDoubleStream().cycled(2).count());
        assertEquals(MAX, LongStream.rangeClosed(MIN, MAX).rotated(3).cycled(2).limit(MAX).count());
        assertEquals(MAX, LongStream.rangeClosed(MIN, MAX).reversed().cycled().limit(MAX).count());
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(MIN, MAX).reversed().cycled(2).count());

        assertEquals(period * 2, ByteStream.repeat((byte) 1, period).rotated(3).cycled(2).count());
        assertEquals(period * 2, CharStream.repeat('a', period).reversed().cycled(2).count());
        assertEquals(period * 2, ShortStream.repeat((short) 4, period).reversed().cycled(2).count());
        assertEquals(period * 2, IntStream.repeat(7, period).rotated(-4).cycled(2).count());
        assertEquals(period * 2, FloatStream.repeat(1.25f, period).rotated(1).cycled(2).count());
        assertEquals(period * 2, DoubleStream.repeat(-0.0, period).reversed().cycled(2).count());
    }

    @Test
    void reorderedCycleMetadataIsLazyAndBulkFailuresKeepTheFirstReadAvailable() {
        final AtomicInteger closes = new AtomicInteger();
        final LongIteratorEx[] owner = new LongIteratorEx[1];
        final LongStream source = LongStream.rangeClosed(MIN, MAX).onClose(() -> {
            closes.incrementAndGet();
            assertThrows(IllegalStateException.class, owner[0]::nextLong);
        });
        try (LongStream repeated = source.rotated(3).cycled(2)) {
            final LongIteratorEx input = repeated.iteratorEx();
            owner[0] = input;
            assertEquals(-1, input.remainingForCount());
            assertTrue(input.coversPrefixForCount(0));
            assertEquals(0, closes.get());
            assertTrue(input.coversPrefixForCount(MAX));
            assertEquals(1, closes.get());
            assertEquals(BigInteger.ONE.shiftLeft(65), ((StreamBase.PartialCycle) input).wideRemainingForCount());
            assertThrows(ArithmeticException.class, input::count);
            assertThrows(IllegalStateException.class, input::toArray);
            assertEquals(MAX - 2, input.nextLong());
        }
        assertEquals(1, closes.get());

        try (LongStream repeated = LongStream.range(0, 1L << 33).reversed().cycled(2)) {
            assertEquals(1L << 34, repeated.iteratorEx().count());
        }
        assertThrows(IllegalStateException.class, () -> LongStream.rangeClosed(MIN, MAX).reversed().cycled(2).toArray());
        assertEquals(List.of(MAX - 1, MAX, MIN, MIN + 1), LongStream.rangeClosed(MIN, MAX).rotated(3).cycled(2).skip(MAX).skip(MAX).skip(3).limit(4).toList());
    }

    @Test
    void cycleDemandPreservesZeroLimitsAndCustomOrderCallbacks() {
        final IntStream unused = IntStream.range(0, 32);
        final IntIteratorEx original = unused.iteratorEx();
        assertEquals(0, unused.reversed().limit(0).cycled(2).count());
        assertEquals(0, original.nextInt());

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(20, IntStream.range(0, 10).reversed().map(value -> {
            calls.incrementAndGet();
            return value + 1;
        }).cycled(2).count());
        assertEquals(10, calls.get());

        final IllegalArgumentException failure = new IllegalArgumentException("load");
        final IntStream failed = IntStream.range(0, 10).onClose(() -> {
            throw failure;
        }).reversed().cycled(2);
        assertSame(failure, assertThrows(IllegalArgumentException.class, failed::count));
    }

    @Test
    void primitiveReordersDetachTheCurrentSuffixOnlyAtFirstDemand() {
        final AtomicInteger closes = new AtomicInteger();
        final IntStream source = IntStream.range(0, 10).onClose(closes::incrementAndGet);
        final IntIteratorEx alias = source.iteratorEx();
        final IntStream rotated = source.rotated(2);
        final IntIteratorEx raw = rotated.iteratorEx();
        try (Stream<Integer> boxed = rotated.boxed()) {
            final ObjIteratorEx<Integer> input = boxed.iteratorEx();
            raw.advance(0);
            assertEquals(-1, raw.remainingForCount());
            assertEquals(0, closes.get());
            assertEquals(0, alias.nextInt());
            assertTrue(input.hasNext());
            assertFalse(alias.hasNext());
            assertEquals(1, closes.get());
            assertEquals(8, raw.nextInt());
            input.closeResource();
            assertEquals(9, input.next());
            raw.closeResource();
            assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), input.toList());
            assertFalse(raw.hasNext());
        }
        assertEquals(1, closes.get());

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(40, IntStream.range(0, 40).map(i -> {
            calls.incrementAndGet();
            return i + 1;
        }).reversed().first().get());
        assertEquals(40, calls.get());
    }

    @Test
    void recursivePrimitiveOrderLoadsAndSortFailuresRetainTheirOriginalSemantics() {
        final IntIteratorEx[] cursor = new IntIteratorEx[1];
        final AtomicInteger visits = new AtomicInteger();
        final IntStream source = IntStream.range(0, 10).onClose(() -> {
            visits.incrementAndGet();
            assertThrows(IllegalStateException.class, cursor[0]::nextInt);
        });
        try (IntStream reversed = source.reversed()) {
            cursor[0] = reversed.iteratorEx();
            assertEquals(9, cursor[0].nextInt());
            assertEquals(1, visits.get());
            assertEquals(9, cursor[0].count());
        }

        final IllegalArgumentException failure = new IllegalArgumentException("close");
        try (IntStream sorted = IntStream.range(10, 0, -1).onClose(() -> {
            throw failure;
        }).sorted()) {
            final IntIteratorEx input = sorted.iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, input::hasNext));
            assertSame(failure, assertThrows(IllegalArgumentException.class, input::nextInt));
        }
    }

    @Test
    void largeRangeStatisticsUseOnlyTheRemainingEndpointsAndWrapLikeTheJdk() {
        final var ints = IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).summaryStatistics();
        assertEquals(1L << 32, ints.getCount());
        assertEquals(Integer.MIN_VALUE, ints.getMin());
        assertEquals(Integer.MAX_VALUE, ints.getMax());
        assertEquals(Integer.MIN_VALUE, ints.getSum());
        assertEquals(-0.5, ints.getAverage());

        final LongStream stream = LongStream.rangeClosed(MIN, MAX, 2);
        final LongIteratorEx input = stream.iteratorEx();
        assertEquals(MIN, input.nextLong());
        final var longs = stream.summaryStatistics();
        assertEquals(MAX, longs.getCount());
        assertEquals(MIN + 2, longs.getMin());
        assertEquals(MAX - 1, longs.getMax());
        assertEquals(0, longs.getSum());
        assertFalse(input.hasNext());

        final var big = LongStream.rangeClosed(MAX, MAX - 4, -2).summaryStatistics();
        assertEquals(3, big.getCount());
        assertEquals(MAX - 4, big.getMin());
        assertEquals(MAX, big.getMax());
        assertEquals(3L * (MAX - 2), big.getSum());
        assertEquals((double) big.getSum() / 3, big.getAverage());

        final IntStream exhausted = IntStream.range(0, 10);
        exhausted.iteratorEx().advance(10);
        final var empty = exhausted.summaryStatistics();
        assertEquals(0, empty.getCount());
        assertEquals(Integer.MAX_VALUE, empty.getMin());
        assertEquals(Integer.MIN_VALUE, empty.getMax());
    }

    @Test
    void statisticsCountOverflowConsumesTheFirstUnrepresentableElementAndCloses() {
        final IllegalArgumentException close = new IllegalArgumentException("close");
        final LongStream huge = LongStream.rangeClosed(MIN, MAX).onClose(() -> {
            throw close;
        });
        final LongIteratorEx input = huge.iteratorEx();
        final var error = assertThrows(ArithmeticException.class, huge::summaryStatistics);
        assertSame(close, error.getSuppressed()[0]);
        assertEquals(0, input.nextLong());
        assertEquals(MAX, input.count());
        assertThrows(IllegalStateException.class, huge::count);

        final LongStream descending = LongStream.rangeClosed(MAX, 0, -1);
        final LongIteratorEx remaining = descending.iteratorEx();
        assertThrows(ArithmeticException.class, descending::summaryStatistics);
        assertFalse(remaining.hasNext());
    }

    @Test
    void repeatStatisticsMatchTheUnderlyingAccumulatorOverflowPolicy() {
        final var bytes = ByteStream.repeat(Byte.MIN_VALUE, 1L << 56).summaryStatistics();
        assertEquals(1L << 56, bytes.getCount());
        assertEquals(MIN, bytes.getSum());
        assertEquals(Byte.MIN_VALUE, bytes.getMax());
        assertEquals(Byte.MIN_VALUE, bytes.getMin());

        final long charCapacity = MAX / Character.MAX_VALUE;
        assertEquals(charCapacity * Character.MAX_VALUE, CharStream.repeat(Character.MAX_VALUE, charCapacity).summaryStatistics().getSum());
        assertThrows(ArithmeticException.class, () -> CharStream.repeat(Character.MAX_VALUE, charCapacity + 1).summaryStatistics());
        assertEquals(MAX, CharStream.repeat('\0', MAX).summaryStatistics().getCount());
        assertEquals(-MAX, ShortStream.repeat((short) -1, MAX).summaryStatistics().getSum());
        assertEquals(MIN, ShortStream.repeat(Short.MIN_VALUE, 1L << 48).summaryStatistics().getSum());

        final ByteStream beyond = ByteStream.repeat(Byte.MIN_VALUE, (1L << 56) + 4);
        final ByteIteratorEx rest = beyond.iteratorEx();
        assertThrows(ArithmeticException.class, beyond::summaryStatistics);
        assertEquals(3, rest.count());
        assertThrows(IllegalStateException.class, beyond::sum);
        assertThrows(ArithmeticException.class, () -> ShortStream.repeat(Short.MAX_VALUE, MAX).summaryStatistics());

        final var ints = IntStream.repeat(Integer.MAX_VALUE, MAX).summaryStatistics();
        assertEquals(MAX, ints.getCount());
        assertEquals(MAX * Integer.MAX_VALUE, ints.getSum());
        final var longs = LongStream.repeat(MAX, MAX).summaryStatistics();
        assertEquals(MAX, longs.getCount());
        assertEquals(1, longs.getSum());
        assertEquals(MAX, longs.getMin());
        assertEquals(MAX, longs.getMax());
    }

    @Test
    void statisticsRespectPartialConsumptionAndIntermediateCallbacks() {
        final var stream = ShortStream.repeat((short) 6, MAX);
        final ShortIteratorEx iter = stream.iteratorEx();
        iter.advance(MAX - 4);
        final var stats = stream.summaryStatistics();
        assertEquals(4, stats.getCount());
        assertEquals(24, stats.getSum());
        assertFalse(iter.hasNext());

        final var traversed = new AtomicInteger();
        assertEquals(72, IntStream.repeat(6, 12).onEach(i -> traversed.incrementAndGet()).summaryStatistics().getSum());
        assertEquals(12, traversed.get());
        assertEquals(15, LongStream.range(0, 5).map(x -> {
            traversed.incrementAndGet();
            return x + 1;
        }).summaryStatistics().getSum());
        assertEquals(17, traversed.get());
    }

    @Test
    void intRangesAccumulateExactlyAndCheckTheFinalSum() {
        assertEquals(Integer.MIN_VALUE, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).sum());
        assertEquals(Integer.MIN_VALUE, IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).sum());
        assertEquals(-0.5, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).average().orElseThrow());
        assertEquals(-1.0, IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).average().orElseThrow());
        assertThrows(ArithmeticException.class, () -> IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).sum());
        assertEquals(0, IntStream.range(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).sum());
        assertEquals(Integer.MAX_VALUE - 1, IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE).sum());

        // Rounding the exact total before dividing differs from rounding the midpoint here.
        final long sum = 2_097_483_644L * 100_000_003;
        final double expected = (double) sum / 100_000_003;
        assertNotEquals(2_097_483_644.0, expected);
        assertEquals(expected, IntStream.rangeClosed(2_147_483_645, 2_047_483_643, -1).average().orElseThrow());
    }

    @Test
    void longRangesSupportUnsignedCountsIncludingTheFullDomain() {
        assertEquals(MIN, LongStream.rangeClosed(MIN, MAX).sum());
        assertEquals(MIN, LongStream.rangeClosed(MAX, MIN, -1).sum());
        assertEquals(-0.5, LongStream.rangeClosed(MIN, MAX).average().orElseThrow());
        assertEquals(-0.5, LongStream.rangeClosed(MAX, MIN, -1).average().orElseThrow());
        assertEquals(1, LongStream.range(MIN, MAX).sum());
        assertEquals(-1.0, LongStream.range(MIN, MAX).average().orElseThrow());
        assertEquals(0, LongStream.range(MAX, MIN, -1).sum());
        assertEquals(-3_074_457_345_618_258_603L, LongStream.rangeClosed(MIN, MAX, 3).sum());
        assertEquals(MAX - 1, LongStream.rangeClosed(MAX, MIN, MIN).sum());
        assertEquals(-(1L << 62), LongStream.rangeClosed(0, MAX).sum());
        assertEquals(0x1p62, LongStream.rangeClosed(0, MAX).average().orElseThrow());
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(MIN, MAX).count());
    }

    @Test
    void rangeSelectionCoversEveryUnsignedSizeAndExtremeSteps() {
        final int k = Integer.MAX_VALUE;
        assertEquals(MAX, LongStream.rangeClosed(MIN, MAX).max().orElseThrow());
        assertEquals(MAX, LongStream.rangeClosed(MAX, MIN, -1).max().orElseThrow());
        assertEquals(MIN, LongStream.rangeClosed(MAX, MIN, -1).min().orElseThrow());
        assertEquals(MIN, LongStream.rangeClosed(MAX, MIN, -1).last().orElseThrow());
        assertEquals(MAX - 1, LongStream.range(MIN, MAX).last().orElseThrow());
        assertEquals(MAX - k + 1, LongStream.rangeClosed(MIN, MAX).kthLargest(k).orElseThrow());
        assertEquals(MAX - k + 1, LongStream.rangeClosed(MAX, MIN, -1).kthLargest(k).orElseThrow());
        assertEquals(MAX - k, LongStream.range(MIN, MAX).kthLargest(k).orElseThrow());
        assertEquals(-1, LongStream.rangeClosed(MAX, MIN, MIN).kthLargest(2).orElseThrow());
        assertTrue(LongStream.rangeClosed(MAX, MIN, MIN).kthLargest(k).isEmpty());
        assertEquals(Integer.MIN_VALUE, IntStream.rangeClosed(k, Integer.MIN_VALUE, -1).last().orElseThrow());
        assertEquals(Integer.MIN_VALUE, IntStream.rangeClosed(k, Integer.MIN_VALUE, -1).min().orElseThrow());
        assertEquals(k, IntStream.rangeClosed(Integer.MIN_VALUE, k).max().orElseThrow());
        assertEquals(1, IntStream.rangeClosed(Integer.MIN_VALUE, k).kthLargest(k).orElseThrow());
        assertEquals(1, IntStream.rangeClosed(k, Integer.MIN_VALUE, -1).kthLargest(k).orElseThrow());
        assertEquals(-1, IntStream.rangeClosed(k, Integer.MIN_VALUE, Integer.MIN_VALUE).kthLargest(2).orElseThrow());
    }

    @Test
    void selectionConsumesOnlyTheExpectedRemainderAndPreservesCallbacks() {
        final var first = LongStream.rangeClosed(MIN, MAX);
        final var ascending = first.iteratorEx();
        assertEquals(MIN, first.min().orElseThrow());
        assertEquals(MIN + 1, ascending.nextLong());

        final AtomicInteger closed = new AtomicInteger();
        final var stream = LongStream.rangeClosed(MAX, MIN, -1).onClose(closed::incrementAndGet);
        final var iterator = stream.iteratorEx();
        iterator.advance(MAX);
        iterator.advance(MAX);
        assertEquals(MIN, stream.kthLargest(2).orElseThrow());
        assertFalse(iterator.hasNext());
        assertEquals(1, closed.get());

        final var small = IntStream.range(1, 9, 2);
        final var remaining = small.iteratorEx();
        remaining.advance(2);
        assertTrue(small.kthLargest(3).isEmpty());
        assertFalse(remaining.hasNext());

        // Re-wrapping an ascending range can lose the stream's sorted flag.
        assertEquals(MIN, LongStream.of(LongStream.rangeClosed(MIN, MAX).iteratorEx()).min().orElseThrow());
        final AtomicInteger mapped = new AtomicInteger();
        assertEquals(-2, IntStream.range(1, 7).map(x -> {
            mapped.incrementAndGet();
            return -x;
        }).kthLargest(2).orElseThrow());
        assertEquals(6, mapped.get());
        assertEquals(7, LongStream.range(1, 12).filter(x -> x % 7 == 0).last().orElseThrow());
    }

    @Test
    void repeatedValuesIncludeSpecialFloatingPointValuesWithoutAllocatingARankBuffer() {
        final int k = Integer.MAX_VALUE;
        assertEquals((byte) 3, ByteStream.repeat((byte) 3, MAX).kthLargest(k).orElseThrow());
        assertEquals((short) 4, ShortStream.repeat((short) 4, MAX).last().orElseThrow());
        assertEquals('x', CharStream.repeat('x', MAX).max().orElseThrow());
        assertEquals(5, IntStream.repeat(5, MAX).last().orElseThrow());
        assertEquals(6, LongStream.repeat(6, MAX).kthLargest(k).orElseThrow());
        assertEquals(-0.0f, FloatStream.repeat(-0.0f, MAX).max().orElseThrow());
        assertEquals(-0.0, DoubleStream.repeat(-0.0, MAX).kthLargest(k).orElseThrow());
        assertTrue(Float.isNaN(FloatStream.repeat(Float.NaN, MAX).min().orElseThrow()));
        assertTrue(Double.isNaN(DoubleStream.repeat(Double.NaN, MAX).max().orElseThrow()));
        assertTrue(DoubleStream.repeat(Double.NaN, k - 1L).kthLargest(k).isEmpty());
        assertEquals("x", Stream.repeat("x", MAX).last().orElseThrow());
        assertThrows(NullPointerException.class, () -> Stream.repeat(null, MAX).last());
        final var stream = IntStream.repeat(8, 10);
        final var iterator = stream.iteratorEx();
        iterator.advance(10);
        assertTrue(stream.max().isEmpty());
    }

    @Test
    void meanMatchesTraversalIncludingCancelledIntermediateOverflow() {
        // The second addition overflows, but all five terms together fit. Round the exact mean once.
        final long first = MIN + 103;
        final long by = 3_700_000_000_000_000_000L;
        final long last = 5_576_627_963_145_224_295L;
        final long total = -9_116_860_184_273_878_525L;
        final double expected = (first + last) * 0.5;
        assertNotEquals((double) total / 5, expected);
        assertEquals(expected, LongStream.rangeClosed(first, last, by).average().orElseThrow());
        assertEquals(expected, LongStream.rangeClosed(first, last, by).map(x -> x).average().orElseThrow());
        assertEquals(total, LongStream.rangeClosed(first, last, by).sum());

        final long a = 3_000_000_000_000_000_170L;
        final double midpoint = a + 1;
        assertNotEquals((double) (3 * (a + 1)) / 3, midpoint);
        assertEquals(midpoint, LongStream.rangeClosed(a, a + 2).average().orElseThrow());
        assertEquals(midpoint, LongStream.rangeClosed(a + 2, a, -1).map(x -> x).average().orElseThrow());
        assertEquals((double) MAX, LongStream.rangeClosed(MAX - 5, MAX).average().orElseThrow());
        assertEquals((double) MIN, LongStream.rangeClosed(MIN, MIN + 5).average().orElseThrow());
    }

    @Test
    void onlyTheRemainderIsConsumedAndTheStreamIsClosed() {
        final AtomicInteger closes = new AtomicInteger();
        final LongStream longs = LongStream.rangeClosed(MIN, MAX).onClose(closes::incrementAndGet);
        final LongIteratorEx remaining = longs.iteratorEx();
        remaining.advance(MAX);
        remaining.advance(MAX);
        assertEquals(MAX - 1, remaining.nextLong());
        assertEquals(MAX, longs.sum());
        assertFalse(remaining.hasNext());
        assertEquals(1, closes.get());

        final LongStream full = LongStream.rangeClosed(MIN, MAX);
        assertEquals(MIN, full.iteratorEx().nextLong());
        assertEquals(0.0, full.average().orElseThrow());

        final IntStream ints = IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).onClose(closes::incrementAndGet);
        final IntIteratorEx rest = ints.iteratorEx();
        rest.advance(1L << 31);
        assertThrows(ArithmeticException.class, ints::sum);
        assertFalse(rest.hasNext());
        assertEquals(2, closes.get());
        assertThrows(IllegalStateException.class, ints::average);

        final LongStream empty = LongStream.range(9, 20);
        empty.iteratorEx().advance(11);
        assertEquals(0, empty.sum());
        assertTrue(IntStream.range(5, 5).average().isEmpty());
        assertTrue(LongStream.rangeClosed(1, 4, -1).average().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> IntStream.range(0, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> LongStream.rangeClosed(1, 1, 0));
    }

    @Test
    void intermediateStagesStillSeeEveryRequiredElement() {
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(15, IntStream.range(1, 6).map(x -> {
            reads.incrementAndGet();
            return x;
        }).sum());
        assertEquals(5, reads.getAndSet(0));
        assertEquals(3.0, LongStream.rangeClosed(5, 1, -1).filter(x -> {
            reads.incrementAndGet();
            return (x & 1) == 1;
        }).average().orElseThrow());
        assertEquals(5, reads.get());
    }

    @Test
    void narrowRangeSummariesUseTheRemainingEndpoints() {
        final AtomicInteger closes = new AtomicInteger();
        final ByteStream bytes = ByteStream.rangeClosed(Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) -3).onClose(closes::incrementAndGet);
        final ByteIteratorEx cursor = bytes.iteratorEx();
        cursor.advance(40);
        final var summary = bytes.summaryStatistics();
        assertEquals(46, summary.getCount());
        assertEquals(Byte.MIN_VALUE, summary.getMin());
        assertEquals((byte) 7, summary.getMax());
        assertEquals(-2_783, summary.getSum());
        assertEquals(-60.5, summary.getAverage());
        assertFalse(cursor.hasNext());
        assertEquals(1, closes.get());

        final ShortStream shorts = ShortStream.range((short) 30_000, (short) -31_000, (short) -3_000);
        final ShortIteratorEx remaining = shorts.iteratorEx();
        remaining.advance(4);
        assertEquals(-6_000.0, shorts.average().orElseThrow());
        assertFalse(remaining.hasNext());

        assertEquals(-32_768, ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).sum());
        assertEquals(2_147_450_880, CharStream.rangeClosed(Character.MIN_VALUE, Character.MAX_VALUE).sum());
        assertEquals(32_767.5, CharStream.rangeClosed(Character.MAX_VALUE, Character.MIN_VALUE, -1).average().orElseThrow());

        final CharStream exhausted = CharStream.range('a', 'd');
        exhausted.iteratorEx().advance(MAX);
        assertEquals(0, exhausted.summaryStatistics().getCount());
    }

    @Test
    void narrowRangesSelectRanksAndDetachBeforeCallingABoxedArrayGenerator() {
        assertEquals(Byte.MIN_VALUE, ByteStream.rangeClosed(Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) -1).kthLargest(256).orElseThrow());
        assertEquals('b', CharStream.rangeClosed('z', 'a', -2).kthLargest(13).orElseThrow());
        assertTrue(CharStream.rangeClosed('z', 'a', -2).kthLargest(14).isEmpty());
        assertEquals((short) -1, ShortStream.rangeClosed(Short.MAX_VALUE, Short.MIN_VALUE, Short.MIN_VALUE).min().orElseThrow());
        assertArrayEquals(new char[] { Character.MAX_VALUE }, CharStream.range(Character.MAX_VALUE, Character.MIN_VALUE, Integer.MIN_VALUE).toArray());
        assertArrayEquals(new char[] { 4 }, CharStream.rangeClosed((char) 4, (char) 3, Integer.MIN_VALUE).toArray());

        final ShortStream source = ShortStream.rangeClosed((short) 3_000, (short) 1_000, (short) -500);
        final ShortIteratorEx cursor = source.iteratorEx();
        assertTrue(cursor instanceof StreamBase.PrimitiveSeries<?>);
        assertEquals((short) 3_000, cursor.nextShort());
        assertArrayEquals(new Short[] { 2_500, 2_000, 1_500, 1_000 }, source.boxed().toArray(n -> {
            assertFalse(cursor.hasNext());
            return new Short[n];
        }));

        final AtomicInteger seen = new AtomicInteger();
        assertEquals(10, ByteStream.rangeClosed((byte) 1, (byte) 4).onEach(v -> seen.incrementAndGet()).sum());
        assertEquals(4, seen.get());
    }

    @Test
    void smallRangesMatchAnElementByElementReduction() {
        final Random random = new Random(837437);

        for (int i = 0; i < 1_000; i++) {
            final int start = random.nextInt(201) - 100;
            final int end = random.nextInt(201) - 100;
            final int step = (random.nextInt(10) + 1) * (random.nextBoolean() ? 1 : -1);
            final int[] ints = IntStream.range(start, end, step).toArray();
            assertEquals(IntStream.of(ints).sum(), IntStream.range(start, end, step).sum());
            assertEquals(IntStream.of(ints).average(), IntStream.range(start, end, step).average());
            final var intExpected = Arrays.stream(ints).summaryStatistics();
            final var intActual = IntStream.range(start, end, step).summaryStatistics();
            assertEquals(intExpected.getCount(), intActual.getCount());
            assertEquals(intExpected.getSum(), intActual.getSum());
            assertEquals(intExpected.getMin(), intActual.getMin());
            assertEquals(intExpected.getMax(), intActual.getMax());
            assertEquals(intExpected.getAverage(), intActual.getAverage());

            final int k = random.nextInt(1, 12);
            assertEquals(IntStream.of(ints).min(), IntStream.range(start, end, step).min());
            assertEquals(IntStream.of(ints).max(), IntStream.range(start, end, step).max());
            assertEquals(IntStream.of(ints).last(), IntStream.range(start, end, step).last());
            assertEquals(IntStream.of(ints).kthLargest(k), IntStream.range(start, end, step).kthLargest(k));

            final long scale = random.nextLong(1, MAX / 100);
            final long a = start * scale;
            final long b = end * scale;
            final long by = step * scale;
            final long[] longs = LongStream.rangeClosed(a, b, by).toArray();
            assertEquals(LongStream.of(longs).sum(), LongStream.rangeClosed(a, b, by).sum());
            assertEquals(LongStream.of(longs).average(), LongStream.rangeClosed(a, b, by).average());
            final var longExpected = Arrays.stream(longs).summaryStatistics();
            final var longActual = LongStream.rangeClosed(a, b, by).summaryStatistics();
            assertEquals(longExpected.getCount(), longActual.getCount());
            assertEquals(longExpected.getSum(), longActual.getSum());
            assertEquals(longExpected.getMin(), longActual.getMin());
            assertEquals(longExpected.getMax(), longActual.getMax());
            assertEquals(longExpected.getAverage(), longActual.getAverage());
            assertEquals(LongStream.of(longs).min(), LongStream.rangeClosed(a, b, by).min());
            assertEquals(LongStream.of(longs).max(), LongStream.rangeClosed(a, b, by).max());
            assertEquals(LongStream.of(longs).last(), LongStream.rangeClosed(a, b, by).last());
            assertEquals(LongStream.of(longs).kthLargest(k), LongStream.rangeClosed(a, b, by).kthLargest(k));
        }
    }
}
