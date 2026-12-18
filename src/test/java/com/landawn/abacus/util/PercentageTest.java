package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class PercentageTest extends TestBase {

    @Test
    public void testRange_inclusive() {
        ImmutableSet<Percentage> range = Percentage.range(Percentage._40, Percentage._60);
        assertNotNull(range);
        assertTrue(range.contains(Percentage._40));
        assertTrue(range.contains(Percentage._50));
        assertFalse(range.contains(Percentage._60));
    }

    @Test
    public void testRange_withStep() {
        ImmutableSet<Percentage> range = Percentage.range(Percentage._10, Percentage._50, Percentage._10);
        assertNotNull(range);
        assertTrue(range.contains(Percentage._10));
        assertTrue(range.contains(Percentage._20));
        assertTrue(range.contains(Percentage._30));
        assertTrue(range.contains(Percentage._40));
        assertFalse(range.contains(Percentage._50));
    }

    @Test
    public void testRange() {
        ImmutableSet<Percentage> range1 = Percentage.range(Percentage._10, Percentage._50);
        Assertions.assertTrue(range1.contains(Percentage._10));
        Assertions.assertTrue(range1.contains(Percentage._20));
        Assertions.assertTrue(range1.contains(Percentage._30));
        Assertions.assertTrue(range1.contains(Percentage._40));
        Assertions.assertFalse(range1.contains(Percentage._50));
        Assertions.assertFalse(range1.contains(Percentage._5));

        ImmutableSet<Percentage> range2 = Percentage.range(Percentage._0_0001, Percentage._0_1);
        Assertions.assertTrue(range2.contains(Percentage._0_0001));
        Assertions.assertTrue(range2.contains(Percentage._0_001));
        Assertions.assertTrue(range2.contains(Percentage._0_01));
        Assertions.assertFalse(range2.contains(Percentage._0_1));

        ImmutableSet<Percentage> range3 = Percentage.range(Percentage._90, Percentage._99_9999);
        Assertions.assertTrue(range3.contains(Percentage._90));
        Assertions.assertTrue(range3.contains(Percentage._95));
        Assertions.assertTrue(range3.contains(Percentage._99));
        Assertions.assertTrue(range3.contains(Percentage._99_999));
        Assertions.assertFalse(range3.contains(Percentage._99_9999));

        ImmutableSet<Percentage> emptyRange = Percentage.range(Percentage._50, Percentage._50);
        Assertions.assertTrue(emptyRange.isEmpty());

        ImmutableSet<Percentage> singleRange = Percentage.range(Percentage._5, Percentage._6);
        Assertions.assertEquals(1, singleRange.size());
        Assertions.assertTrue(singleRange.contains(Percentage._5));
    }

    @Test
    public void testRangeWithStep() {
        ImmutableSet<Percentage> range1 = Percentage.range(Percentage._10, Percentage._50, Percentage._10);
        Assertions.assertTrue(range1.contains(Percentage._10));
        Assertions.assertTrue(range1.contains(Percentage._20));
        Assertions.assertTrue(range1.contains(Percentage._30));
        Assertions.assertTrue(range1.contains(Percentage._40));
        Assertions.assertFalse(range1.contains(Percentage._50));
        Assertions.assertFalse(range1.contains(Percentage._5));

        ImmutableSet<Percentage> range2 = Percentage.range(Percentage._1, Percentage._10, Percentage._1);
        Assertions.assertTrue(range2.contains(Percentage._1));
        Assertions.assertTrue(range2.contains(Percentage._2));
        Assertions.assertTrue(range2.contains(Percentage._5));
        Assertions.assertTrue(range2.contains(Percentage._9));
        Assertions.assertFalse(range2.contains(Percentage._10));

        ImmutableSet<Percentage> range3 = Percentage.range(Percentage._5, Percentage._20, Percentage._5);
        Assertions.assertTrue(range3.contains(Percentage._5));
        Assertions.assertTrue(range3.contains(Percentage._10));
        Assertions.assertFalse(range3.contains(Percentage._20));

        ImmutableSet<Percentage> emptyRange = Percentage.range(Percentage._50, Percentage._50, Percentage._10);
        Assertions.assertTrue(emptyRange.isEmpty());

        // Discrete table: 1% + 10% is 11%, which is not a constant, so only _1 is kept.
        ImmutableSet<Percentage> unaligned = Percentage.range(Percentage._1, Percentage._50, Percentage._10);
        Assertions.assertEquals(1, unaligned.size());
        Assertions.assertTrue(unaligned.contains(Percentage._1));
        Assertions.assertFalse(unaligned.contains(Percentage._10));
    }

    @Test
    public void testRangeCaching() {
        ImmutableSet<Percentage> range1a = Percentage.range(Percentage._10, Percentage._50);
        ImmutableSet<Percentage> range1b = Percentage.range(Percentage._10, Percentage._50);
        Assertions.assertSame(range1a, range1b, "Same ranges should return cached instance");

        ImmutableSet<Percentage> range2a = Percentage.range(Percentage._10, Percentage._50, Percentage._10);
        ImmutableSet<Percentage> range2b = Percentage.range(Percentage._10, Percentage._50, Percentage._10);
        Assertions.assertSame(range2a, range2b, "Same ranges with step should return cached instance");

        ImmutableSet<Percentage> range3a = Percentage.rangeClosed(Percentage._20, Percentage._80);
        ImmutableSet<Percentage> range3b = Percentage.rangeClosed(Percentage._20, Percentage._80);
        Assertions.assertSame(range3a, range3b, "Same closed ranges should return cached instance");

        ImmutableSet<Percentage> range4a = Percentage.rangeClosed(Percentage._20, Percentage._80, Percentage._10);
        ImmutableSet<Percentage> range4b = Percentage.rangeClosed(Percentage._20, Percentage._80, Percentage._10);
        Assertions.assertSame(range4a, range4b, "Same closed ranges with step should return cached instance");
    }

    @Test
    public void testRangeCachingIsAtomicUnderConcurrentFirstAccess() throws Exception {
        // Use a fresh cache so the race remains cold regardless of test execution order.
        final Percentage.RangeCache cache = new Percentage.RangeCache(Percentage._40);

        final int threadCount = 32;
        final ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        final CountDownLatch ready = new CountDownLatch(threadCount);
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<ImmutableSet<Percentage>>> futures = new ArrayList<>(threadCount);

        try {
            for (int i = 0; i < threadCount; i++) {
                final boolean longerRange = i % 2 == 0;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return longerRange ? cache.get(Percentage._60.ordinal(), Percentage._10) : cache.get(Percentage._55.ordinal(), Percentage._10);
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            final ImmutableSet<Percentage> expected = futures.get(0).get();
            assertEquals(Set.of(Percentage._40, Percentage._50), expected);

            for (final Future<ImmutableSet<Percentage>> future : futures) {
                Assertions.assertSame(expected, future.get());
            }
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    public void testEquivalentRangesShareOrderedResults() {
        final ImmutableSet<Percentage> range = Percentage.range(Percentage._40, Percentage._60);
        Assertions.assertSame(range, Percentage.rangeClosed(Percentage._40, Percentage._55));
        Assertions.assertSame(range, Percentage.range(Percentage._40, Percentage._60, Percentage._0_0001));
        assertEquals(List.of(Percentage._40, Percentage._45, Percentage._50, Percentage._55), new ArrayList<>(range));

        final ImmutableSet<Percentage> stepped = Percentage.range(Percentage._40, Percentage._60, Percentage._10);
        Assertions.assertSame(stepped, Percentage.rangeClosed(Percentage._40, Percentage._55, Percentage._10));
        assertTrue(stepped.spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertEquals(List.of(Percentage._40, Percentage._50), stepped.parallelStream().toList());

        final Percentage last = Percentage._99_9999;
        assertEquals(List.of(Percentage._99_999, last), new ArrayList<>(Percentage.rangeClosed(Percentage._99_999, last)));
        assertEquals(List.of(last), new ArrayList<>(Percentage.rangeClosed(last, last, Percentage._50)));
        Assertions.assertSame(Percentage.rangeClosed(last, last), Percentage.rangeClosed(last, last, Percentage._50));
    }

    @Test
    public void testDifferentStepsCanSelectTheSameImmutableRange() {
        final ImmutableSet<Percentage> one = Percentage.range(Percentage._1, Percentage._50, Percentage._10);
        Assertions.assertSame(one, Percentage.range(Percentage._1, Percentage._20, Percentage._95));
        Assertions.assertSame(one, Percentage.rangeClosed(Percentage._1, Percentage._1));

        final ImmutableSet<Percentage> range = Percentage.range(Percentage._40, Percentage._60);
        Assertions.assertSame(range, Percentage.rangeClosed(Percentage._40, Percentage._55, Percentage._5));
        assertTrue(range.spliterator().hasCharacteristics(Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.SIZED));
        assertEquals(List.of(Percentage._40, Percentage._45, Percentage._50, Percentage._55), range.parallelStream().toList());
        final var iterator = range.iterator();
        assertEquals(Percentage._40, iterator.next());
        Assertions.assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertFalse(range.contains(null));
        assertEquals(4, range.size());
    }

    @Test
    public void testRangeClosed_inclusive() {
        ImmutableSet<Percentage> range = Percentage.rangeClosed(Percentage._40, Percentage._60);
        assertNotNull(range);
        assertTrue(range.contains(Percentage._40));
        assertTrue(range.contains(Percentage._50));
        assertTrue(range.contains(Percentage._60));
    }

    @Test
    public void testRangeClosed_withStep() {
        ImmutableSet<Percentage> range = Percentage.rangeClosed(Percentage._10, Percentage._50, Percentage._10);
        assertNotNull(range);
        assertTrue(range.contains(Percentage._10));
        assertTrue(range.contains(Percentage._20));
        assertTrue(range.contains(Percentage._30));
        assertTrue(range.contains(Percentage._40));
        assertTrue(range.contains(Percentage._50));
    }

    @Test
    public void testRangeClosed() {
        ImmutableSet<Percentage> range1 = Percentage.rangeClosed(Percentage._10, Percentage._50);
        Assertions.assertTrue(range1.contains(Percentage._10));
        Assertions.assertTrue(range1.contains(Percentage._20));
        Assertions.assertTrue(range1.contains(Percentage._30));
        Assertions.assertTrue(range1.contains(Percentage._40));
        Assertions.assertTrue(range1.contains(Percentage._50));
        Assertions.assertFalse(range1.contains(Percentage._60));

        ImmutableSet<Percentage> singleRange = Percentage.rangeClosed(Percentage._95, Percentage._95);
        Assertions.assertEquals(1, singleRange.size());
        Assertions.assertTrue(singleRange.contains(Percentage._95));

        ImmutableSet<Percentage> highRange = Percentage.rangeClosed(Percentage._99, Percentage._99_9999);
        Assertions.assertTrue(highRange.contains(Percentage._99));
        Assertions.assertTrue(highRange.contains(Percentage._99_9));
        Assertions.assertTrue(highRange.contains(Percentage._99_99));
        Assertions.assertTrue(highRange.contains(Percentage._99_999));
        Assertions.assertTrue(highRange.contains(Percentage._99_9999));
    }

    @Test
    public void testRangeClosedWithStep() {
        ImmutableSet<Percentage> range1 = Percentage.rangeClosed(Percentage._10, Percentage._50, Percentage._10);
        Assertions.assertTrue(range1.contains(Percentage._10));
        Assertions.assertTrue(range1.contains(Percentage._20));
        Assertions.assertTrue(range1.contains(Percentage._30));
        Assertions.assertTrue(range1.contains(Percentage._40));
        Assertions.assertTrue(range1.contains(Percentage._50));
        Assertions.assertFalse(range1.contains(Percentage._60));

        ImmutableSet<Percentage> range2 = Percentage.rangeClosed(Percentage._90, Percentage._99, Percentage._1);
        Assertions.assertTrue(range2.contains(Percentage._90));
        Assertions.assertTrue(range2.contains(Percentage._91));
        Assertions.assertTrue(range2.contains(Percentage._95));
        Assertions.assertTrue(range2.contains(Percentage._99));

        ImmutableSet<Percentage> singleRange = Percentage.rangeClosed(Percentage._5, Percentage._5, Percentage._1);
        Assertions.assertEquals(1, singleRange.size());
        Assertions.assertTrue(singleRange.contains(Percentage._5));
    }

    @Test
    public void testDoubleValue_50() {
        assertEquals(0.50, Percentage._50.doubleValue(), 0.0001);
    }

    @Test
    public void testDoubleValue_95() {
        assertEquals(0.95, Percentage._95.doubleValue(), 0.0001);
    }

    @Test
    public void testDoubleValue_smallPercentages() {
        assertEquals(0.000001, Percentage._0_0001.doubleValue(), 0.0000001);
        assertEquals(0.00001, Percentage._0_001.doubleValue(), 0.000001);
        assertEquals(0.0001, Percentage._0_01.doubleValue(), 0.00001);
        assertEquals(0.001, Percentage._0_1.doubleValue(), 0.0001);
    }

    @Test
    public void testDoubleValue_highPercentages() {
        assertEquals(0.99, Percentage._99.doubleValue(), 0.0001);
        assertEquals(0.999, Percentage._99_9.doubleValue(), 0.0001);
        assertEquals(0.9999, Percentage._99_99.doubleValue(), 0.00001);
        assertEquals(0.99999, Percentage._99_999.doubleValue(), 0.000001);
    }

    @Test
    public void testDoubleValue() {
        Assertions.assertEquals(0.000001, Percentage._0_0001.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.00001, Percentage._0_001.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.0001, Percentage._0_01.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.001, Percentage._0_1.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.01, Percentage._1.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.05, Percentage._5.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.10, Percentage._10.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.50, Percentage._50.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.90, Percentage._90.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.95, Percentage._95.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.99, Percentage._99.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.999, Percentage._99_9.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.9999, Percentage._99_99.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.99999, Percentage._99_999.doubleValue(), 0.0000001);
        Assertions.assertEquals(0.999999, Percentage._99_9999.doubleValue(), 0.0000001);
    }

    @Test
    public void testScaledValuesMatchDecimalSteps() {
        for (final Percentage first : Percentage.values()) {
            final int start = scaled(first);
            assertEquals(start, BigDecimal.valueOf(first.doubleValue()).movePointRight(6).intValueExact());

            for (final Percentage step : Percentage.values()) {
                final List<Percentage> expected = new ArrayList<>();
                final int increment = scaled(step);

                for (final Percentage value : Percentage.values()) {
                    if (value.compareTo(first) >= 0 && (scaled(value) - start) % increment == 0) {
                        expected.add(value);
                    }
                }

                assertEquals(expected, new ArrayList<>(Percentage.rangeClosed(first, Percentage._99_9999, step)));
            }
        }
    }

    private static int scaled(final Percentage percentage) {
        final String str = percentage.toString();
        return new BigDecimal(str.substring(0, str.length() - 1)).movePointRight(4).intValueExact();
    }

    @Test
    public void testEnumValues() {
        Percentage[] values = Percentage.values();
        Assertions.assertTrue(values.length > 0, "Should have percentage values");

        for (int i = 1; i < values.length; i++) {
            Assertions.assertTrue(values[i].doubleValue() > values[i - 1].doubleValue(), "Percentages should be in ascending order");
        }

        Assertions.assertEquals(Percentage._50, Percentage.valueOf("_50"));
        Assertions.assertEquals(Percentage._99_9999, Percentage.valueOf("_99_9999"));
    }

    @Test
    public void testToString_50() {
        assertEquals("50%", Percentage._50.toString());
    }

    @Test
    public void testToString_95() {
        assertEquals("95%", Percentage._95.toString());
    }

    @Test
    public void testToString() {
        Assertions.assertEquals("0.0001%", Percentage._0_0001.toString());
        Assertions.assertEquals("0.001%", Percentage._0_001.toString());
        Assertions.assertEquals("1%", Percentage._1.toString());
        Assertions.assertEquals("5%", Percentage._5.toString());
        Assertions.assertEquals("10%", Percentage._10.toString());
        Assertions.assertEquals("50%", Percentage._50.toString());
        Assertions.assertEquals("90%", Percentage._90.toString());
        Assertions.assertEquals("95%", Percentage._95.toString());
        Assertions.assertEquals("99%", Percentage._99.toString());
        Assertions.assertEquals("99.9%", Percentage._99_9.toString());
        Assertions.assertEquals("99.99%", Percentage._99_99.toString());
        Assertions.assertEquals("99.999%", Percentage._99_999.toString());
        Assertions.assertEquals("99.9999%", Percentage._99_9999.toString());
    }

    @Test
    public void testIntegration_calculation() {
        double total = 1000.0;
        double result = total * Percentage._10.doubleValue();
        assertEquals(100.0, result, 0.01);
    }

    @Test
    public void testValues() {
        Percentage[] percentages = Percentage.values();
        assertNotNull(percentages);
        assertTrue(percentages.length > 0);
    }

    @Test
    public void testInvertedRangesAndNullValidation() {
        Assertions.assertTrue(Percentage.range(Percentage._60, Percentage._40).isEmpty());
        Assertions.assertTrue(Percentage.range(Percentage._60, Percentage._40, Percentage._10).isEmpty());
        Assertions.assertTrue(Percentage.rangeClosed(Percentage._60, Percentage._40).isEmpty());
        Assertions.assertTrue(Percentage.rangeClosed(Percentage._60, Percentage._40, Percentage._10).isEmpty());

        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.range(null, Percentage._50));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.range(Percentage._10, null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.range(null, Percentage._50, Percentage._10));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.range(Percentage._10, null, Percentage._10));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.range(Percentage._10, Percentage._50, null));

        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.rangeClosed(null, Percentage._50));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.rangeClosed(Percentage._10, null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.rangeClosed(null, Percentage._50, Percentage._10));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.rangeClosed(Percentage._10, null, Percentage._10));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Percentage.rangeClosed(Percentage._10, Percentage._50, null));
    }

}
