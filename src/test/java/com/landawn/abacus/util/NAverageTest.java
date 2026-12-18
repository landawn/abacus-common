package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedList;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.stream.Stream;

public class NAverageTest extends NTestSupport {

    @Test
    public void bigNumberMappersReceiveNullInputsAndSkipOnlyNullResults() {
        final var values = Arrays.asList(1, null, 2, 3);
        final var seen = new ArrayList<Integer>();
        assertEquals(new BigDecimal("3"), N.averageBigInteger(values, value -> {
            seen.add(value);
            return value == null ? BigInteger.valueOf(5) : value == 2 ? null : BigInteger.valueOf(value);
        }));
        assertEquals(values, seen);
        seen.clear();
        assertEquals(new BigDecimal("3"), N.averageBigDecimal(values, value -> {
            seen.add(value);
            return value == null ? BigDecimal.valueOf(5) : value == 2 ? null : BigDecimal.valueOf(value);
        }));
        assertEquals(values, seen);

        assertEquals(BigDecimal.ZERO, N.averageBigInteger(values, value -> null));
        assertEquals(BigDecimal.ZERO, N.averageBigDecimal(values, value -> null));
        assertEquals(new BigDecimal("1.5"), N.averageBigInteger(Arrays.asList(BigInteger.ONE, null, BigInteger.TWO)));
        assertEquals(new BigDecimal("1.5"), N.averageBigDecimal(Arrays.asList(BigDecimal.ONE, null, BigDecimal.valueOf(2))));
    }

    @Test
    public void longMeansRoundOnlyTheQuotientEvenWhenTheTotalFits() throws Exception {
        // The total lies exactly halfway between doubles. Its quotient by three is exactly representable.
        for (final long sign : new long[] { 1, -1 }) {
            final long total = sign * ((1L << 54) + 2);
            final double mean = total / 3;
            final Long[] values = { total, 0L, 0L };
            final var list = Arrays.asList(values);
            final var queue = new LinkedList<>(list);

            assertEquals(mean, N.average(total, 0L, 0L));
            assertEquals(mean, N.average(new long[] { 1, total, 0, 0, 1 }, 1, 4));
            assertEquals(mean, Numbers.mean(total, 0L, 0L));
            assertEquals(mean, N.averageLong(values));
            assertEquals(mean, N.averageLong(list, 0, 3, Long::longValue));
            assertEquals(mean, N.averageLong(queue));
            assertEquals(mean, Iterables.averageLong(values).getAsDouble());
            assertEquals(mean, Iterables.averageLong(list).getAsDouble());
            assertEquals(mean, Iterables.averageLong(new ArrayList<>(list)).getAsDouble());
            assertEquals(mean, Iterables.averageLong(queue).getAsDouble());
            assertEquals(mean, Iterables.averageLong(queue, 0, 3).getAsDouble());
            assertEquals(mean, Seq.of(values).averageLong(Long::longValue).getAsDouble());
            assertEquals(mean, Stream.of(values).averageLong(Long::longValue).getAsDouble());
            assertEquals(mean, Stream.of(queue.iterator()).averageLong(Long::longValue).getAsDouble());
        }
    }

    @Test
    public void compactLongMeansReturnTheRepeatedValueRoundedOnce() {
        final long value = (1L << 53) + 1;
        final Multiset<Long> values = new Multiset<>();
        values.add(value, 10);
        assertEquals((double) value, N.averageLong(values));
        assertEquals((double) value, Iterables.averageLong(Collections.nCopies(10, value)).getAsDouble());
        assertEquals((double) value, N.averageLong(Collections.nCopies(Integer.MAX_VALUE, value), 3, 13));
    }

    @Test
    public void longMeansKeepRemaindersAtEveryDivisionBoundary() {
        // A remainder can decide a tie even when it is many bits below the returned precision.
        final MathContext precision = new MathContext(90);
        for (final long count : new long[] { 1, 2, 3, 7, 511, 512, Integer.MAX_VALUE, 1L << 31, (1L << 53) + 1, Long.MAX_VALUE }) {
            for (final BigInteger boundary : new BigInteger[] { BigInteger.ONE.shiftLeft(53), BigInteger.ONE.shiftLeft(63), BigInteger.ONE.shiftLeft(64),
                    BigInteger.valueOf((1L << 54) + 2).multiply(BigInteger.valueOf(count)) }) {
                for (int offset = -1; offset <= 1; offset++) {
                    final BigInteger candidate = boundary.add(BigInteger.valueOf(offset));
                    for (final BigInteger value : new BigInteger[] { candidate, candidate.negate() }) {
                        final double expected = new BigDecimal(value).divide(BigDecimal.valueOf(count), precision).doubleValue();
                        assertEquals(expected, N.LongAverageAccumulator.divide128(value.shiftRight(64).longValue(), value.longValue(), count));
                    }
                }
            }
        }
    }

