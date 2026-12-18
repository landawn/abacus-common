package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Percentage;

@Tag("unit")
class PrimitiveOrderTraversalTest {
    private static final long MIN = Long.MIN_VALUE;
    private static final long MAX = Long.MAX_VALUE;
    private static final long[] REMAINDER = { 17, 11, 10, 9, 8, 7, 6, 5, 2, 1, 0, 19, 18 };

    private static LongStream withGaps() {
        final LongStream first = LongStream.range(0, 20).rotated(5);
        first.iteratorEx().advance(2); // Remove 15, 16.
        final LongStream second = first.reversed();
        second.iteratorEx().advance(3); // Remove 14, 13, 12.
        final LongStream third = second.rotated(8);
        third.iteratorEx().advance(2); // Remove 4, 3.
        return third.reverseSorted().rotated(-2);
    }

    @Test
    void lastOnADistinctRangeKeepsAPrefetchedSingletonAndSkipsAnyLongerTail() {
        for (final long length : new long[] { 1, 32, MAX }) {
            try (Stream<Long> values = LongStream.range(0, length).boxed().distinct()) {
                final ObjIteratorEx<Long> cursor = values.iteratorEx();
                assertTrue(cursor.hasNext());
                assertEquals(length - 1, values.last().get());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void orderedFloatingPointCopiesPreserveRawValuesAndDrainOnlyTheSuffix() {
        final float nan = Float.intBitsToFloat(0xffc01234);
        try (var stream = FloatStream.repeat(nan, 18).rotated(3)) {
            final var values = stream.iteratorEx();
            values.advance(15);
            final float[] copy = values.toArray();
            assertEquals(3, copy.length);
            for (final float value : copy) {
                assertEquals(Float.floatToRawIntBits(nan), Float.floatToRawIntBits(value));
            }
            assertArrayEquals(new float[0], values.toArray());
        }
        try (var stream = DoubleStream.repeat(-0d, 18).reversed()) {
            final var values = stream.iteratorEx();
            values.advance(16);
            assertArrayEquals(new double[] { -0d, -0d }, values.toArray());
            assertArrayEquals(new double[0], values.toArray());
        }
    }

    @Test
    void partialNestedReordersKeepAllRemainingRuns() {
        assertArrayEquals(REMAINDER, withGaps().toArray());
        assertEquals(Arrays.stream(REMAINDER).boxed().toList(), withGaps().boxed().toList());
        assertEquals(17L, withGaps().kthLargest(3).get());
        assertEquals(0L, withGaps().min().get());
        assertEquals(19L, withGaps().max().get());
        assertEquals(Arrays.stream(REMAINDER).sum(), withGaps().sum());
        assertEquals(Arrays.stream(REMAINDER).average().getAsDouble(), withGaps().average().get());

        final var result = withGaps().summaryStatisticsAndPercentiles();
        assertEquals(REMAINDER.length, result.left().getCount());
        assertEquals(Arrays.stream(REMAINDER).sum(), result.left().getSum());
        assertEquals(0L, result.left().getMin());
        assertEquals(19L, result.left().getMax());
        assertEquals(8L, result.right().get().get(Percentage._50));
        assertEquals(List.of(19L, 18L, 17L, 11L), withGaps().cycled(2).skip(11).limit(4).toList());
    }

    @Test
    void trimmingBothEndsOfASortedRangeDropsOnlyTheGapsOutsideTheSlice() {
        final LongStream ascending = withGaps().sorted();
        ascending.iteratorEx().advance(4); // Consume 0, 1, 2 and 5.
        final LongStream descending = ascending.reversed();
        descending.iteratorEx().advance(3); // Consume 19, 18 and 17.
        assertArrayEquals(new long[] { 6, 7, 8, 9, 10, 11 }, descending.reversed().toArray());
    }

    @Test
    void repeatedRightRotationsLeaveEveryThirdPositionOutOfTheUnsignedRange() {
        final int cuts = 512;
        LongStream ordered = LongStream.rangeClosed(MIN, MAX);
        for (int i = 0; i < cuts; i++) {
            ordered = ordered.rotated(3);
            assertEquals(MAX - 2 - 3L * i, ordered.iteratorEx().nextLong());
        }

        // The two largest values of each group remain, followed by the untouched suffix.
        final long[] expected = new long[2 * cuts + 2];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = MAX - i - i / 2;
        }
        assertArrayEquals(expected, ordered.reverseSorted().limit(expected.length).toArray());
    }

    @Test
    void closingTheDrainedSourceCannotMoveTheOriginOfTheReorderedRange() {
        final AtomicInteger closes = new AtomicInteger();
        final IntStream source = IntStream.range(10, 30, 2);
        final IntIteratorEx input = source.iteratorEx();
        input.advance(2);
        final IntStream rotated = source.onClose(() -> {
            assertFalse(input.hasNext());
            input.advance(MAX);
            assertEquals(0, input.count());
            assertArrayEquals(new int[0], input.toArray());
            assertThrows(NoSuchElementException.class, input::nextInt);
            closes.incrementAndGet();
        }).rotated(2);
        assertArrayEquals(new int[] { 26, 28, 14, 16, 18, 20, 22, 24 }, rotated.toArray());
        assertEquals(1, closes.get());

        final LongStream full = LongStream.rangeClosed(MIN, MAX);
        final LongIteratorEx wide = full.iteratorEx();
        final LongStream reversed = full.onClose(() -> {
            assertFalse(wide.hasNext());
            wide.advance(MAX);
            assertEquals(0, wide.count());
            assertThrows(NoSuchElementException.class, wide::nextLong);
            closes.incrementAndGet();
        }).reversed();
        assertArrayEquals(new long[] { MAX, MAX - 1, MAX - 2 }, reversed.limit(3).toArray());
        assertEquals(2, closes.get());
    }

    @Test
    void statisticsUseBothEndpointsOfAContiguousInteriorSpan() {
        final LongStream rotated = LongStream.range(10, 30, 2).rotated(2);
        rotated.iteratorEx().advance(4); // Consume 26, 28, 10 and 12, leaving 14 through 24.
        final var result = rotated.reversed().rotated(1).summaryStatisticsAndPercentiles();
        assertEquals(6, result.left().getCount());
        assertEquals(14, result.left().getMin());
        assertEquals(24, result.left().getMax());
        assertEquals(114, result.left().getSum());
        assertEquals(19d, result.left().getAverage());
        assertEquals(20L, result.right().get().get(Percentage._50));
    }

    @Test
    void boxedReadsKeepTheirValuesWhenTheGeneratorRevisitsTheSource() {
        final LongStream range = LongStream.rangeClosed(MAX, MAX - 30, -3);
        final LongIteratorEx input = range.iteratorEx();
        input.advance(2);
        final Long[] values = range.boxed().toArray(length -> {
            assertFalse(input.hasNext());
            input.advance(MAX);
            assertEquals(0, input.count());
            return new Long[length];
        });
        assertEquals(9, values.length);
        for (int i = 0; i < values.length; i++) {
            assertEquals(MAX - (i + 2L) * 3, values[i]);
        }

        final Long[] repeated = LongStream.repeat(1024, 12).boxed().toArray(Long[]::new);
        assertEquals(12, repeated.length);
        assertEquals(1024L, repeated[0]);
        assertEquals(repeated[0], repeated[11]);
        assertNotSame(repeated[0], repeated[11]);

        final Long value = 1024L;
        final Long[] objects = Stream.repeat(value, 12).rotated(1).toArray(Long[]::new);
        assertSame(value, objects[0]);
        assertSame(value, objects[11]);
    }

    @Test
    void boxedTailSurvivesACloseHandlerThatRevisitsTheOriginalCursor() {
        final IntStream range = IntStream.range(1, 51, 2);
        final IntIteratorEx input = range.iteratorEx();
        final AtomicInteger closes = new AtomicInteger();
        final List<Integer> tail = range.boxed().onClose(() -> {
            assertFalse(input.hasNext());
            input.advance(MAX);
            assertEquals(0, input.count());
            closes.incrementAndGet();
        }).takeLast(10).toList();
        assertEquals(List.of(31, 33, 35, 37, 39, 41, 43, 45, 47, 49), tail);
        assertEquals(1, closes.get());
    }

    @Test
    void copyingPreservesEachRunDirectionAcrossPrimitiveTypes() {
        assertArrayEquals(new byte[] { 3, 2, 1, 8, 7, 6, 5, 4 }, ByteStream.range((byte) 1, (byte) 9).rotated(3).reversed().rotated(-2).toArray());
        assertArrayEquals("cbahgfed".toCharArray(), CharStream.range('a', 'i').rotated(3).reversed().rotated(-2).toArray());
        assertArrayEquals(new short[] { 3, 2, 1, 8, 7, 6, 5, 4 }, ShortStream.range((short) 1, (short) 9).rotated(3).reversed().rotated(-2).toArray());
        assertArrayEquals(new int[] { 3, 2, 1, 8, 7, 6, 5, 4 }, IntStream.range(1, 9).rotated(3).reversed().rotated(-2).toArray());

        final float nan = Float.intBitsToFloat(0xffc01234);
        final float[] floats = FloatStream.repeat(nan, MAX).rotated(3).sorted().reversed().limit(2).toArray();
        assertEquals(2, floats.length);
        assertEquals(Float.floatToRawIntBits(nan), Float.floatToRawIntBits(floats[1]));
        assertArrayEquals(new double[] { -0d, -0d }, DoubleStream.repeat(-0d, MAX).reversed().rotated(5).sorted().limit(2).toArray());
    }

    @Test
    void primitiveListCopiesAfterAReorderIncludeOnlyTheRemainingValues() {
        assertArrayEquals(new byte[] { 1, 2, 3 }, ByteStream.range((byte) 1, (byte) 6).rotated(2).skip(2).toByteList().toArray());
        assertArrayEquals("abc".toCharArray(), CharStream.range('a', 'f').rotated(2).skip(2).toCharList().toArray());
        assertArrayEquals(new short[] { 1, 2, 3 }, ShortStream.range((short) 1, (short) 6).rotated(2).skip(2).toShortList().toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.range(1, 6).rotated(2).skip(2).toIntList().toArray());
        assertArrayEquals(new long[] { 1, 2, 3 }, LongStream.range(1, 6).rotated(2).skip(2).toLongList().toArray());
        assertArrayEquals(new float[] { -0f, -0f, -0f }, FloatStream.repeat(-0f, 12).reversed().skip(9).toFloatList().toArray());
        assertArrayEquals(new double[] { -0d, -0d, -0d }, DoubleStream.repeat(-0d, 12).reversed().skip(9).toDoubleList().toArray());
    }

    @Test
    void integralTerminalsUseTheRemainingPositionsWithoutExpandingTheInput() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(MIN, LongStream.rangeClosed(MIN, MAX).rotated(3).reversed().sum());
            assertEquals(-0.5, LongStream.rangeClosed(MAX, MIN, -1).reversed().rotated(3).average().get());

            final var ints = IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).rotated(7).reversed().summaryStatisticsAndPercentiles();
            assertEquals(1L << 32, ints.left().getCount());
            assertEquals(Integer.MIN_VALUE, ints.left().getSum());
            assertEquals(0, ints.right().get().get(Percentage._50));

            final long size = (1L << 32) + 1_020;
            final BigInteger total = BigInteger.valueOf(Integer.MAX_VALUE).multiply(BigInteger.valueOf(size));
            assertEquals(total.doubleValue() / size, IntStream.repeat(Integer.MAX_VALUE, size).rotated(-2).reversed().average().get());
            final IntStream repeated = IntStream.repeat(Integer.MAX_VALUE, MAX).reversed().rotated(5);
            final IntIteratorEx input = repeated.iteratorEx();
            assertThrows(ArithmeticException.class, repeated::sum);
            assertFalse(input.hasNext());
            assertEquals(MAX, CharStream.repeat('\0', MAX).reversed().rotated(3).summaryStatisticsAndPercentiles().left().getCount());
            assertEquals(-MAX, ShortStream.repeat((short) -1, MAX).reversed().summaryStatistics().getSum());
        });
    }

    @Test
    void rotatedLongMeanRoundsTheExactTotalOnceEvenForUnsignedCounts() {
        final int turn = 1_500_004;
        final int removed = 1_200_001;
        for (final boolean full : new boolean[] { false, true }) {
            final LongStream range = full ? LongStream.rangeClosed(MIN, MAX) : LongStream.range(0, MAX);
            final LongStream shifted = range.rotated(turn);
            final LongIteratorEx input = shifted.iteratorEx();
            input.advance(removed);

            final BigInteger size = full ? BigInteger.ONE.shiftLeft(64) : BigInteger.valueOf(MAX);
            final BigInteger sum = full ? BigInteger.valueOf(MIN) : size.multiply(size.subtract(BigInteger.ONE)).shiftRight(1);
            final BigInteger first = BigInteger.valueOf(MAX - turn + (full ? 1 : 0));
            final BigInteger dropped = first.shiftLeft(1).add(BigInteger.valueOf(removed - 1L)).multiply(BigInteger.valueOf(removed)).shiftRight(1);
            final BigDecimal expected = new BigDecimal(sum.subtract(dropped)).divide(new BigDecimal(size.subtract(BigInteger.valueOf(removed))), 90,
                    RoundingMode.HALF_EVEN);
            assertEquals(expected.doubleValue(), shifted.average().get());
            assertFalse(input.hasNext());
        }
    }

    @Test
    void failedStatisticsStopAfterTheFirstUnrepresentableElement() {
        final LongStream wide = LongStream.rangeClosed(MIN, MAX).rotated(3).reversed();
        final LongIteratorEx longs = wide.iteratorEx();
        assertThrows(ArithmeticException.class, wide::summaryStatisticsAndPercentiles);
        assertEquals(-4L, longs.nextLong());
        assertEquals(MAX, longs.count());

        final ByteStream beyond = ByteStream.repeat(Byte.MIN_VALUE, (1L << 56) + 4).reversed().rotated(3);
        final ByteIteratorEx bytes = beyond.iteratorEx();
        assertThrows(ArithmeticException.class, beyond::summaryStatisticsAndPercentiles);
        assertEquals(3, bytes.count());
    }

    @Test
    void exhaustedOrdersReleaseOmittedPositionsWithoutInvalidatingBulkCopies() throws ReflectiveOperationException {
        final Field gaps = StreamBase.SeriesOrder.class.getDeclaredField("gaps");
        gaps.setAccessible(true);
        for (int mode = 0; mode < 6; mode++) {
            try (LongStream stream = withGaps()) {
                final LongIteratorEx input = stream.iteratorEx();
                final StreamBase.SeriesOrder<?> order = ((StreamBase.PrimitiveOrder) input).order();
                assertTrue(input.hasNext());
                assertNotNull(gaps.get(order));
                switch (mode) {
                    case 0 -> {
                        for (final long value : REMAINDER) {
                            assertEquals(value, input.nextLong());
                        }
                    }
                    case 1 -> assertEquals(REMAINDER.length, input.count());
                    case 2 -> input.advance(REMAINDER.length);
                    case 3 -> assertEquals(8L, stream.percentiles().get().get(Percentage._50));
                    case 4 -> assertArrayEquals(Arrays.stream(REMAINDER).boxed().toArray(Long[]::new), order.fillArray(n -> {
                        assertFalse(input.hasNext());
                        assertEquals(0, input.count());
                        return new Long[n];
                    }));
                    default -> assertEquals(Arrays.stream(REMAINDER).boxed().toList().reversed(),
                            stream.onClose(() -> assertEquals(0, input.count())).reversed().toList());
                }
                assertFalse(input.hasNext());
                assertNull(gaps.get(order));
            }
        }
    }

    @Test
    void onlyAscendingSortCachesAnInitializationFailure() {
        for (int mode = 0; mode < 4; mode++) {
            final IllegalArgumentException failure = new IllegalArgumentException("close");
            final LongStream source = LongStream.range(0, 20).rotated(3).onClose(() -> {
                throw failure;
            });
            try (LongStream result = switch (mode) {
                case 0 -> source.sorted();
                case 1 -> source.reverseSorted();
                case 2 -> source.reversed();
                default -> source.rotated(-4);
            }) {
                final LongIteratorEx cursor = result.iteratorEx();
                assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
                if (mode == 0) {
                    assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::nextLong));
                } else {
                    assertThrows(IllegalStateException.class, cursor::nextLong);
                }
            }
        }
    }

    @Test
    void longOrderChainsOpenIterativelyAndCloseEveryOwnerOnce() {
        final AtomicInteger closes = new AtomicInteger();
        LongStream stream = LongStream.range(0, 20);
        for (int i = 0; i < 4_096; i++) {
            final LongStream next = stream.onClose(closes::incrementAndGet);
            stream = switch (i % 4) {
                case 0 -> next.rotated(3);
                case 1 -> next.reverseSorted();
                case 2 -> next.reversed();
                default -> next.sorted();
            };
        }
        assertEquals(0, closes.get());
        assertEquals(20L, stream.count());
        assertEquals(4_096, closes.get());
    }
}
