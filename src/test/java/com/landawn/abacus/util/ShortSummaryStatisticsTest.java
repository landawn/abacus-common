package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ShortSummaryStatisticsTest extends TestBase {

    @Test
    public void testDefaultConstructor() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();

        Assertions.assertEquals(0, stats.getCount());
        Assertions.assertEquals(0L, stats.getSum());
        Assertions.assertEquals(Short.MAX_VALUE, stats.getMin());
        Assertions.assertEquals(Short.MIN_VALUE, stats.getMax());
        Assertions.assertEquals(0.0, stats.getAverage());
    }

    @Test
    public void testConstructorWithValues() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics(5, (short) 10, (short) 50, 150);

        Assertions.assertEquals(5, stats.getCount());
        Assertions.assertEquals(150L, stats.getSum());
        Assertions.assertEquals((short) 10, stats.getMin());
        Assertions.assertEquals((short) 50, stats.getMax());
        Assertions.assertEquals(30.0, stats.getAverage());
    }

    @Test
    public void testConstructorValidatesEmptyState() {
        Assertions.assertDoesNotThrow(() -> new ShortSummaryStatistics(0, Short.MAX_VALUE, Short.MIN_VALUE, 0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new ShortSummaryStatistics(0, (short) 0, (short) 0, 1));
    }

    @Test
    public void testAccept() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();

        stats.accept((short) 10);
        stats.accept((short) 20);
        stats.accept((short) 30);

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(60L, stats.getSum());
        Assertions.assertEquals((short) 10, stats.getMin());
        Assertions.assertEquals((short) 30, stats.getMax());
        Assertions.assertEquals(20.0, stats.getAverage());
    }

    @Test
    public void testCombine() {
        ShortSummaryStatistics stats1 = new ShortSummaryStatistics();
        stats1.accept((short) 10);
        stats1.accept((short) 20);

        ShortSummaryStatistics stats2 = new ShortSummaryStatistics();
        stats2.accept((short) 30);
        stats2.accept((short) 40);

        stats1.combine(stats2);

        Assertions.assertEquals(4, stats1.getCount());
        Assertions.assertEquals(100L, stats1.getSum());
        Assertions.assertEquals((short) 10, stats1.getMin());
        Assertions.assertEquals((short) 40, stats1.getMax());
        Assertions.assertEquals(25.0, stats1.getAverage());
    }

    @Test
    public void testGetMin() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        Assertions.assertEquals(Short.MAX_VALUE, stats.getMin());

        stats.accept((short) 50);
        stats.accept((short) 10);
        stats.accept((short) 30);

        Assertions.assertEquals((short) 10, stats.getMin());
    }

    @Test
    public void testGetMax() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        Assertions.assertEquals(Short.MIN_VALUE, stats.getMax());

        stats.accept((short) 10);
        stats.accept((short) 50);
        stats.accept((short) 30);

        Assertions.assertEquals((short) 50, stats.getMax());
    }

    @Test
    public void testGetCount() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        Assertions.assertEquals(0, stats.getCount());

        stats.accept((short) 1);
        Assertions.assertEquals(1, stats.getCount());

        stats.accept((short) 2);
        Assertions.assertEquals(2, stats.getCount());
    }

    @Test
    public void testGetSum() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        Assertions.assertEquals(0L, stats.getSum());

        stats.accept((short) 10);
        stats.accept((short) 20);
        stats.accept((short) 30);

        Assertions.assertEquals(60L, stats.getSum());
    }

    @Test
    public void testGetAverage() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        Assertions.assertEquals(0.0, stats.getAverage());

        stats.accept((short) 10);
        stats.accept((short) 20);
        stats.accept((short) 30);
        stats.accept((short) 40);

        Assertions.assertEquals(25.0, stats.getAverage());
    }

    @Test
    public void testToString() {
        ShortSummaryStatistics stats = new ShortSummaryStatistics();
        stats.accept((short) 10);
        stats.accept((short) 20);

        String str = stats.toString();
        Assertions.assertTrue(str.contains("min=10"));
        Assertions.assertTrue(str.contains("max=20"));
        Assertions.assertTrue(str.contains("count=2"));
        Assertions.assertTrue(str.contains("sum=30"));
        Assertions.assertTrue(str.contains("average=15.000000"));
    }

    // FINDING 27: toString() must render the same text on every machine. Byte/Char/Short built their text with the
    // default locale, so the average printed as "15,000000" under a comma-decimal locale and the integral
    // conversions used the locale's own zero digit, while FloatSummaryStatistics already pinned Locale.ROOT - one
    // family, two renderings.
    @Test
    public void reviewFixes20260908_toStringRendersWithLocaleRootWhateverTheDefaultLocaleIs() {
        final ShortSummaryStatistics stats = new ShortSummaryStatistics();
        stats.accept((short) 10);
        stats.accept((short) 20);

        final String expected = "{min=10, max=20, count=2, sum=30, average=15.000000}";
        Assertions.assertEquals(expected, stats.toString());

        final java.util.Locale prev = java.util.Locale.getDefault();

        try {
            for (final String tag : new String[] { "de-DE", "fr-FR", "hi-IN-u-nu-deva", "ar-EG-u-nu-arab" }) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag));
                Assertions.assertEquals(expected, stats.toString(), tag);
            }
        } finally {
            java.util.Locale.setDefault(prev);
        }
    }

    @Test
    public void testSummaryStatisticsStateValidation() {
        assertThrows(IllegalArgumentException.class, () -> new ShortSummaryStatistics(-1, (short) 0, (short) 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShortSummaryStatistics(2, (short) 5, (short) 1, 6));
        assertThrows(IllegalArgumentException.class, () -> new ShortSummaryStatistics(0, Short.MAX_VALUE, Short.MIN_VALUE, 1));
        assertEquals(2, new ShortSummaryStatistics(2, (short) 1, (short) 5, 6).getCount());

        assertThrows(IllegalArgumentException.class, () -> new CharSummaryStatistics(-1, 'a', 'a', 0));
        assertThrows(IllegalArgumentException.class, () -> new CharSummaryStatistics(2, 'z', 'a', 1));
        assertThrows(IllegalArgumentException.class, () -> new CharSummaryStatistics(0, Character.MAX_VALUE, Character.MIN_VALUE, 1));
        assertEquals('a', new CharSummaryStatistics(1, 'a', 'a', 'a').getMin());

        assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(-1, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(0, BigDecimal.ONE, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(0, null, null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(1, null, BigDecimal.ONE, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(2, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN));
        assertEquals(0, new BigDecimalSummaryStatistics(0, null, null, null).getCount());
    }

    @Test
    public void testCombineEmptyAndBoundaryAndOverflow() {
        final ShortSummaryStatistics empty1 = new ShortSummaryStatistics();
        final ShortSummaryStatistics empty2 = new ShortSummaryStatistics();
        empty1.combine(empty2);
        assertEquals(0L, empty1.getCount());
        assertEquals(0L, empty1.getSum());
        assertEquals(Short.MAX_VALUE, empty1.getMin());
        assertEquals(Short.MIN_VALUE, empty1.getMax());
        assertEquals(0.0d, empty1.getAverage());

        final ShortSummaryStatistics nonEmpty = new ShortSummaryStatistics();
        nonEmpty.accept(Short.MIN_VALUE);
        nonEmpty.accept(Short.MAX_VALUE);
        nonEmpty.combine(new ShortSummaryStatistics());
        assertEquals(2L, nonEmpty.getCount());
        assertEquals(-1L, nonEmpty.getSum());
        assertEquals(Short.MIN_VALUE, nonEmpty.getMin());
        assertEquals(Short.MAX_VALUE, nonEmpty.getMax());
        assertEquals(-0.5d, nonEmpty.getAverage());

        final ShortSummaryStatistics intoEmpty = new ShortSummaryStatistics();
        intoEmpty.combine(nonEmpty);
        assertEquals(2L, intoEmpty.getCount());
        assertEquals(-1L, intoEmpty.getSum());
        assertEquals(Short.MIN_VALUE, intoEmpty.getMin());
        assertEquals(Short.MAX_VALUE, intoEmpty.getMax());

        // Self-combination snapshots totals safely
        intoEmpty.combine(intoEmpty);
        assertEquals(4L, intoEmpty.getCount());
        assertEquals(-2L, intoEmpty.getSum());
        assertEquals(Short.MIN_VALUE, intoEmpty.getMin());
        assertEquals(Short.MAX_VALUE, intoEmpty.getMax());

        assertThrows(IllegalArgumentException.class, () -> intoEmpty.combine(null));

        // Overflow leaves receiver unchanged
        final ShortSummaryStatistics maxCount = new ShortSummaryStatistics(Long.MAX_VALUE, (short) 1, (short) 2, 100L);
        assertThrows(ArithmeticException.class, () -> maxCount.accept((short) 0));
        assertEquals(Long.MAX_VALUE, maxCount.getCount());
        assertEquals((short) 1, maxCount.getMin());

        final ShortSummaryStatistics maxSum = new ShortSummaryStatistics(1L, (short) 1, (short) 10, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> maxSum.accept((short) 1));
        assertEquals(1L, maxSum.getCount());
        assertEquals(Long.MAX_VALUE, maxSum.getSum());

        assertThrows(ArithmeticException.class, () -> maxSum.combine(new ShortSummaryStatistics(1L, (short) 0, (short) 0, 1L)));
        assertEquals(1L, maxSum.getCount());
        assertEquals((short) 1, maxSum.getMin());
    }
}
