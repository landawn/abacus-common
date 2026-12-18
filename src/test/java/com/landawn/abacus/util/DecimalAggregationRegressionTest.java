package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DecimalAggregationRegressionTest {
    @Test
    void integerTotalsKeepBothWordsAndResumeBigIntegerAdditionOnWiderValues() {
        final BigInteger max = BigInteger.valueOf(Long.MAX_VALUE);
        final BigInteger min = BigInteger.valueOf(Long.MIN_VALUE);
        final BigInteger large = BigInteger.ONE.shiftLeft(130);
        checkIntegerTotals(Arrays.asList(max, max, max, null, min));
        checkIntegerTotals(List.of(min, min, min, max));
        checkIntegerTotals(List.of(max, max, min, min, BigInteger.TWO));
        checkIntegerTotals(List.of(max, max, large, min, min, large.negate()));
        checkIntegerTotals(Arrays.asList(null, null));
        checkIntegerTotals(List.of());

        final Random random = new Random(710);
        for (int trial = 0; trial < 40; trial++) {
            final List<BigInteger> values = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                values.add(i % 17 == 0 ? null : BigInteger.valueOf(random.nextLong()));
            }
            if (trial % 2 == 0) {
                values.add(random.nextInt(values.size()), large);
            }
            checkIntegerTotals(values);
        }
    }

    private static void checkIntegerTotals(final List<BigInteger> values) {
        BigInteger sum = BigInteger.ZERO;
        int count = 0;
        for (final BigInteger value : values) {
            if (value != null) {
                sum = sum.add(value);
                count++;
            }
        }
        final BigDecimal average = count == 0 ? BigDecimal.ZERO : new BigDecimal(sum).divide(BigDecimal.valueOf(count), MathContext.DECIMAL128);
        assertEquals(sum, N.sumBigInteger(values));
        assertEquals(sum, N.sumBigInteger(values, Function.identity()));
        assertEquals(average, N.averageBigInteger(values));
        assertEquals(average, N.averageBigInteger(values, Function.identity()));
        for (final List<BigInteger> input : List.of(new ArrayList<>(values), Arrays.asList(values.toArray(BigInteger[]::new)), new LinkedList<>(values))) {
            if (input.isEmpty()) {
                assertTrue(Iterables.sumBigInteger(input).isEmpty());
            } else {
                assertEquals(sum, Iterables.sumBigInteger(input).get());
            }
            if (count == 0) {
                assertTrue(Iterables.averageBigInteger(input).isEmpty());
            } else {
                assertEquals(average, Iterables.averageBigInteger(input).get());
            }
        }
    }

    @Test
    void iterableIntegerSubtotalsKeepSubclassAdditionBoundaries() {
        final List<BigInteger> additions = new ArrayList<>();
        final BigInteger custom = new BigInteger("123456789012345678901234567890") {
            @Override
            public BigInteger add(final BigInteger other) {
                additions.add(other);
                return super.add(other);
            }
        };
        final BigInteger max = BigInteger.valueOf(Long.MAX_VALUE);
        final List<BigInteger> first = List.of(custom, BigInteger.ONE, BigInteger.TWO);
        final BigInteger sum = new BigInteger(custom.toString()).add(BigInteger.valueOf(3));
        assertEquals(sum, Iterables.sumBigInteger(first).get());
        assertEquals(List.of(BigInteger.valueOf(3)), additions);

        final List<BigInteger> afterOverflow = List.of(max, max, max.negate(), max.negate(), custom, BigInteger.ONE, BigInteger.TWO);
        assertEquals(sum, Iterables.sumBigInteger(afterOverflow).get());
        assertEquals(List.of(BigInteger.valueOf(3), BigInteger.valueOf(3)), additions);
    }

    @Test
    void integerSubclassKeepsItsOwnArithmeticAndIsNeverNarrowed() {
        final List<BigInteger> seen = new ArrayList<>();
        final BigInteger custom = new BigInteger("33") {
            @Override
            public int bitLength() {
                throw new AssertionError("A subclass must not be inspected for compact arithmetic");
            }

            @Override
            public BigInteger add(final BigInteger other) {
                seen.add(other);
                return BigInteger.valueOf(55);
            }
        };
        final List<BigInteger> input = List.of(BigInteger.ONE, BigInteger.ONE.negate(), custom, BigInteger.TEN, BigInteger.ONE);
        assertEquals(BigInteger.valueOf(56), N.sumBigInteger(input));
        assertEquals(List.of(BigInteger.TEN), seen);
        assertEquals(new BigDecimal("11.2"), N.averageBigInteger(input));
        assertEquals(List.of(BigInteger.TEN, BigInteger.TEN), seen);
    }

    @Test
    void sumsAndAveragesRetainPreferredScaleAndExactSubtotals() {
        checkTotals(Arrays.asList(null, new BigDecimal("1.20"), new BigDecimal("-1.20"), null));
        checkTotals(Arrays.asList(new BigDecimal("1.20"), new BigDecimal("2.30"), new BigDecimal("0.000"), null, new BigDecimal("2E+4")));
        checkTotals(List.of(new BigDecimal("1E+5"), new BigDecimal("-2E+4")));
        checkTotals(List.of(new BigDecimal("4.20"), new BigDecimal("1234567890123456789.00"), new BigDecimal("-0.20")));
        checkTotals(List.of(BigDecimal.valueOf(Long.MIN_VALUE), BigDecimal.valueOf(Long.MAX_VALUE), BigDecimal.TEN));
        checkTotals(List.of(new BigDecimal("0.00000000000000000001"), new BigDecimal("0.00000000000000000002")));

        for (final int sign : new int[] { 1, -1 }) {
            final List<BigDecimal> input = new ArrayList<>();
            final BigDecimal large = BigDecimal.valueOf(sign * 999_999_999_999_999_999L, 2);
            for (int i = 0; i < 24; i++) {
                input.add(i < 12 ? large : large.negate());
            }
            input.add(new BigDecimal("0.01"));
            checkTotals(input);
        }
    }

    @Test
    void compactBoundsAndWideUnscaledValuesKeepExactScaleAndSign() {
        for (final int scale : new int[] { 0, 2, 19 }) {
            final BigDecimal tick = BigDecimal.valueOf(1, scale);
            for (final int sign : new int[] { 1, -1 }) {
                final BigDecimal limit = BigDecimal.valueOf(sign * Long.MAX_VALUE, scale);
                final BigDecimal step = sign == 1 ? tick : tick.negate();
                checkTotals(List.of(limit, step, step.negate()));
                checkTotals(List.of(limit.add(step), step, limit.negate()));
                checkTotals(List.of(limit.add(step).add(step), step.negate(), limit.negate()));

                final BigDecimal wide = new BigDecimal(BigInteger.valueOf(sign).shiftLeft(131_072), scale);
                assertEquals(wide, N.sumBigDecimal(List.of(wide)));
                assertEquals(tick, Iterables.sumBigDecimal(List.of(tick, wide, wide.negate())).get());
            }
        }
    }

    @Test
    void scaleAlignmentChecksBothTheMultiplicationAndTheFollowingAddition() {
        for (final int places : new int[] { 1, 2, 9, 17, 18, 19 }) {
            final BigDecimal step = BigDecimal.valueOf(1, places);
            final long limit = BigInteger.valueOf(Long.MAX_VALUE).divide(BigInteger.TEN.pow(places)).longValueExact();
            for (final int sign : new int[] { 1, -1 }) {
                final BigDecimal fits = BigDecimal.valueOf(sign * limit);
                final BigDecimal tooLarge = BigDecimal.valueOf(sign * (limit + 1));
                final BigDecimal edge = BigDecimal.valueOf(sign * Long.MAX_VALUE, places);
                checkTotals(List.of(fits, step, fits.negate()));
                checkTotals(List.of(step, tooLarge, tooLarge.negate()));
                checkTotals(List.of(tooLarge, step, tooLarge.negate()));
                checkTotals(List.of(edge, BigDecimal.valueOf(sign), edge.negate()));
            }
        }
        final BigDecimal tiny = BigDecimal.valueOf(1, Integer.MAX_VALUE);
        assertEquals(tiny, N.sumBigDecimal(List.of(BigDecimal.ZERO, tiny, BigDecimal.ZERO)));
        assertEquals(tiny, Iterables.sumBigDecimal(List.of(tiny, BigDecimal.ZERO)).get());
    }

    @Test
    void customValuesAndMapperFailuresKeepTheirObservableBehavior() {
        final BigDecimal custom = new BigDecimal("2.50") {
            @Override
            public int precision() {
                throw new AssertionError("A subclass must not be inspected for compact arithmetic");
            }
        };
        checkTotals(List.of(new BigDecimal("1.50"), custom, BigDecimal.ZERO));

        final List<Integer> values = List.of(1, 2, 3, 4);
        final List<Integer> seen = new ArrayList<>();
        final IllegalStateException stop = new IllegalStateException();
        final Function<Integer, BigDecimal> mapper = value -> {
            seen.add(value);
            if (value == 3) {
                throw stop;
            }
            return BigDecimal.valueOf(value, value);
        };
        assertSame(stop, assertThrows(IllegalStateException.class, () -> N.averageBigDecimal(values, mapper)));
        assertEquals(List.of(1, 2, 3), seen);
        seen.clear();
        assertSame(stop, assertThrows(IllegalStateException.class, () -> Iterables.sumBigDecimal(values, mapper)));
        assertEquals(List.of(1, 2, 3), seen);
    }

    @Test
    void absentAndAllNullInputsRemainDistinct() {
        final List<BigDecimal> allNull = Arrays.asList(null, null);
        assertTrue(Iterables.sumBigDecimal(List.of()).isEmpty());
        assertEquals(BigDecimal.ZERO, Iterables.sumBigDecimal(allNull).get());
        assertTrue(Iterables.averageBigDecimal(allNull).isEmpty());
        assertEquals(BigDecimal.ZERO, N.sumBigDecimal(allNull));
        assertEquals(BigDecimal.ZERO, N.averageBigDecimal(allNull));
    }

    private static void checkTotals(final List<BigDecimal> values) {
        BigDecimal sum = BigDecimal.ZERO;
        int count = 0;
        for (final BigDecimal value : values) {
            if (value != null) {
                sum = sum.add(value);
                count++;
            }
        }
        final BigDecimal average = sum.divide(BigDecimal.valueOf(count), MathContext.DECIMAL128);
        for (final List<BigDecimal> input : List.of(new ArrayList<>(values), Arrays.asList(values.toArray(BigDecimal[]::new)), new LinkedList<>(values))) {
            assertEquals(sum, N.sumBigDecimal(input));
            assertEquals(sum, Iterables.sumBigDecimal(input).get());
            assertEquals(average, N.averageBigDecimal(input));
            assertEquals(average, Iterables.averageBigDecimal(input).get());
        }
    }
}
