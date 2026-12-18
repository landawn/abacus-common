package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class CommonUtilPerformanceRegressionTest extends TestBase {

    @Test
    void arrayAccessPreservesWideningAndReflectionFailures() {
        final int[] ints = { 0, 1 };
        Array.setInt(ints, 1, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, Array.getInt(ints, 1));
        assertEquals((double) Integer.MAX_VALUE, Array.getDouble(ints, 1));
        Array.setByte(ints, 0, (byte) -7);
        assertEquals(-7, ints[0]);
        assertThrows(IllegalArgumentException.class, () -> Array.setLong(ints, 1, 0L));
        assertThrows(IllegalArgumentException.class, () -> Array.getShort(ints, 1));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.getInt(ints, -1));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.setInt(ints, 2, 1));

        final Object[] references = new Number[1];
        final BigInteger value = BigInteger.TEN;
        Array.set(references, 0, value);
        assertSame(value, Array.get(references, 0));
        assertThrows(IllegalArgumentException.class, () -> Array.set(references, 0, "10"));
        assertSame(value, references[0]);
        Array.set(references, 0, null);
        assertNull(Array.get(references, 0));
    }

    @Test
    void extractedDoublesMatchTheJdkBitForBit() {
        for (final String token : List.of("0", "-0", "-.0", "+.25", "-.5", "7.", "001.500", "0.000000000000001", "9007199254740992", "9007199254740993",
                "12345678901234567", "123456789012345678", "+1e22", "3.14e-20", "-7.3E+23", "3e-23", "-0e-01", ".5e+00002", "1e309", "-1e-500")) {
            final String input = "value=" + token + " units";
            final long expected = Double.doubleToRawLongBits(Double.parseDouble(token));
            assertEquals(expected, Double.doubleToRawLongBits(Numbers.extractFirstDoubleOrElse(input, 77, true)), token);
            assertEquals(expected, Double.doubleToRawLongBits(Numbers.extractFirstDouble(input, true).get()), token);
        }
        assertEquals(1.25, Numbers.extractFirstDoubleOrElse("x=1.25e10", -1));
        assertEquals(1.25, Numbers.extractFirstDoubleOrElse("x=1.25e-", -1, true));
    }

    @Test
    void integralRoundingAndSignedDivisionKeepTheirBoundaryRules() {
        for (final RoundingMode mode : RoundingMode.values()) {
            for (final double value : new double[] { -0.0d, 42d, -15d, 0x1p53, 1e100, Double.MAX_VALUE }) {
                assertEquals(value, Numbers.round(value, 0, mode));
                assertEquals((float) value, Numbers.round((float) value, 1, mode));
            }
            for (final long p : new long[] { Long.MIN_VALUE, -19_885, 19_885, Long.MAX_VALUE }) {
                for (final long q : new long[] { -10, -1, 1, 10, Long.MIN_VALUE }) {
                    final BigInteger dividend = BigInteger.valueOf(p);
                    final BigInteger divisor = BigInteger.valueOf(q);
                    if (mode == RoundingMode.UNNECESSARY && p % q != 0) {
                        final ArithmeticException error = assertThrows(ArithmeticException.class, () -> Numbers.divide(dividend, divisor, mode));
                        assertTrue(error.getCause() instanceof ArithmeticException);
                    } else {
                        final BigInteger expected = BigDecimal.valueOf(p).divide(BigDecimal.valueOf(q), 0, mode).toBigIntegerExact();
                        assertEquals(expected, Numbers.divide(dividend, divisor, mode));
                    }
                }
            }
        }
        assertEquals(-20d, Numbers.round(-15d, -1, RoundingMode.HALF_UP));
        assertThrows(ArithmeticException.class, () -> Numbers.round(15f, -1, RoundingMode.UNNECESSARY));
        assertThrows(IllegalArgumentException.class, () -> Numbers.round(42d, 0, null));
    }

    @Test
    void headAndTailCopiesAreIndependentAcrossBlockBoundaries() {
        final Integer[] data = Array.box(Array.range(0, 20_003));
        data[4] = null;
        for (final List<Integer> source : List.of(new ArrayList<>(Arrays.asList(data)), new LinkedList<>(Arrays.asList(data)), Arrays.asList(data))) {
            for (final int n : new int[] { 1, 4095, 4096, 4097, 17_001, data.length, Integer.MAX_VALUE }) {
                final int length = Math.min(n, data.length);
                final List<Integer> head = N.firstElements(source, n);
                final List<Integer> tail = N.lastElements(source, n);
                assertEquals(source.subList(0, length), head);
                assertEquals(source.subList(data.length - length, data.length), tail);
                head.set(0, -1);
                tail.clear();
                assertEquals(0, source.getFirst());
                assertEquals(data.length, source.size());
            }
        }
    }

    @Test
    void linkedListLastIndexStartsAtTheRequestedPosition() {
        final LinkedList<Integer> values = new LinkedList<>(Arrays.asList(1, null, 1, 3, 1, null));
        assertEquals(-1, N.lastIndexOf(values, 1, -1));
        assertEquals(0, N.lastIndexOf(values, 1, 0));
        assertEquals(1, N.lastIndexOf(values, null, 3));
        assertEquals(2, N.lastIndexOf(values, 1, 3));
        assertEquals(4, N.lastIndexOf(values, 1, Integer.MAX_VALUE));
        assertEquals(5, N.lastIndexOf(values, null));
    }

    @Test
    void repeatedValuesPreserveReferencesNullsAndDecimalWidening() {
        final Object element = new Object();
        final List<Object> copies = Collections.nCopies(500, element);
        for (final List<Object> result : List.of(N.repeatElements(copies, 2), N.cycle(copies, 2), N.repeatElementsToSize(copies, 1000),
                N.cycleToSize(copies, 1000))) {
            assertEquals(Collections.nCopies(1000, element), result);
            assertSame(element, result.removeLast());
            result.clear();
            assertEquals(500, copies.size());
        }
        assertEquals(Collections.nCopies(37, null), N.cycleToSize(Collections.nCopies(12, null), 37));
        assertThrows(IllegalArgumentException.class, () -> N.repeatElements(copies, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> N.cycleToSize(copies, Integer.MAX_VALUE));
        assertArrayEquals(new double[] { 1.21, 1.21, 1.21 }, N.toDoubleArray(Collections.nCopies(20, 1.21f), 8, 11));
        assertArrayEquals(new double[] { -0d, -0d }, N.toDoubleArray(Collections.nCopies(2, -0f)));
    }

    @Test
    void frequencyCountersRespectSignedAndUnsignedWindowBoundaries() {
        final char[] chars = new char[4096];
        final short[] shorts = new short[chars.length];
        final Object[] objects = new Object[9000];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) (i % 128 - 64);
            shorts[i] = (short) (Short.MIN_VALUE + i % 128 - 64);
        }
        Arrays.setAll(objects, i -> i % 9 == 0 ? null : i % 11);
        final char[] charsReversed = chars.clone();
        final short[] shortsReversed = shorts.clone();
        final Object[] objectsReversed = objects.clone();
        N.reverse(charsReversed);
        N.reverse(shortsReversed);
        N.reverse(objectsReversed);
        assertTrue(N.containsSameElements(chars, charsReversed));
        assertTrue(N.containsSameElements(shorts, shortsReversed));
        assertTrue(N.containsSameElements(objects, objectsReversed));
        charsReversed[200] += 512;
        shortsReversed[200] += 512;
        objectsReversed[200] = 1234;
        assertFalse(N.containsSameElements(chars, charsReversed));
        assertFalse(N.containsSameElements(shorts, shortsReversed));
        assertFalse(N.containsSameElements(objects, objectsReversed));
    }

    public record NamedRow(int id, String name) {
    }

    public record CountedRow(int id, int count) {
    }

    @Test
    void alternatingBeanRowsClearMissingProperties() {
        final Dataset data = N.newDataset(List.of("id", "name", "count"),
                List.of(new NamedRow(1, "first"), new CountedRow(2, 10), new NamedRow(3, "last"), new NamedRow(4, "again")));
        assertEquals(List.of(1, 2, 3, 4), data.getColumn("id"));
        assertEquals(Arrays.asList("first", null, "last", "again"), data.getColumn("name"));
        assertEquals(Arrays.asList(null, 10, null, null), data.getColumn("count"));
    }
}
