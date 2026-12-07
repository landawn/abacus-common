package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Suppliers;

/**
 * Deep review 2026-11-27 G23 (LongStream.java): pins the behaviour documented in the reviewed Javadoc - sum() wraps like
 * the JDK, average() uses the exact total unlike the JDK, the unsigned-count range factories, and the non-trivial
 * usage examples.
 */
public class DeepReview20261127G23Test extends TestBase {

    // ---- sum(): wraps silently, like java.util.stream.LongStream.sum(); intermediate wraps cancel out

    @Test
    public void testSumWrapsLikeJdk() {
        assertEquals(Long.MIN_VALUE, LongStream.of(Long.MAX_VALUE, 1L).sum());
        assertEquals(java.util.stream.LongStream.of(Long.MAX_VALUE, 1L).sum(), LongStream.of(Long.MAX_VALUE, 1L).sum());
        // iterator-backed path
        assertEquals(Long.MIN_VALUE, LongStream.of(LongIterator.of(Long.MAX_VALUE, 1L)).sum());
    }

    @Test
    public void testSumIntermediateWrapCancelsOut() {
        assertEquals(Long.MAX_VALUE, LongStream.of(Long.MAX_VALUE, 1L, -1L).sum());
        assertEquals(Long.MAX_VALUE, LongStream.of(LongIterator.of(Long.MAX_VALUE, 1L, -1L)).sum());
        assertEquals(Long.MAX_VALUE, LongStream.of(Long.MAX_VALUE, 1L, -1L).parallel(2).sum());
    }

    @Test
    public void testSumBigIntegerExample() {
        final BigInteger safeSum = LongStream.of(Long.MAX_VALUE, 1L).mapToObj(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
        assertEquals(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE), safeSum);
    }

    // ---- average(): exact total, unlike the JDK (whose long sum wraps)

