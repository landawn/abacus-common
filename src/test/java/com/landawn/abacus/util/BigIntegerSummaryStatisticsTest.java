package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class BigIntegerSummaryStatisticsTest extends TestBase {

    @Test
    public void testDefaultConstructor() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertEquals(0L, stats.getCount());
        assertEquals(BigInteger.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());
        assertEquals(BigDecimal.ZERO, stats.getAverage());
    }

    @Test
    public void testConstructorWithValues() {
        BigInteger min = new BigInteger("10");
        BigInteger max = new BigInteger("30");
        BigInteger sum = new BigInteger("60");
        long count = 3L;

        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics(count, min, max, sum);

        assertEquals(count, stats.getCount());
        assertEquals(min, stats.getMin());
        assertEquals(max, stats.getMax());
        assertEquals(sum, stats.getSum());
    }

    @Test
    public void testConstructorValidatesEmptyAndNonEmptyState() {
        Assertions.assertDoesNotThrow(() -> new BigIntegerSummaryStatistics(0, null, null, BigInteger.ZERO));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(0, BigInteger.ONE, BigInteger.ONE, BigInteger.ONE));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(1, null, null, BigInteger.ZERO));
    }

    @Test
    public void testLargeNumbers() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        BigInteger large1 = new BigInteger("999999999999999999999999");
        BigInteger large2 = new BigInteger("888888888888888888888888");

        stats.accept(large1);
        stats.accept(large2);

        assertEquals(2L, stats.getCount());
        assertEquals(large2, stats.getMin());
        assertEquals(large1, stats.getMax());
    }

    @Test
    public void testParameterizedConstructor() {
        BigInteger min = new BigInteger("10");
        BigInteger max = new BigInteger("30");
        BigInteger sum = new BigInteger("60");
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics(3L, min, max, sum);

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(sum, stats.getSum());
        Assertions.assertEquals(min, stats.getMin());
        Assertions.assertEquals(max, stats.getMax());
        Assertions.assertEquals(0, new BigDecimal("20").compareTo(stats.getAverage().setScale(0)));
    }

    @Test
    public void testAcceptSingleValue() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        BigInteger value = new BigInteger("25");

        stats.accept(value);

        assertEquals(1L, stats.getCount());
        assertEquals(value, stats.getSum());
        assertEquals(value, stats.getMin());
        assertEquals(value, stats.getMax());
    }

    @Test
    public void testAcceptNullDoesNotMutateCount() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();

        Assertions.assertThrows(IllegalArgumentException.class, () -> stats.accept(null));

        assertEquals(0L, stats.getCount());
        assertEquals(BigInteger.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());
    }

    @Test
    public void testAcceptMultipleValues() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("20"));
        stats.accept(new BigInteger("30"));

        assertEquals(3L, stats.getCount());
        assertEquals(new BigInteger("60"), stats.getSum());
        assertEquals(new BigInteger("10"), stats.getMin());
        assertEquals(new BigInteger("30"), stats.getMax());
    }

    @Test
    public void testAcceptNegativeValues() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("-10"));
        stats.accept(new BigInteger("-20"));
        stats.accept(new BigInteger("-5"));

        assertEquals(3L, stats.getCount());
        assertEquals(new BigInteger("-35"), stats.getSum());
        assertEquals(new BigInteger("-20"), stats.getMin());
        assertEquals(new BigInteger("-5"), stats.getMax());
    }

    @Test
    public void testAccept() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("100"));
        stats.accept(new BigInteger("200"));
        stats.accept(new BigInteger("300"));

        Assertions.assertEquals(3, stats.getCount());
        Assertions.assertEquals(new BigInteger("600"), stats.getSum());
        Assertions.assertEquals(new BigInteger("100"), stats.getMin());
        Assertions.assertEquals(new BigInteger("300"), stats.getMax());
    }

    @Test
    public void testCombine() {
        BigIntegerSummaryStatistics stats1 = new BigIntegerSummaryStatistics();
        stats1.accept(new BigInteger("10"));
        stats1.accept(new BigInteger("20"));

        BigIntegerSummaryStatistics stats2 = new BigIntegerSummaryStatistics();
        stats2.accept(new BigInteger("30"));
        stats2.accept(new BigInteger("40"));

        stats1.combine(stats2);

        assertEquals(4L, stats1.getCount());
        assertEquals(new BigInteger("100"), stats1.getSum());
        assertEquals(new BigInteger("10"), stats1.getMin());
        assertEquals(new BigInteger("40"), stats1.getMax());
    }

    @Test
    public void testGetMin() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("30"));
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("20"));

        assertEquals(new BigInteger("10"), stats.getMin());
    }

    @Test
    public void testGetMin_empty() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertNull(stats.getMin());
    }

    @Test
    public void testGetMax() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("30"));
        stats.accept(new BigInteger("20"));

        assertEquals(new BigInteger("30"), stats.getMax());
    }

    @Test
    public void testGetMax_empty() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertNull(stats.getMax());
    }

    @Test
    public void testGetCount() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertEquals(0L, stats.getCount());

        stats.accept(new BigInteger("10"));
        assertEquals(1L, stats.getCount());

        stats.accept(new BigInteger("20"));
        assertEquals(2L, stats.getCount());
    }

    @Test
    public void testGetSum() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertEquals(BigInteger.ZERO, stats.getSum());

        stats.accept(new BigInteger("10"));
        assertEquals(new BigInteger("10"), stats.getSum());

        stats.accept(new BigInteger("20"));
        assertEquals(new BigInteger("30"), stats.getSum());
    }

    @Test
    public void testGetAverage() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("20"));
        stats.accept(new BigInteger("30"));

        BigDecimal average = stats.getAverage();
        assertEquals(0, new BigDecimal("20").compareTo(average));
    }

    @Test
    public void testGetAverageEmpty() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        assertEquals(BigDecimal.ZERO, stats.getAverage());
    }

    @Test
    public void testToString() {
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("20"));

        String str = stats.toString();
        assertNotNull(str);
        assertTrue(str.contains("min="));
        assertTrue(str.contains("max="));
        assertTrue(str.contains("count="));
        assertTrue(str.contains("sum="));
        assertTrue(str.contains("average="));
    }

    @Test
    public void testConstructorWithNullSumNormalizedToZero() {
        // Null sum passed to constructor should be normalized to ZERO so that
        // subsequent accept() calls do not fail with NullPointerException.
        BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics(0L, null, null, null);
        assertEquals(0L, stats.getCount());
        assertEquals(BigInteger.ZERO, stats.getSum());
        assertNull(stats.getMin());
        assertNull(stats.getMax());

        // Should not throw NPE - sum was normalized internally.
        stats.accept(new BigInteger("7"));
        assertEquals(1L, stats.getCount());
        assertEquals(new BigInteger("7"), stats.getSum());
        assertEquals(new BigInteger("7"), stats.getMin());
        assertEquals(new BigInteger("7"), stats.getMax());
    }

    @Test
    public void reviewFixes20260908_toStringRendersWithLocaleRootWhateverTheDefaultLocaleIs() {
        final BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics();
        stats.accept(new BigInteger("10"));
        stats.accept(new BigInteger("20"));
        stats.accept(new BigInteger("30"));

        // The %d conversion for `count` is the locale-sensitive one: under a locale whose numbering system is
        // not latn it used to be rendered in Devanagari / Arabic-Indic digits.
        final String expected = "{min=10, max=30, count=3, sum=60, average=20}";
        assertEquals(expected, stats.toString());

        final java.util.Locale prev = java.util.Locale.getDefault();

        try {
            for (final String tag : new String[] { "de-DE", "fr-FR", "hi-IN-u-nu-deva", "ar-EG-u-nu-arab" }) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag));
                assertEquals(expected, stats.toString(), tag);
            }
        } finally {
            java.util.Locale.setDefault(prev);
        }
    }

    @Test
    public void testAcceptAndCombineLeaveInstanceUnchangedWhenCountWouldOverflow() {
        // Both ArithmeticException sources documented on accept(..) and combine(..) - the count overflow and a
        // sum BigInteger cannot represent - promise "this instance is unchanged". Only the count half is
        // reachable in a test: the sum half needs a magnitude of roughly 2^31 bits (hundreds of MB), so it
        // would surface as OutOfMemoryError first. Both halves are exception-safe by the same shape - accept()
        // and combine() compute newCount/newSum into locals before publishing any field - so pinning the
        // reachable branch on BOTH methods is the strongest guard available.
        final BigIntegerSummaryStatistics stats = new BigIntegerSummaryStatistics(Long.MAX_VALUE, new BigInteger("10"), new BigInteger("30"),
                new BigInteger("60"));

        Assertions.assertThrows(ArithmeticException.class, () -> stats.accept(new BigInteger("7")));

        assertEquals(Long.MAX_VALUE, stats.getCount());
        assertEquals(new BigInteger("60"), stats.getSum());
        assertEquals(new BigInteger("10"), stats.getMin());
        assertEquals(new BigInteger("30"), stats.getMax());

        final BigIntegerSummaryStatistics other = new BigIntegerSummaryStatistics(2L, new BigInteger("1"), new BigInteger("2"), new BigInteger("3"));
        Assertions.assertThrows(ArithmeticException.class, () -> stats.combine(other));

        assertEquals(Long.MAX_VALUE, stats.getCount());
        assertEquals(new BigInteger("60"), stats.getSum());
    }

    @Test
    public void testInvalidStates() {
        assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(-1, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(0, null, BigInteger.ONE, null));
        assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(0, null, null, BigInteger.ONE));
        assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(1, BigInteger.ONE, null, BigInteger.ONE));
        assertThrows(IllegalArgumentException.class, () -> new BigIntegerSummaryStatistics(2, BigInteger.TEN, BigInteger.ONE, BigInteger.TEN));
    }

    @Test
    public void testCombineEdgeCasesAndSelfCombine() {
        final BigIntegerSummaryStatistics empty1 = new BigIntegerSummaryStatistics();
        final BigIntegerSummaryStatistics empty2 = new BigIntegerSummaryStatistics();
        assertThrows(IllegalArgumentException.class, () -> empty1.combine(null));

        empty1.combine(empty2);
        assertEquals(0L, empty1.getCount());
        assertEquals(BigInteger.ZERO, empty1.getSum());
        assertNull(empty1.getMin());
        assertNull(empty1.getMax());

        final BigIntegerSummaryStatistics nonEmpty = new BigIntegerSummaryStatistics();
        nonEmpty.accept(new BigInteger("15"));
        empty1.combine(nonEmpty);
        assertEquals(1L, empty1.getCount());
        assertEquals(new BigInteger("15"), empty1.getSum());
        assertEquals(new BigInteger("15"), empty1.getMin());
        assertEquals(new BigInteger("15"), empty1.getMax());

        empty1.combine(empty2);
        assertEquals(1L, empty1.getCount());
        assertEquals(new BigInteger("15"), empty1.getSum());

        empty1.combine(empty1);
        assertEquals(2L, empty1.getCount());
        assertEquals(new BigInteger("30"), empty1.getSum());
        assertEquals(new BigInteger("15"), empty1.getMin());
        assertEquals(new BigInteger("15"), empty1.getMax());
    }

    @Test
    public void testToStringEmptyState() {
        final BigIntegerSummaryStatistics empty = new BigIntegerSummaryStatistics();
        assertEquals("{min=null, max=null, count=0, sum=0, average=0}", empty.toString());
    }
}