    @Test
    public void wideSignedQuotientsPreserveRoundingAcrossEveryInitialShift() {
        final MathContext precision = new MathContext(90);
        for (final long divisor : new long[] { 1, 2, 3, 5, (1L << 31) + 1, Long.MAX_VALUE }) {
            for (int i = 0; i < Long.SIZE; i++) {
                // Cross the exact threshold at which division needs one additional bit of scaling.
                final BigInteger threshold = BigInteger.valueOf(divisor).shiftLeft(Long.SIZE + i);
                for (int offset = -1; offset <= 1; offset++) {
                    final BigInteger magnitude = threshold.add(BigInteger.valueOf(offset));
                    for (final BigInteger value : new BigInteger[] { magnitude, magnitude.negate() }) {
                        if (value.bitLength() <= 127) {
                            final double expected = new BigDecimal(value).divide(BigDecimal.valueOf(divisor), precision).doubleValue();
                            final double actual = N.LongAverageAccumulator.divide128(value.shiftRight(Long.SIZE).longValue(), value.longValue(), divisor);
                            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual));
                        }
                    }
                }
            }
        }
    }

    @Test
    public void repeatedBigAveragesKeepLongNonNullCountsAndDecimal128Rounding() {
        final Multiset<BigInteger> integers = new Multiset<>();
        integers.add(BigInteger.ONE, Integer.MAX_VALUE);
        integers.add(BigInteger.ZERO, Integer.MAX_VALUE - 1);
        integers.add(null, Integer.MAX_VALUE);
        final BigDecimal expected = BigDecimal.valueOf(Integer.MAX_VALUE).divide(BigDecimal.valueOf(2L * Integer.MAX_VALUE - 1), MathContext.DECIMAL128);
        assertEquals(expected, N.averageBigInteger(integers));
        assertEquals(expected, Iterables.averageBigInteger(integers).get());

        final BigDecimal precise = new BigDecimal("1.23456789012345678901234567890123456");
        assertEquals(precise.round(MathContext.DECIMAL128), N.averageBigDecimal(Collections.nCopies(Integer.MAX_VALUE, precise)));
        assertEquals(new BigDecimal("100"), Iterables.averageBigDecimal(Collections.nCopies(Integer.MAX_VALUE, new BigDecimal("1E+2"))).get());

        final Multiset<BigDecimal> decimals = new Multiset<>();
        decimals.add(new BigDecimal("1.00"), Integer.MAX_VALUE);
        decimals.add(new BigDecimal("2.000"), Integer.MAX_VALUE);
        decimals.add(null, Integer.MAX_VALUE);
        assertEquals(new BigDecimal("1.500"), N.averageBigDecimal(decimals));
        assertEquals(new BigDecimal("1.500"), Iterables.averageBigDecimal(decimals).get());

        assertEquals(BigDecimal.ZERO, N.averageBigInteger(Collections.nCopies(Integer.MAX_VALUE, null)));
        assertEquals(BigDecimal.ZERO, N.averageBigDecimal(Collections.nCopies(Integer.MAX_VALUE, null)));
        assertTrue(Iterables.averageBigInteger(Collections.nCopies(Integer.MAX_VALUE, null)).isEmpty());
        assertTrue(Iterables.averageBigDecimal(Collections.nCopies(Integer.MAX_VALUE, null)).isEmpty());
    }

    @Test
    public void exactDivisionPreservesHalfwayBitsAcrossBothWords() {
        // High and low form a 128-bit signed numerator. At 2^117, adding 2^64 reaches
        // the midpoint between doubles. The single low bit after it must break the tie.
        final long high = (1L << 53) + 1;
        assertEquals(0x1.0p117, N.LongAverageAccumulator.divide128(high, 0, 1));
        assertEquals(Math.nextUp(0x1.0p117), N.LongAverageAccumulator.divide128(high, 1, 1));
        assertEquals(Math.nextDown(-0x1.0p117), N.LongAverageAccumulator.signed128ToDouble(~high, -1));
        assertEquals(0x1.0p116, N.LongAverageAccumulator.divide128(high, 0, 2));
        assertEquals(Math.nextUp(0x1.0p116), N.LongAverageAccumulator.divide128(high, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> N.LongAverageAccumulator.divide128(high, 1, 0));
    }

    @Test
    public void wideningKeepsTheOverflowingElementAndCancellation() {
        final long[] values = { 99, Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, 99 };
        assertEquals(-0.5d, N.average(values, 1, 5));
        assertEquals(-0.25d, N.average(new long[] { Long.MIN_VALUE, -1L, Long.MAX_VALUE, 1L }));
        final Long[] boxed = { Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE };
        assertEquals(-0.5d, Iterables.averageLong(boxed, 0, 4, Long::longValue).getAsDouble());
        assertEquals(-0.5d, Iterables.averageLong(new LinkedList<>(Arrays.asList(boxed)), 0, 4, Long::longValue).getAsDouble());
    }

    @Test
    public void testAverage_primitiveArrays() {
        assertEquals(('a' + 'b' + 'c') / 3.0, N.average('a', 'b', 'c'), DELTA);
        assertEquals(('b' + 'c') / 2.0, N.average(new char[] { 'a', 'b', 'c', 'd' }, 1, 3), DELTA);
        assertEquals(0.0, N.average((char[]) null), DELTA);
        assertEquals(0.0, N.average(new char[] {}), DELTA);

        assertEquals(3.0, N.average(byteArray), DELTA);
        assertEquals(3.0, N.average(byteArray, 1, 4), DELTA);
        assertEquals(3.0, N.average(shortArray), DELTA);
        assertEquals(3.0, N.average(intArray), DELTA);
        assertEquals(2.5, N.average(new int[] { 1, 2, 3, 4 }, 1, 3), DELTA);
        assertEquals(3.0, N.average(longArray), DELTA);
        assertEquals(3.0, N.average(floatArray), DELTA);
        assertEquals(3.0, N.average(doubleArray), DELTA);

        assertEquals(0.0, N.average((int[]) null), DELTA);
        assertEquals(0.0, N.average(new int[] {}), DELTA);
        assertEquals(0.0, N.average(new byte[] { 1, 2, 3 }, 1, 1), DELTA);
        assertEquals(2.0, N.average(1, 2, 3), DELTA);
        assertEquals((Integer.MAX_VALUE + Integer.MIN_VALUE) / 2.0, N.average(Integer.MAX_VALUE, Integer.MIN_VALUE), DELTA);
        assertEquals(Float.MAX_VALUE, N.average(Float.MAX_VALUE, Float.MAX_VALUE));
        assertEquals(Double.MAX_VALUE, N.average(Double.MAX_VALUE, Double.MAX_VALUE));
    }

    @Test
    public void testAverageInt() {
        assertEquals(2.0, N.averageInt(new Integer[] { 1, 2, 3 }), DELTA);
        assertEquals(2.5, N.averageInt(new Integer[] { 1, 2, 3, 4 }, 1, 3), DELTA);
        assertEquals(0.0, N.averageInt((Integer[]) null), DELTA);
        assertEquals(4.0, N.averageInt(new Integer[] { 1, 2, 3 }, x -> x * 2), DELTA);
        assertEquals(6.0, N.averageInt(integerArray, 1, 4, x -> x * 2), DELTA);
        assertEquals(3.0, N.averageInt(new String[] { "1", "3", "5" }, s -> Integer.parseInt(s)), DELTA);

        assertEquals(2.5, N.averageInt(Arrays.asList(1, 2, 3, 4), 1, 3), DELTA);
        assertEquals(5.0, N.averageInt(CommonUtil.toLinkedHashSet(1, 2, 3, 4), 1, 3, x -> x * 2), DELTA);
        assertEquals(3.0, N.averageInt(new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5)), 1, 4, x -> x), DELTA);
        assertEquals(0.0, N.averageInt(new LinkedHashSet<>(Arrays.asList(1, 2, 3)), 2, 2, x -> x), DELTA);
        assertEquals(2.0, N.averageInt(Arrays.asList(1, 2, 3)), DELTA);
        assertEquals(0.0, N.averageInt(Collections.emptyList()), DELTA);
    }

    @Test
    public void testAverageLong() {
        Long[] values = { 1L, 2L, 3L, 4L, 5L };
        assertEquals(3.0, N.averageLong(values), DELTA);
        assertEquals(3.0, N.averageLong(values, 1, 4), DELTA);
        assertEquals(6.0, N.averageLong(values, x -> x * 2), DELTA);
        assertEquals(2.5, N.averageLong(Arrays.asList(1L, 2L, 3L, 4L), 1, 3), DELTA);
        assertEquals(5.0, N.averageLong(CommonUtil.toLinkedHashSet(1L, 2L, 3L, 4L), 1, 3, x -> x * 2), DELTA);
        assertEquals(2.0, N.averageLong(Arrays.asList(1L, 2L, 3L)), DELTA);
        assertEquals(0.0, N.averageLong(Collections.emptyList()), DELTA);

        final double expectedMax = Long.MAX_VALUE;
        final Long[] maxValues = { Long.MAX_VALUE, Long.MAX_VALUE };
        assertEquals(expectedMax, N.average(new long[] { Long.MAX_VALUE, Long.MAX_VALUE }), 0D);
        assertEquals(expectedMax, N.averageLong(maxValues), 0D);
        assertEquals(expectedMax, N.averageLong(maxValues, value -> value), 0D);
        assertEquals(expectedMax, N.averageLong(Arrays.asList(maxValues), 0, maxValues.length), 0D);
        assertEquals(expectedMax, N.averageLong(new LinkedList<>(Arrays.asList(maxValues)), 0, maxValues.length, value -> value), 0D);
        assertEquals(expectedMax, N.averageLong((Iterable<Long>) () -> Arrays.asList(maxValues).iterator()), 0D);
        assertEquals(Long.MIN_VALUE, N.average(new long[] { Long.MIN_VALUE, Long.MIN_VALUE }), 0D);
    }

    @Test
    public void testAverageDouble() {
        Double[] values = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        assertEquals(3.0, N.averageDouble(values), DELTA);
        assertEquals(3.0, N.averageDouble(values, 1, 4), DELTA);
        assertEquals(6.0, N.averageDouble(values, x -> x * 2), DELTA);
        assertEquals(2.5, N.averageDouble(Arrays.asList(1.0, 2.0, 3.0, 4.0), 1, 3), DELTA);
        assertEquals(0.0, N.averageDouble((Iterable<Double>) null), DELTA);
        assertEquals(0.15, N.averageDouble(Arrays.asList(0.1, 0.2)), DELTA);
        assertEquals(0.2, N.averageDouble(Arrays.asList("0.1", "0.2", "0.3"), s -> Double.parseDouble(s)), DELTA);
        assertEquals(2.0, N.averageDouble(Arrays.asList(1.0, 2.0, 3.0)), DELTA);
        assertEquals(0.0, N.averageDouble(Collections.emptyList()), DELTA);
    }

    @Test
    public void testAverageBigNumber() {
        assertEquals(BigDecimal.ZERO, N.averageBigInteger(null));
        assertEquals(new BigDecimal("2"), N.averageBigInteger(Arrays.asList(BigInteger.ONE, BigInteger.valueOf(2), BigInteger.valueOf(3))));
        assertEquals(BigDecimal.valueOf(4), N.averageBigInteger(Arrays.asList(1, 2, 3), x -> BigInteger.valueOf(x * 2)));

        assertEquals(BigDecimal.ZERO, N.averageBigDecimal(null));
        assertEquals(new BigDecimal("2.1"), N.averageBigDecimal(Arrays.asList(new BigDecimal("1.1"), new BigDecimal("2.2"), new BigDecimal("3.0"))));
        assertEquals(BigDecimal.valueOf(4), N.averageBigDecimal(Arrays.asList(1, 2, 3), x -> BigDecimal.valueOf(x * 2)));
    }

    @Test
    public void testAverage_emptyAndOverflow() {
        assertEquals(0d, N.average(new int[0]), 0.0);
        assertEquals(0d, N.average((int[]) null), 0.0);
        assertEquals(0d, N.average(new long[0]), 0.0);
        assertEquals(0d, N.average(new double[0]), 0.0);

        byte[] allBytes = new byte[256];
        Arrays.fill(allBytes, Byte.MAX_VALUE);
        assertEquals(Byte.MAX_VALUE, N.average(allBytes), 0.0);

        char[] chars = new char[33000];
        Arrays.fill(chars, Character.MAX_VALUE);
        assertEquals(65535.0d, N.average(chars), 0.0d);

        short[] shorts = new short[70000];
        Arrays.fill(shorts, Short.MAX_VALUE);
        assertEquals(32767.0d, N.average(shorts), 0.0d);

        byte[] manyBytes = new byte[17_000_000];
        Arrays.fill(manyBytes, Byte.MAX_VALUE);
        assertEquals(127.0d, N.average(manyBytes), 0.0d);

        assertEquals(20.0d, N.average(new char[] { 10, 20, 30 }, 0, 3), 0.0d);
        assertEquals(20.0d, N.average(new byte[] { 10, 20, 30 }, 0, 3), 0.0d);
        assertEquals(20.0d, N.average(new short[] { 10, 20, 30 }, 0, 3), 0.0d);
    }
}
