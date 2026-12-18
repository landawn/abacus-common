package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class FloatSummaryStatisticsTest extends TestBase {

    @Test
    public void testVerySmallNumbers() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(0.0001f);
        stats.accept(0.0002f);
        stats.accept(0.0003f);

        assertEquals(3L, stats.getCount());
        assertTrue(stats.getSum() > 0);
    }

    @Test
    public void testDefaultConstructor() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        assertEquals(0L, stats.getCount());
        assertEquals(0.0, stats.getSum());
        assertEquals(Float.POSITIVE_INFINITY, stats.getMin());
        assertEquals(Float.NEGATIVE_INFINITY, stats.getMax());
        assertEquals(0.0, stats.getAverage());
    }

    @Test
    public void testConstructorWithValues() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics(3, 1.0f, 10.0f, 15.0);
        assertEquals(3L, stats.getCount());
        assertEquals(1.0f, stats.getMin());
        assertEquals(10.0f, stats.getMax());
        assertEquals(15.0, stats.getSum(), 0.0001);
    }

    @Test
    public void testConstructorValidatesEmptyState() {
        Assertions.assertDoesNotThrow(() -> new FloatSummaryStatistics(0, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(0, 0.0f, 0.0f, 1.0));
    }

    @Test
    public void testConstructorRejectsInconsistentNaNState() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(1, 1.0f, Float.NaN, 1.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(1, Float.NaN, 1.0f, 1.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(1, Float.NaN, Float.NaN, 1.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(1, 1.0f, 1.0f, Double.NaN));
        Assertions.assertDoesNotThrow(() -> new FloatSummaryStatistics(1, Float.NaN, Float.NaN, Float.NaN));
    }

    @Test
    public void testConstructorRequiresSumToAgreeWithInfiniteExtrema() {
        final float negative = Float.NEGATIVE_INFINITY;
        final float positive = Float.POSITIVE_INFINITY;

        for (final double impossible : new double[] { 0, positive, negative }) {
            assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(2, negative, positive, impossible));
        }

        for (final float infinity : new float[] { negative, positive }) {
            final float min = Math.min(infinity, 1f);
            final float max = Math.max(infinity, 1f);
            assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(2, min, max, 1));
            assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(2, min, max, -infinity));
            assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(2, -Float.MAX_VALUE, Float.MAX_VALUE, infinity));

            final FloatSummaryStatistics restored = new FloatSummaryStatistics(2, min, max, infinity);
            assertEquals((double) infinity, restored.getAverage());
            restored.accept(-infinity);
            assertTrue(Double.isNaN(restored.getSum()));
        }
    }

    @Test
    public void testConstructorAcceptsNaNSumFromOppositeInfinities() {
        // accept() itself produces min=-Infinity, max=+Infinity, sum=NaN, so the constructor must be
        // able to reconstruct that state; rejecting it made the accumulated value unrepresentable.
        final FloatSummaryStatistics accumulated = new FloatSummaryStatistics();
        accumulated.accept(Float.NEGATIVE_INFINITY);
        accumulated.accept(Float.POSITIVE_INFINITY);

        assertEquals(Float.NEGATIVE_INFINITY, accumulated.getMin());
        assertEquals(Float.POSITIVE_INFINITY, accumulated.getMax());
        assertTrue(Double.isNaN(accumulated.getSum()));

        final FloatSummaryStatistics roundTripped = Assertions
                .assertDoesNotThrow(() -> new FloatSummaryStatistics(accumulated.getCount(), accumulated.getMin(), accumulated.getMax(), accumulated.getSum()));

        assertEquals(2, roundTripped.getCount());
        assertTrue(Double.isNaN(roundTripped.getSum()));

        // A NaN sum is still rejected when the min/max pair cannot have produced it.
        Assertions.assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(2, Float.NEGATIVE_INFINITY, 1.0f, Double.NaN));
    }

    @Test
    public void testZeroValue() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(0.0f);

        assertEquals(1L, stats.getCount());
        assertEquals(0.0, stats.getSum());
        assertEquals(0.0f, stats.getMin());
        assertEquals(0.0f, stats.getMax());
    }

    @Test
    public void testAcceptSingleValue() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(5.5f);

        assertEquals(1L, stats.getCount());
        assertEquals(5.5, stats.getSum(), 0.0001);
        assertEquals(5.5f, stats.getMin());
        assertEquals(5.5f, stats.getMax());
        assertEquals(5.5, stats.getAverage(), 0.0001);
    }

    @Test
    public void testAcceptMultipleValues() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(1.0f);
        stats.accept(2.0f);
        stats.accept(3.0f);

        assertEquals(3L, stats.getCount());
        assertEquals(6.0, stats.getSum(), 0.0001);
        assertEquals(1.0f, stats.getMin());
        assertEquals(3.0f, stats.getMax());
        assertEquals(2.0, stats.getAverage(), 0.0001);
    }

    @Test
    public void testAcceptNegativeValues() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(-1.0f);
        stats.accept(-2.0f);
        stats.accept(-3.0f);

        assertEquals(3L, stats.getCount());
        assertEquals(-6.0, stats.getSum(), 0.0001);
        assertEquals(-3.0f, stats.getMin());
        assertEquals(-1.0f, stats.getMax());
    }

    @Test
    public void testAccept() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();

        stats.accept(1.0f);
        stats.accept(2.0f);
        stats.accept(3.0f);

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(6.0, stats.getSum(), 0.0001);
        Assertions.assertEquals(1.0f, stats.getMin());
        Assertions.assertEquals(3.0f, stats.getMax());
        Assertions.assertEquals(2.0, stats.getAverage(), 0.0001);
    }

    @Test
    public void testCombine() {
        FloatSummaryStatistics stats1 = new FloatSummaryStatistics();
        stats1.accept(1.0f);
        stats1.accept(2.0f);

        FloatSummaryStatistics stats2 = new FloatSummaryStatistics();
        stats2.accept(3.0f);
        stats2.accept(4.0f);

        stats1.combine(stats2);

        assertEquals(4L, stats1.getCount());
        assertEquals(10.0, stats1.getSum(), 0.0001);
        assertEquals(1.0f, stats1.getMin());
        assertEquals(4.0f, stats1.getMax());
    }

    @Test
    public void testGetMin() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(5.0f);
        stats.accept(2.0f);
        stats.accept(8.0f);

        assertEquals(2.0f, stats.getMin());
    }

    @Test
    public void testGetMax() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(5.0f);
        stats.accept(2.0f);
        stats.accept(8.0f);

        assertEquals(8.0f, stats.getMax());
    }

    @Test
    public void testGetCount() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        Assertions.assertEquals(0, stats.getCount());

        stats.accept(1.0f);
        Assertions.assertEquals(1, stats.getCount());

        stats.accept(2.0f);
        Assertions.assertEquals(2, stats.getCount());
    }

    @Test
    public void testGetSum() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        Assertions.assertEquals(0.0, stats.getSum());

        stats.accept(1.1f);
        stats.accept(2.2f);
        stats.accept(3.3f);

        Assertions.assertEquals(6.6, stats.getSum(), 0.0001);
    }

    @Test
    public void testGetAverage() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(2.0f);
        stats.accept(4.0f);
        stats.accept(6.0f);

        assertEquals(4.0, stats.getAverage(), 0.0001);
    }

    @Test
    public void testGetAverageEmpty() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        assertEquals(0.0, stats.getAverage());
    }

    @Test
    public void testToString() {
        FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(1.0f);
        stats.accept(2.0f);

        String str = stats.toString();
        assertNotNull(str);
        assertTrue(str.contains("min="));
        assertTrue(str.contains("max="));
        assertTrue(str.contains("count="));
        assertTrue(str.contains("sum="));
        assertTrue(str.contains("average="));
        assertEquals("{min=1.000000, max=2.000000, count=2, sum=3.000000, average=1.500000}", str);
    }

    // FINDING 27: FloatSummaryStatistics was the only member of the family pinned to Locale.ROOT; the guarantee was
    // neither documented nor tested, and Byte/Char/Short still used the default locale. All four now render the same
    // text on every machine, and each toString() javadoc says so.
    @Test
    public void reviewFixes20260908_theWholeFamilyRendersWithLocaleRootWhateverTheDefaultLocaleIs() {
        final FloatSummaryStatistics floatStats = new FloatSummaryStatistics();
        floatStats.accept(1.0f);
        floatStats.accept(2.0f);

        final ByteSummaryStatistics byteStats = new ByteSummaryStatistics();
        byteStats.accept((byte) 10);
        byteStats.accept((byte) 20);

        final CharSummaryStatistics charStats = new CharSummaryStatistics();
        charStats.accept('A');
        charStats.accept('B');

        final ShortSummaryStatistics shortStats = new ShortSummaryStatistics();
        shortStats.accept((short) 10);
        shortStats.accept((short) 20);

        final java.util.Locale prev = java.util.Locale.getDefault();

        try {
            for (final String tag : new String[] { "und", "de-DE", "fr-FR", "hi-IN-u-nu-deva", "ar-EG-u-nu-arab" }) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag));

                assertEquals("{min=1.000000, max=2.000000, count=2, sum=3.000000, average=1.500000}", floatStats.toString(), tag);
                assertEquals("{min=10, max=20, count=2, sum=30, average=15.000000}", byteStats.toString(), tag);
                assertEquals("{min=A, max=B, count=2, sum=131, average=65.500000}", charStats.toString(), tag);
                assertEquals("{min=10, max=20, count=2, sum=30, average=15.000000}", shortStats.toString(), tag);
            }
        } finally {
            java.util.Locale.setDefault(prev);
        }
    }

    @Test
    public void testFloatSummaryStatisticsNegativeCount() {
        assertThrows(IllegalArgumentException.class, () -> new FloatSummaryStatistics(-1, 0f, 0f, 0d));
    }

    @Test
    public void testSignedZeroMinAndMax() {
        final FloatSummaryStatistics posThenNeg = new FloatSummaryStatistics();
        posThenNeg.accept(0.0f);
        posThenNeg.accept(-0.0f);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(posThenNeg.getMin()));
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(posThenNeg.getMax()));

        final FloatSummaryStatistics negThenPos = new FloatSummaryStatistics();
        negThenPos.accept(-0.0f);
        negThenPos.accept(0.0f);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(negThenPos.getMin()));
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(negThenPos.getMax()));

        final FloatSummaryStatistics onlyNeg = new FloatSummaryStatistics();
        onlyNeg.accept(-0.0f);
        final FloatSummaryStatistics onlyPos = new FloatSummaryStatistics();
        onlyPos.accept(0.0f);
        onlyPos.combine(onlyNeg);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(onlyPos.getMin()));
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(onlyPos.getMax()));
    }

    @Test
    public void testNaNPropagationAndCombineEdgeCases() {
        final FloatSummaryStatistics stats = new FloatSummaryStatistics();
        stats.accept(1.5f);
        stats.accept(Float.NaN);
        stats.accept(3.5f);
        assertEquals(3L, stats.getCount());
        assertTrue(Float.isNaN(stats.getMin()));
        assertTrue(Float.isNaN(stats.getMax()));
        assertTrue(Double.isNaN(stats.getSum()));
        assertTrue(Double.isNaN(stats.getAverage()));

        final FloatSummaryStatistics selfStats = new FloatSummaryStatistics();
        selfStats.accept(2.0f);
        selfStats.accept(4.0f);
        selfStats.combine(new FloatSummaryStatistics());
        assertEquals(2L, selfStats.getCount());
        assertEquals(2.0f, selfStats.getMin());
        assertEquals(4.0f, selfStats.getMax());

        selfStats.combine(selfStats);
        assertEquals(4L, selfStats.getCount());
        assertEquals(12.0, selfStats.getSum(), 0.0001);
        assertEquals(2.0f, selfStats.getMin());
        assertEquals(4.0f, selfStats.getMax());

        assertThrows(IllegalArgumentException.class, () -> selfStats.combine(null));
    }

    @Test
    public void testCountOverflowLeavesInstanceUnchanged() {
        final FloatSummaryStatistics atMax = new FloatSummaryStatistics(Long.MAX_VALUE, 1.0f, 2.0f, 3.0);

        assertThrows(ArithmeticException.class, () -> atMax.accept(10.0f));
        assertEquals(Long.MAX_VALUE, atMax.getCount());
        assertEquals(1.0f, atMax.getMin());
        assertEquals(2.0f, atMax.getMax());
        assertEquals(3.0, atMax.getSum());

        final FloatSummaryStatistics oneMore = new FloatSummaryStatistics();
        oneMore.accept(10.0f);
        assertThrows(ArithmeticException.class, () -> atMax.combine(oneMore));
        assertEquals(Long.MAX_VALUE, atMax.getCount());
        assertEquals(1.0f, atMax.getMin());
        assertEquals(2.0f, atMax.getMax());
        assertEquals(3.0, atMax.getSum());

        atMax.combine(new FloatSummaryStatistics());
        assertEquals(Long.MAX_VALUE, atMax.getCount());
    }
}
