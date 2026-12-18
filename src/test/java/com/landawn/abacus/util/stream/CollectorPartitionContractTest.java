package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Collectors.MoreCollectors;

/** The combiner must preserve every aggregate column, even when either partition is empty. */
class CollectorPartitionContractTest extends TestBase {
    @Test
    void averagesRejectAnOverflowingDenominatorBeforeChangingTheirSums() throws ReflectiveOperationException {
        final Function<Integer, BigInteger> integer = BigInteger::valueOf;
        final Function<Integer, BigDecimal> decimal = BigDecimal::valueOf;
        final List<Collector<Integer, ?, ?>> averages = List.of(Collectors.averagingBigInteger(integer), Collectors.averagingBigIntegerOrEmpty(integer),
                Collectors.averagingBigIntegerOrElseThrow(integer), Collectors.averagingBigDecimal(decimal), Collectors.averagingBigDecimalOrEmpty(decimal),
                Collectors.averagingBigDecimalOrElseThrow(decimal), MoreCollectors.averagingBigInteger(integer, integer),
                MoreCollectors.averagingBigInteger(integer, integer, integer), MoreCollectors.averagingBigDecimal(decimal, decimal),
                MoreCollectors.averagingBigDecimal(decimal, decimal, decimal), Collectors.averagingInt(Integer::intValue),
                Collectors.averagingLong(Integer::longValue), MoreCollectors.averagingInt(Integer::intValue, Integer::intValue),
                MoreCollectors.averagingLong(Integer::longValue, Integer::longValue, Integer::longValue));
        for (final Collector<Integer, ?, ?> collector : averages) {
            checkDenominator(collector);
        }
    }

    private static <A> void checkDenominator(final Collector<Integer, A, ?> collector) throws ReflectiveOperationException {
        // Seed a partition representing Long.MAX_VALUE zeroes without iterating over them.
        final A full = collector.supplier().get();
        if (full instanceof long[] integral) {
            integral[0] = Long.MAX_VALUE;
        } else {
            final Field count = full.getClass().getDeclaredField("count");
            count.setAccessible(true);
            count.setLong(full, Long.MAX_VALUE);
        }
        final A one = collector.supplier().get();
        collector.accumulator().accept(one, 7);
        final Object zero = collector.finisher().apply(full);
        final Object original = collector.finisher().apply(one);
        assertThrows(ArithmeticException.class, () -> collector.accumulator().accept(full, 7));
        assertEquals(zero, collector.finisher().apply(full));
        assertThrows(ArithmeticException.class, () -> collector.combiner().apply(full, one));
        assertEquals(zero, collector.finisher().apply(full));
        assertEquals(original, collector.finisher().apply(one));
    }

    @Test
    void aFailedRowCannotContributeOnlyItsFirstColumn() {
        final ToIntFunction<Integer> failing = value -> {
            if (value == 2) {
                throw new IllegalStateException();
            }
            return value;
        };
        final ToLongFunction<Integer> asLong = failing::applyAsInt;
        final ToDoubleFunction<Integer> asDouble = failing::applyAsInt;
        final List<Collector<Integer, ?, ?>> collectors = List.of(MoreCollectors.summingInt(Integer::intValue, failing),
                MoreCollectors.summingInt(Integer::intValue, Integer::intValue, failing), MoreCollectors.summingIntToLong(Integer::intValue, failing),
                MoreCollectors.summingIntToLong(Integer::intValue, Integer::intValue, failing), MoreCollectors.summingLong(Integer::longValue, asLong),
                MoreCollectors.summingLong(Integer::longValue, Integer::longValue, asLong), MoreCollectors.summingDouble(Integer::doubleValue, asDouble),
                MoreCollectors.summingDouble(Integer::doubleValue, Integer::doubleValue, asDouble), MoreCollectors.averagingInt(Integer::intValue, failing),
                MoreCollectors.averagingInt(Integer::intValue, Integer::intValue, failing), MoreCollectors.averagingLong(Integer::longValue, asLong),
                MoreCollectors.averagingLong(Integer::longValue, Integer::longValue, asLong), MoreCollectors.averagingDouble(Integer::doubleValue, asDouble),
                MoreCollectors.averagingDouble(Integer::doubleValue, Integer::doubleValue, asDouble));
        for (final Collector<Integer, ?, ?> collector : collectors) {
            checkFailedRow(collector);
        }
    }

