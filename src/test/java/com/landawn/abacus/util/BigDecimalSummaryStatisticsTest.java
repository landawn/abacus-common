package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class BigDecimalSummaryStatisticsTest extends TestBase {

    @Test
    public void testDefaultConstructor() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertEquals(0L, stats.getCount());
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());
        assertEquals(BigDecimal.ZERO, stats.getAverage());
    }

    @Test
    public void testConstructorWithValues() {
        BigDecimal min = new BigDecimal("10.00");
        BigDecimal max = new BigDecimal("30.00");
        BigDecimal sum = new BigDecimal("60.00");
        long count = 3L;

        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(count, min, max, sum);

        assertEquals(count, stats.getCount());
        assertEquals(min, stats.getMin());
        assertEquals(max, stats.getMax());
        assertEquals(sum, stats.getSum());
    }

    @Test
    public void testConstructorValidatesEmptyAndNonEmptyState() {
        Assertions.assertDoesNotThrow(() -> new BigDecimalSummaryStatistics(0, null, null, BigDecimal.ZERO));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(0, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new BigDecimalSummaryStatistics(1, null, null, BigDecimal.ZERO));
    }

    @Test
    public void testLargeNumbers() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        BigDecimal large1 = new BigDecimal("999999999999999999.99");
        BigDecimal large2 = new BigDecimal("888888888888888888.88");

        stats.accept(large1);
        stats.accept(large2);

        assertEquals(2L, stats.getCount());
        assertEquals(large2, stats.getMin());
        assertEquals(large1, stats.getMax());
    }

    @Test
    public void testPrecisionRetained() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("1.111111111111111"));
        stats.accept(new BigDecimal("2.222222222222222"));
        stats.accept(new BigDecimal("3.333333333333333"));

        BigDecimal sum = stats.getSum();
        assertNotNull(sum);
        assertTrue(sum.scale() > 0);
    }

    @Test
    public void testSameValues() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        BigDecimal value = new BigDecimal("42.00");

        stats.accept(value);
        stats.accept(value);
        stats.accept(value);

        assertEquals(3L, stats.getCount());
        assertEquals(value, stats.getMin());
        assertEquals(value, stats.getMax());
        assertEquals(value, stats.getAverage());
    }

    @Test
    public void testVerySmallNumbers() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("0.000001"));
        stats.accept(new BigDecimal("0.000002"));
        stats.accept(new BigDecimal("0.000003"));

        assertEquals(3L, stats.getCount());
        assertTrue(stats.getSum().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    public void testParameterizedConstructor() {
        BigDecimal min = new BigDecimal("10.00");
        BigDecimal max = new BigDecimal("30.00");
        BigDecimal sum = new BigDecimal("60.00");
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(3L, min, max, sum);

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(sum, stats.getSum());
        Assertions.assertEquals(min, stats.getMin());
        Assertions.assertEquals(max, stats.getMax());
        Assertions.assertEquals(new BigDecimal("20"), stats.getAverage().setScale(0));
    }

    @Test
    public void testAcceptSingleValue() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        BigDecimal value = new BigDecimal("25.50");

        stats.accept(value);

        assertEquals(1L, stats.getCount());
        assertEquals(value, stats.getSum());
        assertEquals(value, stats.getMin());
        assertEquals(value, stats.getMax());
        assertEquals(value, stats.getAverage());
    }

    @Test
    public void testAcceptNullDoesNotMutateCount() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();

        Assertions.assertThrows(IllegalArgumentException.class, () -> stats.accept(null));

        assertEquals(0L, stats.getCount());
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());
    }

    @Test
    public void testAcceptMultipleValues() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("30.00"));

        assertEquals(3L, stats.getCount());
        assertEquals(new BigDecimal("60.00"), stats.getSum());
        assertEquals(new BigDecimal("10.00"), stats.getMin());
        assertEquals(new BigDecimal("30.00"), stats.getMax());
    }

    @Test
    public void testAcceptUpdatesMin() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("30.00"));

        assertEquals(new BigDecimal("10.00"), stats.getMin());
    }

    @Test
    public void testAcceptUpdatesMax() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("30.00"));
        stats.accept(new BigDecimal("10.00"));

        assertEquals(new BigDecimal("30.00"), stats.getMax());
    }

    @Test
    public void testAcceptNegativeValues() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("-10.00"));
        stats.accept(new BigDecimal("-20.00"));
        stats.accept(new BigDecimal("-5.00"));

        assertEquals(3L, stats.getCount());
        assertEquals(new BigDecimal("-35.00"), stats.getSum());
        assertEquals(new BigDecimal("-20.00"), stats.getMin());
        assertEquals(new BigDecimal("-5.00"), stats.getMax());
    }

    @Test
    public void testAcceptMixedValues() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("-10.00"));
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("-5.00"));

        assertEquals(3L, stats.getCount());
        assertEquals(new BigDecimal("5.00"), stats.getSum());
        assertEquals(new BigDecimal("-10.00"), stats.getMin());
        assertEquals(new BigDecimal("20.00"), stats.getMax());
    }

    @Test
    public void testAcceptZero() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(BigDecimal.ZERO);

        assertEquals(1L, stats.getCount());
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertEquals(BigDecimal.ZERO, stats.getMin());
        assertEquals(BigDecimal.ZERO, stats.getMax());
        assertEquals(BigDecimal.ZERO, stats.getAverage());
    }

    @Test
    public void testAccept() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.50"));
        stats.accept(new BigDecimal("20.75"));
        stats.accept(new BigDecimal("15.25"));

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(new BigDecimal("46.50"), stats.getSum());
        Assertions.assertEquals(new BigDecimal("10.50"), stats.getMin());
        Assertions.assertEquals(new BigDecimal("20.75"), stats.getMax());
    }

    @Test
    public void testCombine() {
        BigDecimalSummaryStatistics stats1 = new BigDecimalSummaryStatistics();
        stats1.accept(new BigDecimal("10.00"));
        stats1.accept(new BigDecimal("20.00"));

        BigDecimalSummaryStatistics stats2 = new BigDecimalSummaryStatistics();
        stats2.accept(new BigDecimal("30.00"));
        stats2.accept(new BigDecimal("40.00"));

        stats1.combine(stats2);

        assertEquals(4L, stats1.getCount());
        assertEquals(new BigDecimal("100.00"), stats1.getSum());
        assertEquals(new BigDecimal("10.00"), stats1.getMin());
        assertEquals(new BigDecimal("40.00"), stats1.getMax());
    }

    @Test
    public void testCombineWithEmpty() {
        BigDecimalSummaryStatistics stats1 = new BigDecimalSummaryStatistics();
        stats1.accept(new BigDecimal("10.00"));

        BigDecimalSummaryStatistics stats2 = new BigDecimalSummaryStatistics();

        stats1.combine(stats2);

        assertEquals(1L, stats1.getCount());
        assertEquals(new BigDecimal("10.00"), stats1.getSum());
    }

    @Test
    public void testCombineEmptyWithNonEmpty() {
        BigDecimalSummaryStatistics stats1 = new BigDecimalSummaryStatistics();
        BigDecimalSummaryStatistics stats2 = new BigDecimalSummaryStatistics();
        stats2.accept(new BigDecimal("10.00"));

        stats1.combine(stats2);

        assertEquals(1L, stats1.getCount());
        assertEquals(new BigDecimal("10.00"), stats1.getSum());
        assertEquals(new BigDecimal("10.00"), stats1.getMin());
        assertEquals(new BigDecimal("10.00"), stats1.getMax());
    }

    @Test
    public void testCombineBothEmpty() {
        BigDecimalSummaryStatistics stats1 = new BigDecimalSummaryStatistics();
        BigDecimalSummaryStatistics stats2 = new BigDecimalSummaryStatistics();

        stats1.combine(stats2);

        assertEquals(0L, stats1.getCount());
        assertEquals(BigDecimal.ZERO, stats1.getSum());
        assertNull(stats1.getMin());
        assertNull(stats1.getMax());
    }

    @Test
    public void testGetMin() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("30.00"));
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("20.00"));

        assertEquals(new BigDecimal("10.00"), stats.getMin());
    }

    @Test
    public void testGetMinEmpty() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertNull(stats.getMin());
    }

    @Test
    public void testGetMax() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("30.00"));
        stats.accept(new BigDecimal("20.00"));

        assertEquals(new BigDecimal("30.00"), stats.getMax());
    }

    @Test
    public void testGetMaxEmpty() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertNull(stats.getMax());
    }

    @Test
    public void testGetCount() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertEquals(0L, stats.getCount());

        stats.accept(new BigDecimal("10.00"));
        assertEquals(1L, stats.getCount());

        stats.accept(new BigDecimal("20.00"));
        assertEquals(2L, stats.getCount());
    }

    @Test
    public void testGetSum() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertEquals(BigDecimal.ZERO, stats.getSum());

        stats.accept(new BigDecimal("10.00"));
        assertEquals(new BigDecimal("10.00"), stats.getSum());

        stats.accept(new BigDecimal("20.00"));
        assertEquals(new BigDecimal("30.00"), stats.getSum());
    }

    @Test
    public void testGetAverage() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("30.00"));

        BigDecimal average = stats.getAverage();
        assertEquals(0, new BigDecimal("20.00").compareTo(average));
    }

    @Test
    public void testGetAverageEmpty() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertEquals(BigDecimal.ZERO, stats.getAverage());
    }

    @Test
    public void testGetAverageSingleValue() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        BigDecimal value = new BigDecimal("42.50");
        stats.accept(value);

        assertEquals(0, value.compareTo(stats.getAverage()));
    }

    @Test
    public void testGetAveragePrecision() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("30.00"));

        BigDecimal average = stats.getAverage();
        assertNotNull(average);
        assertTrue(average.compareTo(new BigDecimal("19.99")) > 0);
        assertTrue(average.compareTo(new BigDecimal("20.01")) < 0);
    }

    @Test
    public void testToString() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(new BigDecimal("10.00"));
        stats.accept(new BigDecimal("20.00"));
        stats.accept(new BigDecimal("30.00"));

        String str = stats.toString();
        assertNotNull(str);
        assertTrue(str.contains("min="));
        assertTrue(str.contains("max="));
        assertTrue(str.contains("count="));
        assertTrue(str.contains("sum="));
        assertTrue(str.contains("average="));
    }

    @Test
    public void testToStringEmpty() {
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        String str = stats.toString();
        assertNotNull(str);
        assertTrue(str.contains("count=0"));
    }

    @Test
    public void testConstructorWithNullSumNormalizedToZero() {
        // Null sum passed to constructor should be normalized to ZERO so that
        // subsequent accept() calls do not fail with NullPointerException.
        BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(0L, null, null, null);
        assertEquals(0L, stats.getCount());
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());

        // Should not throw NPE - sum was normalized internally.
        stats.accept(new BigDecimal("5"));
        assertEquals(1L, stats.getCount());
        assertEquals(new BigDecimal("5"), stats.getSum());
        assertEquals(new BigDecimal("5"), stats.getMin());
        assertEquals(new BigDecimal("5"), stats.getMax());
    }

    @Test
    public void reviewFixes20260908_toStringRendersWithLocaleRootWhateverTheDefaultLocaleIs() throws Exception {
        final String expectedPlain = "{min=5.250000, max=25.750000, count=3, sum=46.500000, average=15.500000}";
        final String expectedGrouped = "{min=1,234,567.500000, max=1,234,567.500000, count=1, sum=1,234,567.500000, average=1,234,567.500000}";

        assertEquals(expectedPlain, renderOnAFreshThread(false));
        assertEquals(expectedGrouped, renderOnAFreshThread(true));

        final java.util.Locale prev = java.util.Locale.getDefault();

        try {
            for (final String tag : new String[] { "de-DE", "fr-FR", "hi-IN-u-nu-deva", "ar-EG-u-nu-arab" }) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag));
                assertEquals(expectedPlain, renderOnAFreshThread(false), tag);
                assertEquals(expectedGrouped, renderOnAFreshThread(true), tag);
            }
        } finally {
            java.util.Locale.setDefault(prev);
        }
    }

    /**
     * The formatter is held in a {@code ThreadLocal}, so it is built once per thread. Rendering on a brand-new
     * thread is what makes the assertion above see the default locale in force at that moment instead of the
     * one that happened to be in force when this thread first called {@code toString()}.
     */
    private static String renderOnAFreshThread(final boolean grouped) throws InterruptedException {
        final String[] out = new String[1];

        final Thread t = new Thread(() -> {
            final BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();

            if (grouped) {
                stats.accept(new BigDecimal("1234567.5"));
            } else {
                stats.accept(new BigDecimal("5.25"));
                stats.accept(new BigDecimal("25.75"));
                stats.accept(new BigDecimal("15.50"));
            }

            out[0] = stats.toString();
        });

        t.start();
        t.join();

        return out[0];
    }

    @Test
    public void testConstructorWithScaledZeroNormalizesSumToZero() {
        final BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(0L, null, null, new BigDecimal("0.00"));
        assertEquals(0L, stats.getCount());
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());

        stats.accept(new BigDecimal("5"));
        assertEquals(new BigDecimal("5"), stats.getSum());
    }

    // Pins the scale rule examples documented on the constructor, accept, combine, getSum and getAverage.
    @Test
    public void testDocumentedScaleRuleExamples() {
        final BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        assertEquals(BigDecimal.ZERO, stats.getSum());
        assertEquals(BigDecimal.ZERO, stats.getAverage());

        stats.accept(new BigDecimal("1E+3"));
        assertEquals(new BigDecimal("1E+3"), stats.getSum());
        assertEquals(-3, stats.getSum().scale());
        assertEquals(0, stats.getSum().compareTo(new BigDecimal("1000")));
        assertEquals(new BigDecimal("1E+3"), stats.getAverage());

        stats.accept(new BigDecimal("1E+3"));
        assertEquals(new BigDecimal("2E+3"), stats.getSum());

        final BigDecimalSummaryStatistics mixed = new BigDecimalSummaryStatistics();
        mixed.accept(new BigDecimal("1E+3"));
        mixed.accept(new BigDecimal("0.5"));
        assertEquals(new BigDecimal("1000.5"), mixed.getSum());

        final BigDecimalSummaryStatistics other = new BigDecimalSummaryStatistics();
        other.accept(new BigDecimal("1E+2"));
        final BigDecimalSummaryStatistics empty = new BigDecimalSummaryStatistics();
        empty.combine(other);
        assertEquals(new BigDecimal("1E+2"), empty.getSum());

        // A non-zero count keeps the given sum's scale; a zero count normalises it to BigDecimal.ZERO.
        final BigDecimalSummaryStatistics kept = new BigDecimalSummaryStatistics(1L, BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("1.00"));
        assertEquals(new BigDecimal("1.00"), kept.getSum());
        final BigDecimalSummaryStatistics scaledZero = new BigDecimalSummaryStatistics(0L, null, null, new BigDecimal("0.00"));
        scaledZero.accept(new BigDecimal("5"));
        assertEquals(new BigDecimal("5"), scaledZero.getSum());
    }

    @Test
    public void testNegativeScalePreservedOnSingleAcceptAndEmptyCombine() {
        final BigDecimal negScale = new BigDecimal("1E+2");
        final BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics();
        stats.accept(negScale);
        assertEquals(negScale, stats.getSum());
        assertEquals(negScale, stats.getMin());
        assertEquals(negScale, stats.getMax());

        stats.combine(new BigDecimalSummaryStatistics());
        assertEquals(negScale, stats.getSum());

        final BigDecimalSummaryStatistics intoEmpty = new BigDecimalSummaryStatistics();
        intoEmpty.combine(stats);
        assertEquals(1L, intoEmpty.getCount());
        assertEquals(negScale, intoEmpty.getSum());

        intoEmpty.combine(intoEmpty);
        assertEquals(2L, intoEmpty.getCount());
        assertEquals(new BigDecimal("2E+2"), intoEmpty.getSum());
    }

    @Test
    public void testAcceptAndCombineOverflowAndNullRejection() {
        final BigDecimalSummaryStatistics stats = new BigDecimalSummaryStatistics(Long.MAX_VALUE, new BigDecimal("10.00"), new BigDecimal("30.00"),
                new BigDecimal("60.00"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> stats.combine(null));
        Assertions.assertThrows(ArithmeticException.class, () -> stats.accept(new BigDecimal("5.00")));
        assertEquals(Long.MAX_VALUE, stats.getCount());
        assertEquals(new BigDecimal("60.00"), stats.getSum());
        assertEquals(new BigDecimal("10.00"), stats.getMin());
        assertEquals(new BigDecimal("30.00"), stats.getMax());

        final BigDecimalSummaryStatistics other = new BigDecimalSummaryStatistics(1L, new BigDecimal("1.00"), new BigDecimal("1.00"), new BigDecimal("1.00"));
        Assertions.assertThrows(ArithmeticException.class, () -> stats.combine(other));
        assertEquals(Long.MAX_VALUE, stats.getCount());
        assertEquals(new BigDecimal("60.00"), stats.getSum());
    }

}