    @Test
    public void testAverageUsesExactTotalUnlikeJdk() {
        assertEquals(9.223372036854776E18, LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).average().orElseThrow(), 0d);
        assertEquals(9.223372036854776E18, LongStream.of(LongIterator.of(Long.MAX_VALUE, Long.MAX_VALUE)).average().orElseThrow(), 0d);
        assertEquals(-1.0, java.util.stream.LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).average().getAsDouble(), 0d);

        assertEquals(-9.223372036854776E18, LongStream.of(Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE).average().orElseThrow(), 0d);
        assertTrue(LongStream.empty().average().isEmpty());
    }

    @Test
    public void testSummaryStatisticsWrapExample() {
        final LongSummaryStatistics stats = LongStream.of(Long.MAX_VALUE, Long.MAX_VALUE).summaryStatistics();
        assertEquals(-2L, stats.getSum());
        assertEquals(-1.0, stats.getAverage(), 0d);
    }

    // ---- range / rangeClosed: unsigned element counts

    @Test
    public void testRangeFullSpanSkipAndCount() {
        // range(MIN, MAX) has 2^64 - 1 elements
        assertThrows(ArithmeticException.class, () -> LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE).count());
        assertArrayEquals(new long[] { Long.MAX_VALUE - 2, Long.MAX_VALUE - 1 },
                LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE - 1).toArray());

        // rangeClosed(MIN, MAX) has 2^64 elements: skipping 2^64 - 2 leaves the last two
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).count());
        assertArrayEquals(new long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE },
                LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).toArray());
        assertEquals(1L, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(1).count());

        // 2^63 elements: one more than Long.MAX_VALUE
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(0, Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, LongStream.range(0, Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(1, Long.MAX_VALUE).count());
    }

    @Test
    public void testRangeWithExtremeSteps() {
        assertArrayEquals(new long[] { Long.MIN_VALUE, -1L, Long.MAX_VALUE - 1 }, LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).toArray());
        assertArrayEquals(new long[] { Long.MIN_VALUE, -1L, Long.MAX_VALUE - 1 },
                LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE).toArray());
        assertArrayEquals(new long[] { 5L }, LongStream.range(5, -5, Long.MIN_VALUE).toArray());
        assertArrayEquals(new long[] { Long.MAX_VALUE, -1L }, LongStream.range(Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE).toArray());
        assertArrayEquals(new long[] { Long.MAX_VALUE, -1L }, LongStream.rangeClosed(Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE).toArray());
        assertArrayEquals(new long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE }, LongStream.rangeClosed(Long.MAX_VALUE - 1, Long.MAX_VALUE).toArray());
        assertArrayEquals(new long[] { Long.MAX_VALUE - 1 }, LongStream.range(Long.MAX_VALUE - 1, Long.MAX_VALUE).toArray());
        assertArrayEquals(new long[] { 7L }, LongStream.rangeClosed(7, 7, -3).toArray());
        assertArrayEquals(new long[] { 7L }, LongStream.rangeClosed(7, 8, 3).toArray());
        assertArrayEquals(new long[0], LongStream.range(7, 8, -1).toArray());
        assertArrayEquals(new long[0], LongStream.rangeClosed(8, 7, 1).toArray());
        assertThrows(IllegalArgumentException.class, () -> LongStream.range(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> LongStream.rangeClosed(0, 0, 0));
    }

    @Test
    public void testRangeOversizedToArrayFailsFast() {
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE).toArray());
        assertThrows(IllegalStateException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).toLongList());
    }

    @Test
    public void testRangeExamplesAndSortedFlag() {
        assertArrayEquals(new long[] { 0, 2, 4, 6, 8 }, LongStream.range(0, 10, 2).toArray());
        assertArrayEquals(new long[] { 10, 8, 6, 4, 2 }, LongStream.range(10, 0, -2).toArray());
        assertArrayEquals(new long[] { 1, 6, 11, 16 }, LongStream.range(1, 20, 5).toArray());
        assertArrayEquals(new long[] { 0, 2, 4, 6, 8, 10 }, LongStream.rangeClosed(0L, 10L, 2L).toArray());
        assertArrayEquals(new long[] { 10, 8, 6, 4, 2 }, LongStream.rangeClosed(10L, 1L, -2L).toArray());
        assertEquals(75L, LongStream.rangeClosed(10L, 15L).sum());

        final LongStream asc = LongStream.range(0, 5);
        assertSame(asc, asc.sorted());
        assertArrayEquals(new long[] { 0, 1, 2, 3, 4 }, asc.toArray());
        assertArrayEquals(new long[] { 2, 4, 6, 8, 10 }, LongStream.range(10, 0, -2).sorted().toArray());
    }

    // ---- non-trivial usage examples of the reviewed Javadoc

    @Test
    public void testGroupingExamples() {
        assertArrayEquals(new long[] { 3, 6, 21, 40 },
                LongStream.of(1L, 2L, 3L, 10L, 11L, 20L).rangeMap((first, next) -> next - first <= 1, (first, last) -> first + last).toArray());
        assertArrayEquals(new long[] { 2, 0, 2 },
                LongStream.of(100L, 102L, 105L, 200L, 202L).rangeMap((first, next) -> next - first < 5, (first, last) -> last - first).toArray());
        assertEquals(Arrays.asList("1-2", "3-3", "10-11", "20-20"),
                LongStream.of(1L, 2L, 3L, 10L, 11L, 20L).rangeMapToObj((first, next) -> next - first <= 1, (first, last) -> first + "-" + last).toList());

        assertEquals(Arrays.asList(LongList.of(1, 2, 3), LongList.of(10, 11), LongList.of(20)),
                LongStream.of(1L, 2L, 3L, 10L, 11L, 20L).collapse((last, next) -> next - last == 1).toList());
        assertArrayEquals(new long[] { 6, 21, 20 }, LongStream.of(1L, 2L, 3L, 10L, 11L, 20L).collapse((last, next) -> next - last == 1, Long::sum).toArray());
        assertArrayEquals(new long[] { 8, 100, 200 },
                LongStream.of(5L, 3L, 8L, 100L, 99L, 200L).collapse((last, next) -> Math.abs(next - last) < 10, Long::max).toArray());
        assertArrayEquals(new long[] { 8, 23 }, LongStream.of(1L, 2L, 5L, 6L, 7L, 10L).collapse((first, last, next) -> next - first < 5, Long::sum).toArray());
        assertArrayEquals(new long[] { 315, 405 },
                LongStream.of(100L, 105L, 110L, 200L, 205L).collapse((first, last, next) -> (next - first) <= 20, Long::sum).toArray());

        assertArrayEquals(new long[] { 11, 13, 16 }, LongStream.of(1L, 2L, 3L).scan(10L, Long::sum).toArray());
        assertArrayEquals(new long[] { 10, 30, 120 }, LongStream.of(2L, 3L, 4L).scan(5L, (a, b) -> a * b).toArray());
        assertArrayEquals(new long[] { 0, 1, 3, 6 }, LongStream.of(1L, 2L, 3L).scan(0L, true, Long::sum).toArray());
    }

    @Test
    public void testSelectionExamples() {
        assertArrayEquals(new long[] { 5, 8, 9 }, LongStream.of(1L, 5L, 3L, 9L, 2L, 8L).top(3).sorted().toArray());
        assertArrayEquals(new long[] { 1, 2, 3 }, LongStream.of(1L, 5L, 3L, 9L, 2L, 8L).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new long[] { -100, -75 }, LongStream.of(-100L, 50L, -75L, 25L).top(2, Comparator.comparingLong(Math::abs)).sorted().toArray());
        assertEquals(40L, LongStream.of(10L, 30L, 20L, 50L, 40L).kthLargest(2).orElseThrow());
        assertTrue(LongStream.of(1L, 2L, 3L).kthLargest(5).isEmpty());
        assertEquals(4L, LongStream.of(1, 3, 4, 6, 8).findFirst(x -> x % 2 == 0).orElseThrow());
        assertEquals(8L, LongStream.of(1, 3, 4, 6, 8).findLast(x -> x % 2 == 0).orElseThrow());
    }

    @Test
    public void testFlatMapExamples() {
        assertArrayEquals(new long[] { 0, 7 }, LongStream.of(1L).flatmap(x -> Arrays.asList((Long) null, 7L)).toArray());
        assertArrayEquals(new long[] { 1, 10, 2, 20 }, LongStream.of(1L, 2L).flatmap(x -> Arrays.asList(x, x * 10L)).toArray());
        assertArrayEquals(new long[] { 0, 0, 1, 0, 1, 2 }, LongStream.of(1L, 2L, 3L).flatMap(n -> LongStream.range(0, n)).toArray());
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5, 6 }, LongStream.of(1L, 3L, 5L).flattMap(n -> java.util.stream.LongStream.range(n, n + 2)).toArray());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5, 6 },
                LongStream.of(123L, 456L).flatMapToInt(n -> IntStream.of((int) (n / 100), (int) ((n / 10) % 10), (int) (n % 10))).toArray());
        assertArrayEquals(new long[] { 1, 10, 100, 2, 20, 200 }, LongStream.of(1L, 2L).mapMulti((n, consumer) -> {
            consumer.accept(n);
            consumer.accept(n * 10);
            consumer.accept(n * 100);
        }).toArray());
        assertEquals(-1985229329, LongStream.of(0x123456789ABCDEFL).mapToInt(l -> (int) (l & 0xFFFFFFFFL)).toArray()[0]);
    }

    @Test
    public void testMapExamples() {
        final Map<Long, Long> sums = LongStream.of(1L, 2L, 3L, 11L, 12L).toMap(n -> n / 10, n -> n, Long::sum);
        assertEquals(Long.valueOf(6), sums.get(0L));
        assertEquals(Long.valueOf(23), sums.get(1L));

        final TreeMap<Long, Long> mins = LongStream.of(10L, 20L, 30L, 15L, 25L).toMap(n -> n / 10, n -> n, Long::min, Suppliers.ofTreeMap());
        assertEquals("{1=10, 2=20, 3=30}", mins.toString());

        assertThrows(IllegalStateException.class, () -> LongStream.of(1L, 2L).toMap(n -> "k", n -> n));

        final Map<Long, List<Long>> groups = LongStream.of(8L, 3L, 5L, 18L, 13L, 15L).groupTo(n -> n / 10, Collectors.toList(), Suppliers.ofTreeMap());
        assertEquals("{0=[8, 3, 5], 1=[18, 13, 15]}", groups.toString());

        final Map<Long, Long> sumsByTen = LongStream.of(5L, 10L, 15L, 20L, 25L).groupTo(n -> n / 10, Collectors.summingLong(Long::longValue));
        assertEquals(Long.valueOf(5), sumsByTen.get(0L));
        assertEquals(Long.valueOf(25), sumsByTen.get(1L));
        assertEquals(Long.valueOf(45), sumsByTen.get(2L));
    }

    @Test
    public void testFactoryExamples() {
        final long[][] jagged = { { 1L, 2L, 3L }, { 4L, 5L }, { 6L, 7L, 8L, 9L } };
        assertArrayEquals(new long[] { 1, 4, 6, 2, 5, 7, 3, 8, 9 }, LongStream.flatten(jagged, true).toArray());
        assertArrayEquals(new long[] { 1, 2, 3, 0, 4, 5, 0, 0, 6, 7, 8, 9 }, LongStream.flatten(jagged, 0L, false).toArray());
        assertArrayEquals(new long[] { 1, 4, 6, 2, 5, 7, 3, -1, 8, -1, -1, 9 }, LongStream.flatten(jagged, -1L, true).toArray());
        assertArrayEquals(new long[] { 100, 200, 300, 400, 0, 0, 500, 600, 0 },
                LongStream.flatten(new long[][] { { 100L, 200L, 300L }, { 400L }, { 500L, 600L } }, 0L, false).toArray());

        assertArrayEquals(new long[] { 100, 50, 25, 12 }, LongStream.iterate(100L, n -> n >= 10, n -> n / 2).toArray());
        final AtomicLong counter = new AtomicLong(5);
        assertArrayEquals(new long[] { 0, 1, 2, 3, 4 }, LongStream.iterate(0L, () -> counter.getAndDecrement() > 0, n -> n + 1).toArray());
        assertEquals(2187L, LongStream.iterate(1L, n -> n * 3).filter(n -> n > 1000).findFirst().orElseThrow());

        assertArrayEquals(new long[] { 12, 27, 33 },
                LongStream.zip(new long[] { 1L, 2L, 3L }, new long[] { 4L, 5L }, new long[] { 7L }, 0L, 10L, 20L, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new long[] { 28, 80 },
                LongStream.zip(LongStream.of(1L, 2L, 3L), LongStream.of(4L, 5L), LongStream.of(7L, 8L), (x, y, z) -> x * y * z).toArray());
        assertArrayEquals(new long[] { 12, 27, 33 },
                LongStream
                        .zip(Arrays.asList(LongStream.of(1L, 2L, 3L), LongStream.of(4L, 5L), LongStream.of(7L)), new long[] { 0L, 10L, 20L },
                                values -> LongStream.of(values).sum())
                        .toArray());
        assertArrayEquals(new long[] { 10, 20, 15, 25 },
                LongStream.merge(new long[] { 10L, 20L }, new long[] { 15L, 25L }, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new long[] { 1, 2, 3, 5, 6, 7, 9, 10, 11 },
                LongStream
                        .merge(new long[] { 1L, 5L, 9L }, new long[] { 2L, 6L, 10L }, new long[] { 3L, 7L, 11L },
                                (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
        assertArrayEquals(new long[] { 20, 10 }, LongStream.merge(LongStream.of(10L), LongStream.of(20L), (x, y) -> MergeResult.TAKE_SECOND).toArray());
    }

    @Test
    public void testLongBufferLiveViewOfReadOnlyBuffer() {
        final long[] backing = { 1L, 2L, 3L, 4L };
        final LongBuffer readOnly = LongBuffer.wrap(backing).asReadOnlyBuffer();
        readOnly.position(1);

        final LongStream s = LongStream.of(readOnly);
        readOnly.limit(2); // does not shrink the window fixed at call time
        backing[3] = 40L; // a write before traversal is seen

        assertArrayEquals(new long[] { 2L, 3L, 40L }, s.toArray());
        assertEquals(1, readOnly.position());
    }
}