    private static <A> void checkFailedRow(final Collector<Integer, A, ?> collector) {
        final A partial = collector.supplier().get();
        collector.accumulator().accept(partial, 1);
        assertThrows(IllegalStateException.class, () -> collector.accumulator().accept(partial, 2));
        collector.accumulator().accept(partial, 3);
        assertEquals(List.of(1, 3).stream().collect(collector), collector.finisher().apply(partial));
    }

    @Test
    void laterColumnArithmeticFailuresLeaveEarlierSumsUnchanged() throws ReflectiveOperationException {
        final Function<Integer, BigDecimal> decimal = BigDecimal::valueOf;
        checkArithmeticFailure(MoreCollectors.summingBigDecimal(decimal, decimal));
        checkArithmeticFailure(MoreCollectors.summingBigDecimal(decimal, decimal, decimal));
        checkArithmeticFailure(MoreCollectors.averagingBigDecimal(decimal, decimal));
        checkArithmeticFailure(MoreCollectors.averagingBigDecimal(decimal, decimal, decimal));
    }

    private static <A> void checkArithmeticFailure(final Collector<Integer, A, ?> collector) throws ReflectiveOperationException {
        final A partial = collector.supplier().get();
        final A other = collector.supplier().get();
        collector.accumulator().accept(partial, 1);
        collector.accumulator().accept(other, 3);

        // Simulate a scale-alignment failure in the second column without constructing oversized powers of ten.
        final BigDecimal failing = new BigDecimal(1) {
            @Override
            public BigDecimal add(final BigDecimal augend) {
                throw new ArithmeticException("second column");
            }
        };
        if (partial instanceof BigDecimal[] sums) {
            sums[1] = failing;
        } else {
            final Field sum = partial.getClass().getDeclaredField("sum2");
            sum.setAccessible(true);
            sum.set(partial, failing);
        }

        final Object original = collector.finisher().apply(partial);
        assertThrows(ArithmeticException.class, () -> collector.accumulator().accept(partial, 3));
        assertEquals(original, collector.finisher().apply(partial));
        assertThrows(ArithmeticException.class, () -> collector.combiner().apply(partial, other));
        assertEquals(original, collector.finisher().apply(partial));
    }

