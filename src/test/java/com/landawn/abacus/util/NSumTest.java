package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

public class NSumTest extends NTestSupport {

    @Test
    public void floatSumsAndAveragesRespectTheInputRepresentation() {
        final Float[] boxed = { 0.1f, 0.2f, 0.3f };
        final float[] primitives = { 0.1f, 0.2f, 0.3f };
        assertEquals(0.6, N.sumDouble(boxed));
        assertEquals(0.6, N.sumDouble(Arrays.asList(boxed)));
        assertEquals(0.6000000163912773, N.sumToDouble(primitives));
        assertEquals(0.6 / 3, N.averageDouble(boxed));
        assertEquals(0.2000000054637591, N.average(primitives));
    }

    @Test
    public void repeatedDoublesPreserveTheScalarRoundingAndFloatConversion() {
        final ImmutableCollection<Float> values = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, 0.1f));
        // These are the bit-exact results of adding the converted double 0.1 one occurrence at a time.
        // Multiplying by the number of copies or directly widening 0.1f gives a different answer.
        final double sum = 0x1.999999966665fp27;
        final double average = 0x1.9999999999992p-4;
        assertEquals(sum, N.sumDouble(values));
        assertEquals(sum, Iterables.sumDouble(values).getAsDouble());
        assertEquals(sum, N.sumDouble(values, 0, Integer.MAX_VALUE));
        assertEquals(average, N.averageDouble(values));
        assertEquals(average, Iterables.averageDouble(values).getAsDouble());
        assertEquals(average, N.averageDouble(values, 0, Integer.MAX_VALUE));
        assertEquals(0.1, N.averageDouble(values, Integer.MAX_VALUE - 1, Integer.MAX_VALUE));
        assertFalse(Iterables.averageDouble(values, 2, 2).isPresent());
        assertFalse(Iterables.sumDouble(Collections.nCopies(0, 1d)).isPresent());
        assertEquals(0d, N.sumDouble(Collections.nCopies(Integer.MAX_VALUE, -0d)));
        assertThrows(IndexOutOfBoundsException.class, () -> N.sumDouble(values, 4, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> Iterables.averageDouble(values, -1, 0));
    }

    @Test
    public void repeatedDoubleRangesIncludeNullsAndRetainFiniteCancellation() {
        final Multiset<Number> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(3d, 5);
        counts.add(null, 2);
        counts.add(-1.5, 3);
        counts.add(Double.MAX_VALUE, Integer.MAX_VALUE);
        counts.add(-Double.MAX_VALUE, Integer.MAX_VALUE);
        final ImmutableCollection<Number> values = ImmutableCollection.wrap(counts);

        assertEquals(3d, N.sumDouble(values, 3, 9));
        assertEquals(0.5, Iterables.averageDouble(values, 3, 9).getAsDouble());
        assertEquals(Double.POSITIVE_INFINITY, N.sumDouble(values, 10, Integer.MAX_VALUE));
        assertEquals(Double.MAX_VALUE, N.averageDouble(values, 10, Integer.MAX_VALUE));
        assertEquals(10.5, N.sumDouble(counts));
        assertEquals(10.5, Iterables.sumDouble(values).getAsDouble());
        assertEquals(10.5 / counts.sumOfOccurrences(), N.averageDouble(values));

        counts.add(Double.NEGATIVE_INFINITY, Integer.MAX_VALUE);
        assertEquals(Double.NEGATIVE_INFINITY, N.averageDouble(values));
        counts.add(Double.POSITIVE_INFINITY, Integer.MAX_VALUE);
        assertEquals(Double.NaN, Iterables.sumDouble(counts).getAsDouble());
    }

    @Test
    public void repeatedDoublesStillEvaluateVariableNumbersAndExplicitMappersPerOccurrence() {
        final AtomicInteger calls = new AtomicInteger();
        final Number variable = new BigInteger("2") {
            private static final long serialVersionUID = 1L;

            @Override
            public double doubleValue() {
                return calls.incrementAndGet();
            }
        };
        final Multiset<Number> values = new Multiset<>();
        values.add(variable, 4);
        assertEquals(10d, N.sumDouble(values));
        assertEquals(4, calls.getAndSet(0));
        assertEquals(2d, Iterables.averageDouble(values, 1, 4).getAsDouble());
        assertEquals(3, calls.getAndSet(0));
        assertEquals(6d, N.sumDouble(Collections.nCopies(3, variable)));
        assertEquals(3, calls.getAndSet(0));
        assertEquals(10d, Iterables.sumDouble(values, ignored -> calls.incrementAndGet()).getAsDouble());
        assertEquals(4, calls.get());
    }

    @Test
    public void wrappedNumericRunsHaveTheSameTotalsAsTheBackingCollections() {
        final ImmutableCollection<BigInteger> integers = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, BigInteger.TWO));
        final BigInteger total = BigInteger.valueOf(2L * Integer.MAX_VALUE);
        assertEquals(total, N.sumBigInteger(integers));
        assertEquals(BigDecimal.valueOf(2), Iterables.averageBigInteger(integers).get());
        assertEquals(total.longValue(), Iterables.sumIntToLong(integers).getAsLong());
        assertEquals(total.longValue(), N.sumLong(integers, 0, Integer.MAX_VALUE));
        assertEquals(2.0, Iterables.averageInt(integers, 1, Integer.MAX_VALUE).getAsDouble());
        assertThrows(ArithmeticException.class, () -> N.sumInt(integers, 0, Integer.MAX_VALUE));

        final Multiset<BigDecimal> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(new BigDecimal("1.000"), Integer.MAX_VALUE);
        counts.add(new BigDecimal("-1.0"), Integer.MAX_VALUE - 1);
        counts.add(null, Integer.MAX_VALUE);
        final ImmutableCollection<BigDecimal> values = ImmutableCollection.wrap(counts);
        assertEquals(new BigDecimal("1.000"), Iterables.sumBigDecimal(values).get());
        assertEquals(N.averageBigDecimal(counts), N.averageBigDecimal(values));
        assertEquals(1, N.sumInt(values));
        assertEquals(1, Iterables.sumInt(values).getAsInt());
        assertEquals(1, Iterables.sumLong(values).getAsLong());
        assertEquals(N.averageInt(counts), Iterables.averageInt(values).getAsDouble());
        assertEquals(N.averageLong(counts), Iterables.averageLong(values).getAsDouble());
        assertEquals(1, Iterables.averageLong(values, 0, Integer.MAX_VALUE).getAsDouble());

        final ImmutableCollection<Integer> shortRun = ImmutableCollection.wrap(Collections.nCopies(8, 1));
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(36, Iterables.sumInt(shortRun, ignored -> calls.incrementAndGet()).getAsInt());
        assertEquals(8, calls.get());
    }

    @Test
    public void repeatedBigSumsPreserveExactValuesAndScale() {
        final BigInteger large = BigInteger.ONE.shiftLeft(130).add(BigInteger.ONE);
        final List<BigInteger> copies = Collections.nCopies(Integer.MAX_VALUE, large);
        final BigInteger expected = large.multiply(BigInteger.valueOf(Integer.MAX_VALUE));
        assertEquals(expected, N.sumBigInteger(copies));
        assertEquals(expected, Iterables.sumBigInteger(ImmutableList.wrap(copies).reversed()).get());

        final Multiset<BigInteger> integers = new Multiset<>(LinkedHashMap.class);
        integers.add(large, Integer.MAX_VALUE);
        integers.add(large.negate(), Integer.MAX_VALUE - 2);
        integers.add(null, Integer.MAX_VALUE);
        assertEquals(large.shiftLeft(1), N.sumBigInteger(integers));
        assertEquals(large.shiftLeft(1), Iterables.sumBigInteger(integers).get());

        final Multiset<BigDecimal> decimals = new Multiset<>(LinkedHashMap.class);
        decimals.add(new BigDecimal("1.000"), Integer.MAX_VALUE);
        decimals.add(new BigDecimal("-1.0"), Integer.MAX_VALUE - 1);
        decimals.add(null, Integer.MAX_VALUE);
        assertEquals(new BigDecimal("1.000"), N.sumBigDecimal(decimals));
        assertEquals(new BigDecimal("1.000"), Iterables.sumBigDecimal(decimals).get());

        final List<BigDecimal> hundreds = Collections.nCopies(Integer.MAX_VALUE, new BigDecimal("1E+2"));
        assertEquals(new BigDecimal("214748364700"), N.sumBigDecimal(hundreds));
        assertEquals(new BigDecimal("214748364700"), Iterables.sumBigDecimal(hundreds).get());
        assertEquals(BigInteger.ZERO, Iterables.sumBigInteger(Collections.nCopies(Integer.MAX_VALUE, null)).get());
        assertEquals(BigDecimal.ZERO, Iterables.sumBigDecimal(Collections.nCopies(Integer.MAX_VALUE, null)).get());
    }

    @Test
    public void repeatedBigSumsDoNotBypassExtractorsOrSubclassMethods() {
        final AtomicInteger calls = new AtomicInteger();
        final BigInteger value = new BigInteger("7") {
            private static final long serialVersionUID = 1L;

            @Override
            public int bitLength() {
                calls.incrementAndGet();
                return super.bitLength();
            }
        };
        final List<BigInteger> copies = Collections.nCopies(27, value);
        assertEquals(BigInteger.valueOf(189), Iterables.sumBigInteger(copies).get());
        assertEquals(27, calls.getAndSet(0));

        assertEquals(BigInteger.valueOf(378), N.sumBigInteger(copies, x -> BigInteger.valueOf(calls.incrementAndGet())));
        assertEquals(27, calls.getAndSet(0));
        assertEquals(BigDecimal.valueOf(14), Iterables.averageBigDecimal(copies, x -> BigDecimal.valueOf(calls.incrementAndGet())).get());
        assertEquals(27, calls.get());
    }

    @Test
    public void intSumChecksTheFinalTotalEvenAfterLongOverflow() {
        final Multiset<Number> values = new Multiset<>(LinkedHashMap.class);

        // These distinct keys convert to the same int. Their 2^33 occurrences sum to -2^64.
        for (final Number key : List.<Number> of(Integer.MIN_VALUE, (long) Integer.MIN_VALUE, (double) Integer.MIN_VALUE,
                BigInteger.valueOf(Integer.MIN_VALUE))) {
            values.add(key, Integer.MAX_VALUE);
        }

        values.add(BigDecimal.valueOf(Integer.MIN_VALUE), 4);
        assertEquals(1L << 33, values.sumOfOccurrences());
        assertThrows(ArithmeticException.class, () -> N.sumInt(values));
        assertThrows(ArithmeticException.class, () -> Iterables.sumInt(values));
        assertEquals(0, N.sumIntToLong(values));
        assertEquals(0, Iterables.sumIntToLong(values).getAsLong());
        assertEquals(0, N.sumLong(values));
        assertEquals(0, Iterables.sumLong(values).getAsLong());
        assertEquals((double) Integer.MIN_VALUE, N.averageInt(values));
        assertEquals((double) Integer.MIN_VALUE, Iterables.averageInt(values).getAsDouble());

        // Add 2^64 + 7 to recover an in-range result after the intermediate overflow.
        for (final Number key : List.<Number> of(Integer.MAX_VALUE, (long) Integer.MAX_VALUE, (double) Integer.MAX_VALUE,
                BigInteger.valueOf(Integer.MAX_VALUE))) {
            values.add(key, Integer.MAX_VALUE);
        }

        values.add(BigDecimal.valueOf(Integer.MAX_VALUE), 8);
        values.add(11);
        assertEquals(7, N.sumInt(values));
        assertEquals(7, Iterables.sumInt(values).getAsInt());
        assertEquals(7.0 / values.sumOfOccurrences(), N.averageLong(values));
        assertEquals(7.0 / values.sumOfOccurrences(), Iterables.averageLong(values).getAsDouble());
    }

    @Test
    public void integralAggregatesRespectRangeBoundariesAndNullOccurrences() {
        final Multiset<Number> values = new Multiset<>(LinkedHashMap.class);
        values.add(2.9, 5);
        values.add(null, 2);
        values.add(-4, Integer.MAX_VALUE);
        values.add(Double.NaN, 2);
        assertEquals(-4, N.sumInt(values, 3, 9));
        assertEquals(-4, N.sumLong(values, 3, 9));
        assertEquals(-4.0 / 6, N.averageInt(values, 3, 9));
        assertEquals(-4.0 / 6, N.averageLong(values, 3, 9));
        assertEquals(-4.0 / 6, Iterables.averageInt(values, 3, 9).getAsDouble());
        assertEquals(-4.0 / 6, Iterables.averageLong(values, 3, 9).getAsDouble());
        assertEquals(-4, N.averageLong(values, Integer.MAX_VALUE - 1, Integer.MAX_VALUE));
        assertEquals(-4L * (Integer.MAX_VALUE - 7L), N.sumLong(values, 7, Integer.MAX_VALUE));
        assertEquals(0, N.averageInt(values, 3, 3));
        assertEquals(0, N.sumInt(values, 3, 3));
        assertEquals(0, N.sumInt(new Multiset<Integer>()));
        assertFalse(Iterables.averageLong(values, 3, 3).isPresent());
        assertFalse(Iterables.sumLong(new Multiset<Integer>()).isPresent());
        assertThrows(IndexOutOfBoundsException.class, () -> N.sumInt(values, 3, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> Iterables.averageInt(values, -1, -1));
        assertThrows(ArithmeticException.class, () -> N.sumInt(values));
        assertThrows(ArithmeticException.class, () -> N.averageLong(values));
    }

    @Test
    public void integralAggregatesEvaluateMappersAndVariableNumbersPerOccurrence() {
        final Multiset<Number> values = new Multiset<>();
        final AtomicInteger calls = new AtomicInteger();
        final Number varying = new BigInteger("2") {
            @Override
            public long longValue() {
                return calls.incrementAndGet();
            }
        };

        values.add(varying, 3);
        assertEquals(6, N.sumLong(values));
        assertEquals(3, calls.get());
        calls.set(0);
        assertEquals(6, N.sumInt(values, ignored -> calls.incrementAndGet()));
        assertEquals(3, calls.get());
        calls.set(0);
        assertEquals(2, Iterables.averageLong(values, ignored -> calls.incrementAndGet()).getAsDouble());
        assertEquals(3, calls.get());

        final List<Number> copies = Collections.nCopies(3, varying);
        calls.set(0);
        assertEquals(6, N.sumLong(copies));
        assertEquals(3, calls.get());
        calls.set(0);
        assertEquals(3, N.sumLong(copies, 1, 3));
        assertEquals(2, calls.get());
        calls.set(0);
        assertEquals(2, Iterables.averageLong(copies, ignored -> calls.incrementAndGet()).getAsDouble());
        assertEquals(3, calls.get());
    }

    @Test
    public void compactListIntegralAggregatesKeepCountsAndNumberConversionSemantics() {
        final int size = Integer.MAX_VALUE;
        final List<Number> input = Collections.nCopies(size, new BigDecimal("-1.9"));
        for (final List<Number> values : List.of(input, ImmutableList.copyOf(input), ImmutableList.wrap(input).reversed())) {
            assertEquals(-size, N.sumInt(values));
            assertEquals(-size, Iterables.sumInt(values).getAsInt());
            assertEquals(-size, N.sumIntToLong(values));
            assertEquals(-size, Iterables.sumIntToLong(values).getAsLong());
            assertEquals(-size, N.sumLong(values));
            assertEquals(-size, Iterables.sumLong(values).getAsLong());
            assertEquals(-1d, N.averageInt(values));
            assertEquals(-1d, Iterables.averageInt(values).getAsDouble());
            assertEquals(-1d, N.averageLong(values));
            assertEquals(-1d, Iterables.averageLong(values).getAsDouble());
            assertEquals(11 - size, N.sumInt(values, 11, size));
            assertEquals(17L - size, N.sumLong(values, 17, size));
            assertEquals(-1d, Iterables.averageInt(values, 5, size).getAsDouble());
            assertEquals(-1d, Iterables.averageLong(values, 1, size).getAsDouble());
            assertThrows(IndexOutOfBoundsException.class, () -> N.sumInt(values, 1, 0));
        }

        final List<Long> huge = Collections.nCopies(size, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE * size, N.sumLong(huge));
        assertEquals((double) Long.MAX_VALUE, N.averageLong(huge));
        assertThrows(ArithmeticException.class, () -> N.sumInt(huge));
        assertThrows(ArithmeticException.class, () -> N.sumInt(Collections.nCopies(size, 2)));
        assertThrows(ArithmeticException.class, () -> N.averageLong(Collections.nCopies(size, Double.NaN)));
        assertEquals(0, N.sumInt(Collections.nCopies(size, null)));
        assertEquals(0, N.sumLong(Collections.nCopies(size, Double.NaN)));
        assertEquals(0, N.sumInt(Collections.nCopies(0, Double.NaN)));
        assertEquals(0, N.averageLong(Collections.nCopies(size, Double.NaN), 7, 7));
        assertFalse(Iterables.sumInt(Collections.nCopies(0, Double.NaN)).isPresent());
        assertFalse(Iterables.averageInt(Collections.nCopies(size, Double.NaN), size, size).isPresent());
    }

    @Test
    public void testSum_primitiveArrays() {
        assertEquals(294, N.sum('a', 'b', 'c'));
        assertEquals('b' + 'c', N.sum(new char[] { 'a', 'b', 'c', 'd' }, 1, 3));
        assertEquals(0, N.sum((char[]) null));
        assertEquals(0, N.sum(new char[] {}));
        assertEquals(0, N.sum(new char[] { 'a', 'b' }, 1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> N.sum(new char[] { 'a' }, 0, 2));

        assertEquals(15, N.sum(byteArray));
        assertEquals(9, N.sum(byteArray, 1, 4));
        assertEquals(0, N.sum(new byte[] {}));

        assertEquals(15, N.sum(shortArray));
        assertEquals(9, N.sum(shortArray, 1, 4));

        assertEquals(15, N.sum(intArray));
        assertEquals(9, N.sum(intArray, 1, 4));
        assertEquals(0, N.sum((int[]) null));
        assertEquals(6, N.sum(1, 2, 3));
        assertEquals(Integer.MAX_VALUE, N.sum(new int[] { Integer.MAX_VALUE }));
        assertThrows(ArithmeticException.class, () -> N.sum(new int[] { Integer.MAX_VALUE, 1 }));

        assertEquals(15L, N.sum(longArray));
        assertEquals(9L, N.sum(longArray, 1, 4));
        assertEquals(0L, N.sum((long[]) null));
        assertEquals(Long.MAX_VALUE, N.sum(Long.MAX_VALUE - 1L, 1L));

        assertEquals(15.0f, N.sum(floatArray), DELTAf);
        assertEquals(9.0f, N.sum(floatArray, 1, 4), DELTAf);
        assertEquals(0f, N.sum((float[]) null), DELTAf);
        assertEquals(0.3f, N.sum(0.1f, 0.2f), DELTAf);

        assertEquals(15.0, N.sum(doubleArray), DELTA);
        assertEquals(9.0, N.sum(doubleArray, 1, 4), DELTA);
        assertEquals(0.0, N.sum((double[]) null), DELTA);
        assertEquals(0.3, N.sum(0.1, 0.2), DELTA);
        assertEquals(Double.POSITIVE_INFINITY, N.sum(Double.MAX_VALUE, Double.MAX_VALUE, Double.MIN_VALUE));
        assertEquals(Double.MAX_VALUE, N.sum(Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE));
    }

    @Test
    public void testSumToLongAndDouble() {
        assertEquals(15L, N.sumToLong(intArray));
        assertEquals(9L, N.sumToLong(intArray, 1, 4));
        assertEquals(0L, N.sumToLong((int[]) null));
        assertEquals((long) Integer.MAX_VALUE + 1, N.sumToLong(new int[] { Integer.MAX_VALUE, 1 }));

        assertEquals(15.0, N.sumToDouble(floatArray), DELTA);
        assertEquals(9.0, N.sumToDouble(floatArray, 1, 4), DELTA);
        assertEquals(0.0, N.sumToDouble((float[]) null), DELTA);
        assertEquals(0.3, N.sumToDouble(0.1f, 0.2f), DELTA);
    }

    @Test
    public void testSumInt() {
        assertEquals(6, N.sumInt(new Integer[] { 1, 2, 3 }));
        assertEquals(5, N.sumInt(new Integer[] { 1, 2, 3, 4 }, 1, 3));
        assertEquals(0, N.sumInt((Integer[]) null));
        assertEquals(12, N.sumInt(new Integer[] { 1, 2, 3 }, x -> x * 2));
        assertEquals(18, N.sumInt(integerArray, 1, 4, x -> x * 2));
        assertEquals(9, N.sumInt(new String[] { "1", "3", "5" }, s -> Integer.parseInt(s)));
        assertThrows(ArithmeticException.class, () -> N.sumInt(new Integer[] { Integer.MAX_VALUE, 1 }));

        assertEquals(5, N.sumInt(Arrays.asList(1, 2, 3, 4), 1, 3));
        assertEquals(10, N.sumInt(Arrays.asList(1, 2, 3, 4), 1, 3, x -> x * 2));
        assertEquals(9, N.sumInt(new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5)), 1, 4, x -> x));
        assertEquals(0, N.sumInt(new LinkedHashSet<>(Arrays.asList(1, 2, 3)), 2, 2, x -> x));
        assertEquals(6, N.sumInt(Arrays.asList(1, 2, 3)));
        assertEquals(0, N.sumInt(Collections.emptyList()));
        assertThrows(ArithmeticException.class, () -> N.sumInt(Arrays.asList(Integer.MAX_VALUE, 1)));
    }

    @Test
    public void testSumIntToLong() {
        assertEquals(0L, N.sumIntToLong((Iterable<Integer>) null));
        assertEquals(6L, N.sumIntToLong(Arrays.asList(1, 2, 3)));
        assertEquals(12L, N.sumIntToLong(Arrays.asList(1, 2, 3), x -> x * 2));
        assertEquals(Integer.MAX_VALUE + 1L, N.sumIntToLong(Arrays.asList(Integer.MAX_VALUE, 1)));
        assertEquals(9L, N.sumIntToLong(Arrays.asList("1", "3", "5"), s -> Integer.parseInt(s)));
    }

    @Test
    public void testSumLong() {
        Long[] values = { 1L, 2L, 3L, 4L, 5L };
        assertEquals(15L, N.sumLong(values));
        assertEquals(9L, N.sumLong(values, 1, 4));
        assertEquals(30L, N.sumLong(values, x -> x * 2));
        assertEquals(18L, N.sumLong(values, 1, 4, x -> x * 2));
        assertEquals(0L, N.sumLong((Long[]) null));
        assertEquals(9L, N.sumLong(new String[] { "1", "3", "5" }, s -> Long.parseLong(s)));
        assertEquals(Long.MAX_VALUE, N.sumLong(new Long[] { Long.MAX_VALUE - 1L, 1L }));

        List<Long> list = Arrays.asList(1L, 2L, 3L, 4L, 5L);
        assertEquals(15L, N.sumLong(list));
        assertEquals(9L, N.sumLong(list, 1, 4));
        assertEquals(18L, N.sumLong(list, 1, 4, x -> x * 2));
        assertEquals(9L, N.sumLong(new LinkedHashSet<>(list), 1, 4, x -> x));
        assertEquals(0L, N.sumLong(Collections.emptyList()));
    }

    @Test
    public void testSumDouble() {
        Double[] values = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        assertEquals(15.0, N.sumDouble(values), DELTA);
        assertEquals(9.0, N.sumDouble(values, 1, 4), DELTA);
        assertEquals(30.0, N.sumDouble(values, x -> x * 2), DELTA);
        assertEquals(0.0, N.sumDouble((Iterable<Double>) null), DELTA);
        assertEquals(0.6, N.sumDouble(Arrays.asList("0.1", "0.2", "0.3"), s -> Double.parseDouble(s)), DELTA);

        List<Double> list = Arrays.asList(1.0, 2.0, 3.0, 4.0, 5.0);
        assertEquals(15.0, N.sumDouble(list), DELTA);
        assertEquals(9.0, N.sumDouble(list, 1, 4), DELTA);
        assertEquals(18.0, N.sumDouble(list, 1, 4, x -> x * 2), DELTA);
        assertEquals(9.0, N.sumDouble(new LinkedHashSet<>(list), 1, 4, x -> x), DELTA);
        assertEquals(0.0, N.sumDouble(Collections.emptyList()), DELTA);
    }

    @Test
    public void testSumBigNumber() {
        assertEquals(BigInteger.ZERO, N.sumBigInteger(null));
        assertEquals(BigInteger.valueOf(6), N.sumBigInteger(Arrays.asList(BigInteger.ONE, BigInteger.valueOf(2), BigInteger.valueOf(3))));
        assertEquals(BigInteger.valueOf(12), N.sumBigInteger(Arrays.asList(1, 2, 3), x -> BigInteger.valueOf(x * 2)));
        assertEquals(BigInteger.valueOf(5),
                N.sumBigInteger(Arrays.asList(BigInteger.ONE, null, BigInteger.valueOf(4)), java.util.function.Function.identity()));

        assertEquals(BigDecimal.ZERO, N.sumBigDecimal(null));
        assertEquals(new BigDecimal("6.3"), N.sumBigDecimal(Arrays.asList(new BigDecimal("1.1"), new BigDecimal("2.2"), new BigDecimal("3.0"))));
        assertEquals(BigDecimal.valueOf(12), N.sumBigDecimal(Arrays.asList(1, 2, 3), x -> BigDecimal.valueOf(x * 2)));
        assertEquals(new BigDecimal("6.3"), N.sumBigDecimal(Arrays.asList("1.1", "2.2", "3.0"), s -> new BigDecimal(s)));
    }
}