    @Test
    void integralMeansSurviveOverflowAndCancellationAcrossPartitions() {
        for (final List<Long> values : List.of(List.of(Long.MAX_VALUE, 1L), List.of(Long.MIN_VALUE, -1L),
                List.of(Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, 7L), List.of(Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, -17L),
                List.of((1L << 53) + 1, 0L, 0L))) {
            final BigDecimal total = values.stream().map(BigDecimal::valueOf).reduce(BigDecimal.ZERO, BigDecimal::add);
            final double mean = total.divide(BigDecimal.valueOf(values.size()), MathContext.DECIMAL128).doubleValue();

            assertEquals(mean, values.stream().collect(Collectors.averagingLong(Long::longValue)));
            assertEquals(mean, values.parallelStream().collect(Collectors.averagingLongOrEmpty(Long::longValue)).get());
            assertEquals(mean, values.parallelStream().collect(Collectors.averagingLongOrElseThrow(Long::longValue)));
            assertEquals(mean, Stream.of(values).parallel(2).collect(Collectors.averagingLong(Long::longValue)));
            assertEquals(Tuple.of(mean, (double) Long.MIN_VALUE), values.parallelStream().collect(MoreCollectors.averagingLong(x -> x, x -> Long.MIN_VALUE)));
            assertEquals(Tuple.of((double) Long.MAX_VALUE, mean, (double) Long.MIN_VALUE),
                    values.parallelStream().collect(MoreCollectors.averagingLong(x -> Long.MAX_VALUE, x -> x, x -> Long.MIN_VALUE)));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void largeIntPartitionsPreserveCarriesAndRejectCountOverflow() {
        // Double the partition using an independent copy so the test needs only 63 merges.
        final Collector<Integer, long[], Double> collector = (Collector<Integer, long[], Double>) Collectors.averagingInt(Integer::intValue);
        long[] part = collector.supplier().get();
        collector.accumulator().accept(part, Integer.MAX_VALUE);

        for (int i = 0; i < 62; i++) {
            part = collector.combiner().apply(part, part.clone());
            assertEquals((double) Integer.MAX_VALUE, collector.finisher().apply(part));
        }

        final long[] half = part;
        assertThrows(ArithmeticException.class, () -> collector.combiner().apply(half, half.clone()));
    }

    static java.util.stream.Stream<Arguments> aggregations() {
        return java.util.stream.Stream.of(
                Arguments.of("summingInt/2", MoreCollectors.summingInt((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(10, 20), Tuple.of(0, 0)),
                Arguments.of("summingInt/3", MoreCollectors.summingInt((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v), Tuple.of(10, 20, -10),
                        Tuple.of(0, 0, 0)),
                Arguments.of("summingIntToLong/2", MoreCollectors.summingIntToLong((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(10L, 20L),
                        Tuple.of(0L, 0L)),
                Arguments.of("summingIntToLong/3", MoreCollectors.summingIntToLong((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(10L, 20L, -10L), Tuple.of(0L, 0L, 0L)),
                Arguments.of("summingLong/2", MoreCollectors.summingLong((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(10L, 20L), Tuple.of(0L, 0L)),
                Arguments.of("summingLong/3", MoreCollectors.summingLong((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(10L, 20L, -10L), Tuple.of(0L, 0L, 0L)),
                Arguments.of("summingDouble/2", MoreCollectors.summingDouble((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(10.0, 20.0), Tuple.of(0.0, 0.0)),
                Arguments.of("summingDouble/3", MoreCollectors.summingDouble((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(10.0, 20.0, -10.0), Tuple.of(0.0, 0.0, 0.0)),
                Arguments.of("summingBigInteger/2",
                        MoreCollectors.summingBigInteger((Integer v) -> BigInteger.valueOf(v), (Integer v) -> BigInteger.valueOf(2 * v)),
                        Tuple.of(BigInteger.valueOf(10), BigInteger.valueOf(20)), Tuple.of(BigInteger.ZERO, BigInteger.ZERO)),
                Arguments.of("summingBigInteger/3",
                        MoreCollectors.summingBigInteger((Integer v) -> BigInteger.valueOf(v), (Integer v) -> BigInteger.valueOf(2 * v),
                                (Integer v) -> BigInteger.valueOf(-1 * v)),
                        Tuple.of(BigInteger.valueOf(10), BigInteger.valueOf(20), BigInteger.valueOf(-10)),
                        Tuple.of(BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO)),
                Arguments.of("summingBigDecimal/2",
                        MoreCollectors.summingBigDecimal((Integer v) -> BigDecimal.valueOf(v), (Integer v) -> BigDecimal.valueOf(2 * v)),
                        Tuple.of(BigDecimal.valueOf(10), BigDecimal.valueOf(20)), Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO)),
                Arguments.of("summingBigDecimal/3",
                        MoreCollectors.summingBigDecimal((Integer v) -> BigDecimal.valueOf(v), (Integer v) -> BigDecimal.valueOf(2 * v),
                                (Integer v) -> BigDecimal.valueOf(-1 * v)),
                        Tuple.of(BigDecimal.valueOf(10), BigDecimal.valueOf(20), BigDecimal.valueOf(-10)),
                        Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)),
                Arguments.of("averagingInt/2", MoreCollectors.averagingInt((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(2.5, 5.0), Tuple.of(0.0, 0.0)),
                Arguments.of("averagingInt/3", MoreCollectors.averagingInt((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(2.5, 5.0, -2.5), Tuple.of(0.0, 0.0, 0.0)),
                Arguments.of("averagingLong/2", MoreCollectors.averagingLong((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(2.5, 5.0), Tuple.of(0.0, 0.0)),
                Arguments.of("averagingLong/3", MoreCollectors.averagingLong((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(2.5, 5.0, -2.5), Tuple.of(0.0, 0.0, 0.0)),
                Arguments.of("averagingDouble/2", MoreCollectors.averagingDouble((Integer v) -> v, (Integer v) -> 2 * v), Tuple.of(2.5, 5.0),
                        Tuple.of(0.0, 0.0)),
                Arguments.of("averagingDouble/3", MoreCollectors.averagingDouble((Integer v) -> v, (Integer v) -> 2 * v, (Integer v) -> -1 * v),
                        Tuple.of(2.5, 5.0, -2.5), Tuple.of(0.0, 0.0, 0.0)),
                Arguments.of("averagingBigInteger/2",
                        MoreCollectors.averagingBigInteger((Integer v) -> BigInteger.valueOf(v), (Integer v) -> BigInteger.valueOf(2 * v)),
                        Tuple.of(new BigDecimal("2.5"), new BigDecimal("5")), Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO)),
                Arguments.of("averagingBigInteger/3",
                        MoreCollectors.averagingBigInteger((Integer v) -> BigInteger.valueOf(v), (Integer v) -> BigInteger.valueOf(2 * v),
                                (Integer v) -> BigInteger.valueOf(-1 * v)),
                        Tuple.of(new BigDecimal("2.5"), new BigDecimal("5"), new BigDecimal("-2.5")),
                        Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)),
                Arguments.of("averagingBigDecimal/2",
                        MoreCollectors.averagingBigDecimal((Integer v) -> BigDecimal.valueOf(v), (Integer v) -> BigDecimal.valueOf(2 * v)),
                        Tuple.of(new BigDecimal("2.5"), new BigDecimal("5")), Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO)),
                Arguments.of("averagingBigDecimal/3",
                        MoreCollectors.averagingBigDecimal((Integer v) -> BigDecimal.valueOf(v), (Integer v) -> BigDecimal.valueOf(2 * v),
                                (Integer v) -> BigDecimal.valueOf(-1 * v)),
                        Tuple.of(new BigDecimal("2.5"), new BigDecimal("5"), new BigDecimal("-2.5")),
                        Tuple.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("aggregations")
    <A, R> void partitionedAggregationMatchesExpectedTotals(String name, Collector<Integer, A, R> collector, R expected, R empty) {
        List<Integer> values = List.of(1, 2, 3, 4);
        for (int split = 0; split <= values.size(); split++) {
            assertEquals(expected, combine(collector, values.subList(0, split), values.subList(split, values.size())), name + ": split=" + split);
        }
        assertEquals(empty, combine(collector, List.of(), List.of()));
        assertEquals(expected, values.parallelStream().collect(collector));
    }

    @Test
    void minMaxCombinesEmptyAndNonemptyPartitionsInEitherOrder() {
        for (List<Integer> values : List.of(List.of(4, 1, 3, 2), List.of(1, 4, 2, 3), List.of(2, 2, 2, 2))) {
            Optional<Pair<Integer, Integer>> expected = Optional
                    .of(Pair.of(values.stream().min(Integer::compare).orElseThrow(), values.stream().max(Integer::compare).orElseThrow()));
            for (int split = 0; split <= values.size(); split++) {
                assertEquals(expected, combine(Collectors.<Integer> minMax(), values.subList(0, split), values.subList(split, values.size())));
            }
        }
        assertEquals(Optional.empty(), combine(Collectors.<Integer> minMax(), List.of(), List.of()));
    }

    @Test
    void fallbackDependsOnBothPartitionsBeingEmpty() {
        Collector<Integer, ?, Integer> collector = Collectors.collectingOrElseGetIfEmpty(Collectors.countingToInt(), () -> -1);
        assertEquals(-1, combine(collector, List.of(), List.of()));
        assertEquals(2, combine(collector, List.of(1, 2), List.of()));
        assertEquals(2, combine(collector, List.of(), List.of(1, 2)));
        assertEquals(3, combine(collector, List.of(1), List.of(2, 3)));
    }

    private static <A, R> R combine(Collector<Integer, A, R> collector, List<Integer> first, List<Integer> second) {
        A left = collector.supplier().get();
        A right = collector.supplier().get();
        first.forEach(value -> collector.accumulator().accept(left, value));
        second.forEach(value -> collector.accumulator().accept(right, value));
        return collector.finisher().apply(collector.combiner().apply(left, right));
    }
}
