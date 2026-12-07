package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.OptionalDouble;

public class IteratorDoubleStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final double[] values = empty ? new double[0] : new double[] { 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final DoubleStream stream = arrayBacked ? DoubleStream.of(values) : DoubleStream.of(com.landawn.abacus.util.DoubleIterator.of(values))) {
                    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> stream.groupTo(value -> value, null, () -> {
                        factoryCalls.incrementAndGet();
                        return new java.util.HashMap<>();
                    }));
                    org.junit.jupiter.api.Assertions.assertEquals(0, factoryCalls.get());
                }
            }
        }
    }

    @Test
    public void testSkipPreservesProgressWhenSupplierFailsBeforeProducingValue() {
        for (final int entryPoint : new int[] { 0, 1, 2, 3, 4 }) {
            final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
            final java.util.concurrent.atomic.AtomicInteger delivered = new java.util.concurrent.atomic.AtomicInteger();
            try (final DoubleStream stream = DoubleStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final DoubleIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextDouble();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals(2, iterator.nextDouble());
                assertEquals(3, iterator.nextDouble());
                assertFalse(iterator.hasNext());
                assertEquals(5, attempts.get());
                assertEquals(4, delivered.get());
            }
        }
    }

    @Test
    public void testLimitAdvancePreservesQuotaAfterSourceFailure() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger delivered = new java.util.concurrent.atomic.AtomicInteger();
        try (final DoubleStream stream = DoubleStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return delivered.getAndIncrement();
        }).limit(2)) {
            final DoubleIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals(1, iterator.nextDouble());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextDouble);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        final long size = Long.MAX_VALUE;
        final double expected = 7d;
        try (final DoubleStream source = DoubleStream.repeat(7d, size)) {
            final DoubleIteratorEx delegate = source.iteratorEx();
            final long[] advanced = { 0 };
            final DoubleIteratorEx guard = new DoubleIteratorEx() {
                @Override
                boolean supportsFailureAtomicAdvance() {
                    return delegate.supportsFailureAtomicAdvance();
                }

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public double nextDouble() {
                    // Fail immediately if a regression tries to traverse the huge skipped prefix.
                    assertEquals(size - 1, advanced[0]);
                    return delegate.nextDouble();
                }

                @Override
                public void advance(final long n) {
                    delegate.advance(n);
                    advanced[0] += n;
                }
            };

            try (final DoubleStream result = DoubleStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                final DoubleIteratorEx iterator = result.iteratorEx();
                assertTrue(iterator.hasNext());
                assertEquals(expected, iterator.nextDouble());
                assertFalse(iterator.hasNext());
                assertEquals(size - 1, advanced[0]);
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final DoubleStream stream = DoubleStream.of(DoubleIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return 7d;
        })).limit(1)) {
            final DoubleIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextDouble);
            assertTrue(iterator.hasNext());
            assertEquals(7d, iterator.nextDouble());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextDouble);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed DoubleStream (IteratorDoubleStream) rather than array-backed
    private DoubleStream iter(double... values) {
        return DoubleStream.of(DoubleIterator.of(values));
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final java.util.concurrent.atomic.AtomicInteger closeCount = new java.util.concurrent.atomic.AtomicInteger();
        final DoubleStream source = iter(1d, 2d, 3d).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Double> result = iter(1.0, 2.0, 1.0, 3.0).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount(1.0));
        assertEquals(1, result.getCount(2.0));
    }

    @Test
    public void testFlatmapCollection() {
        double[] r = iter(1.0, 2.0).flatmap(d -> java.util.Arrays.asList(d, d * 10)).toArray();
        assertEquals(4, r.length);
        assertEquals(1.0, r[0], 0.0001);
        assertEquals(10.0, r[1], 0.0001);
        assertEquals(2.0, r[2], 0.0001);
        assertEquals(20.0, r[3], 0.0001);

        // empty stream
        assertEquals(0, iter().flatmap(d -> java.util.Arrays.asList((Double) d)).toArray().length);

        // empty / null collection
        assertEquals(0, iter(1.0).flatmap(d -> java.util.Collections.<Double> emptyList()).toArray().length);
        assertEquals(0, iter(1.0).flatmap(d -> (java.util.Collection<Double>) null).toArray().length);

        // null elements -> 0d
        double[] withNulls = iter(1.0).flatmap(d -> java.util.Arrays.asList((Double) null, 7.5)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0.0, withNulls[0], 0.0001);
        assertEquals(7.5, withNulls[1], 0.0001);
    }

    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Double>> result = iter(1.0, 2.0, 3.0, 4.0).groupTo(d -> (d % 2 == 0), Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains(1.0));
        assertTrue(result.get(true).contains(2.0));
    }

    @Test
    public void testReduce_WithIdentity() {
        double result = iter(1.0, 2.0, 3.0).reduce(0.0, (a, b) -> a + b);
        assertEquals(6.0, result, 0.001);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalDouble result = iter(1.0, 2.0, 3.0).reduce((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals(6.0, result.getAsDouble(), 0.001);
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce((a, b) -> a + b).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalDouble result = iter(3.0, 1.0, 4.0, 2.0).min();
        assertTrue(result.isPresent());
        assertEquals(1.0, result.getAsDouble(), 0.001);
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalDouble result = iter(3.0, 1.0, 4.0, 2.0).max();
        assertTrue(result.isPresent());
        assertEquals(4.0, result.getAsDouble(), 0.001);
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalDouble result = iter(3.0, 1.0, 4.0, 2.0, 5.0).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(4.0, result.getAsDouble(), 0.001);
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        DoubleSummaryStatistics stats = iter(1.0, 2.0, 3.0, 4.0, 5.0).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals(1.0, stats.getMin(), 0.001);
        assertEquals(5.0, stats.getMax(), 0.001);
        assertEquals(15.0, stats.getSum(), 0.001);
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter(1.0, 2.0, 3.0).anyMatch(d -> d > 2.0));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter(1.0, 2.0, 3.0).anyMatch(d -> d > 10.0));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter(1.0, 2.0, 3.0).allMatch(d -> d > 0.0));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter(1.0, 2.0, 3.0).allMatch(d -> d > 1.0));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter(1.0, 2.0, 3.0).noneMatch(d -> d > 10.0));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter(1.0, 2.0, 3.0).noneMatch(d -> d > 2.0));
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalDouble result = iter(1.0, 5.0, 2.0, 3.0).findLast(d -> d < 3.0);
        assertTrue(result.isPresent());
        assertEquals(2.0, result.getAsDouble(), 0.001);
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter(1.0, 2.0, 3.0).findLast(d -> d > 10.0).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10.0, iter(1.0, 2.0, 3.0, 4.0).sum(), 0.001);
        assertEquals(0.0, iter().sum(), 0.001);
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter(2.0, 4.0).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        double[] data = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        // sorted ascending: kthLargest(1) = last element (5.0)
        assertEquals(5.0, iter(data).sorted().kthLargest(1).get(), 0.001);
        // kthLargest(N) = first element (1.0)
        assertEquals(1.0, iter(data).sorted().kthLargest(5).get(), 0.001);
        // middle
        assertEquals(3.0, iter(data).sorted().kthLargest(3).get(), 0.001);
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get(), 0.001);
    }

    // Verifies NaN propagates through min()/max() so iterator-backed and array-backed
    // DoubleStream behave consistently (and consistently with java.util.stream.DoubleStream
    // and DoubleSummaryStatistics, which use Math.min/Math.max).
    @Test
    public void testMinMax_NaNPropagation_IteratorVsArray() {
        double[] data = { 1.0, Double.NaN, 2.0 };

        OptionalDouble iterMin = iter(data).min();
        OptionalDouble iterMax = iter(data).max();
        assertTrue(iterMin.isPresent());
        assertTrue(iterMax.isPresent());
        assertTrue(Double.isNaN(iterMin.getAsDouble()), "iterator min should be NaN when stream contains NaN");
        assertTrue(Double.isNaN(iterMax.getAsDouble()), "iterator max should be NaN when stream contains NaN");

        // Array-backed produces NaN for both — iterator-backed must agree.
        OptionalDouble arrMin = DoubleStream.of(data).min();
        OptionalDouble arrMax = DoubleStream.of(data).max();
        assertEquals(Double.isNaN(arrMin.getAsDouble()), Double.isNaN(iterMin.getAsDouble()));
        assertEquals(Double.isNaN(arrMax.getAsDouble()), Double.isNaN(iterMax.getAsDouble()));
    }

    @Test
    public void testTop_RejectsNullComparator() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> iter(5.0, 2.0, 8.0).top(2, null));
    }

    @Test
    public void testHugeSelectionSizesDoNotPreallocateRequestedCapacity() {
        assertFalse(iter(1d).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
        assertArrayEquals(new double[] { 1d }, iter(1d).top(Integer.MAX_VALUE).toArray(), 0d);
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final DoubleStream stream = iter(1d, 2d, 3d).onEach(value -> seen[0]++).skip(2);
        final DoubleIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals(3d, iterator.nextDouble(), 0d);
        assertEquals(3, seen[0]);
        stream.close();
    }

    // ---- perf review 2026-09-26 G098 begin ----

    // G098-02: sorted kthLargest ring buffer wraps with a compare; pins every k against the sorted reference.
    @Test
    public void testKthLargest_sortedRingWrapAllK() {
        final double[] data = new double[37];
        for (int i = 0; i < data.length; i++) {
            data[i] = (i % 5 == 0) ? -0.0 : (i % 11 == 0 ? Double.NaN : ((i * 7) % 23 - 11) * 0.5);
        }
        final double[] sortedData = data.clone();
        java.util.Arrays.sort(sortedData);

        for (int k = 1; k <= data.length + 2; k++) {
            final OptionalDouble result = iter(data).sorted().kthLargest(k);
            if (k <= data.length) {
                assertEquals(sortedData[data.length - k], result.get(), 0d);
            } else {
                assertFalse(result.isPresent());
            }
        }

        for (int k = 1; k <= 20; k++) {
            final OptionalDouble result = iter(sortedData).sorted().kthLargest(k);
            assertEquals(sortedData[data.length - k], result.get(), 0d);
        }
    }

    // ---- perf review 2026-09-26 G098 end ----

    // ---- deep review 2026-11-02 G124 begin ----

    // G124-01 (pin): top(n) with the natural comparator rejects candidates by a primitive Double.compare (the same total order
    // as the comparator, NaN largest, -0.0 below 0.0); the result (incl. its element order and the sign of zeros) must equal
    // the generic comparator path, for NaN/-0.0/infinity mixes, duplicates and every n around the size.
    @Test
    public void testTop_naturalOrderMatchesComparatorPath() {
        final double[][] inputs = { {}, { 7d }, { -0.0d }, { 0.0d, -0.0d }, { -0.0d, 0.0d, -0.0d, 0.0d }, { Double.NaN, Double.NaN, 1d },
                { 3d, Double.NaN, -0.0d, Double.NEGATIVE_INFINITY, 0.0d, Double.POSITIVE_INFINITY, Double.NaN, -1d, Double.MAX_VALUE, -0.0d, Double.MIN_VALUE,
                        0.0d, -Double.MAX_VALUE, 2.5d, 3d, -Double.MIN_VALUE },
                { 5d, 1d, 9d, -3d, 1000d, 7d, 9d, -1000d, 2d, 8d, 6d, 4d, 1000d, 3d, -7d, 11d, 12d, 13d, 0d, 14d },
                { 1d, 2d, 3d, 4d, 5d, 6d, 7d, 8d, 9d, 10d, 11d, 12d, 13d, 14d, 15d, 16d, 17d, 18d, 19d },
                { 19d, 18d, 17d, 16d, 15d, 14d, 13d, 12d, 11d, 10d, 9d, 8d, 7d, 6d, 5d, 4d, 3d, 2d, 1d } };

        for (final double[] input : inputs) {
            for (int n = 1; n <= input.length + 2; n++) {
                final double[] expected = iter(input).top(n, (a, b) -> Double.compare(a, b)).toArray();
                final double[] actual = iter(input).top(n).toArray();
                // assertArrayEquals(double[], double[]) compares bit patterns: -0.0 != 0.0, NaN == NaN
                assertArrayEquals(expected, actual, "n=" + n + ", input=" + java.util.Arrays.toString(input));

                final double[] sortedInput = input.clone();
                java.util.Arrays.sort(sortedInput);
                final double[] sortedActual = actual.clone();
                java.util.Arrays.sort(sortedActual);
                assertArrayEquals(java.util.Arrays.copyOfRange(sortedInput, Math.max(0, input.length - n), input.length), sortedActual);

                assertEquals(Math.max(0, Math.min(n, input.length) - 1), iter(input).top(n).skip(1).count());
            }
        }

        // -0.0 ranks below 0.0, NaN above +infinity
        assertArrayEquals(new double[] { 0.0d }, iter(-0.0d, 0.0d, -0.0d).top(1).toArray());
        assertArrayEquals(new double[] { Double.NaN }, iter(1d, Double.NaN, Double.POSITIVE_INFINITY).top(1).toArray());
    }

    // G124-01 (pin): the natural-order heap survives a failed source read, so a retry resumes with the accepted values.
    @Test
    public void testTop_naturalOrderRetryAfterSourceFailure() {
        final double[] values = { 4d, Double.NaN, 1d, -0.0d, 300d, 0.0d };
        final int[] calls = { 0 };
        final DoubleIterator failingOnce = new DoubleIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public double nextDouble() {
                if (cursor == 3 && calls[0]++ == 0) {
                    throw new IllegalStateException("source failure");
                }

                return values[cursor++];
            }
        };

        try (DoubleStream stream = DoubleStream.of(failingOnce).top(2)) {
            final DoubleIterator top = stream.iterator();
            assertThrows(IllegalStateException.class, top::hasNext);

            final List<Double> result = new java.util.ArrayList<>();
            while (top.hasNext()) {
                result.add(top.nextDouble());
            }
            result.sort(null);
            assertEquals(java.util.Arrays.asList(300d, Double.NaN), result);
        }
    }

    // ---- deep review 2026-11-02 G124 end ----

    private static IteratorDoubleStream of2(final double... a) {
        return new IteratorDoubleStream(DoubleIterator.of(a));
    }

    @Test
    public void testFlatMapWithNullMappedStream() {
        assertArrayEquals(new double[] { 1, 1, 3, 3 }, of2(1, 2, 3).flatMap(x -> x == 2 ? null : DoubleStream.of(x, x)).toArray(), 0.0);
    }

    @Test
    public void testToSet() {
        final Set<Double> set = of2(1, 2, 2).toSet();
        assertEquals(2, set.size());
        assertTrue(set.contains(2.0));
    }

    @Test
    public void testSortedMax() {
        assertEquals(3.0, new IteratorDoubleStream(DoubleIterator.of(1, 2, 3), true, null).max().getAsDouble(), 0.0);
    }

    @Test
    public void testFindLastOnEmpty() {
        assertFalse(of2().findLast(x -> true).isPresent());
    }

    @Test
    public void testToJdkStreamWithoutCloseHandlers() {
        assertEquals(6.0, of2(1, 2, 3).toJdkStream().sum(), 0.0);
    }

    @Test
    public void testIsEmpty() {
        assertTrue(of2().isEmpty());
        assertFalse(of2(1).isEmpty());
    }

    @Test
    public void testIfEmptyIteratorPaths() {
        final AtomicInteger calls = new AtomicInteger();

        final DoubleIteratorEx it1 = of2(5, 6).ifEmpty(calls::incrementAndGet).iteratorEx();
        assertEquals(5.0, it1.nextDouble(), 0.0);

        final DoubleIteratorEx it2 = of2(1, 2, 3).ifEmpty(calls::incrementAndGet).iteratorEx();
        it2.advance(0);
        it2.advance(2);
        assertEquals(3.0, it2.nextDouble(), 0.0);
        assertFalse(it2.hasNext());
        assertEquals(0, calls.get());
    }

    @Test
    public void testKthLargestMinHeapEdgeCases() {
        // Primitive min-heap (k >= 2) total ordering with NaN, +/-Infinity, +0.0d, and -0.0d
        final double[] special = { -0.0d, 1.0d, Double.NEGATIVE_INFINITY, Double.NaN, 0.0d, Double.POSITIVE_INFINITY, Double.NaN };
        // Sorted by Double.compare ascending: [-Inf, -0.0, +0.0, 1.0, +Inf, NaN, NaN]
        assertTrue(Double.isNaN(of2(special).kthLargest(1).get()));
        assertTrue(Double.isNaN(of2(special).kthLargest(2).get()));
        assertEquals(Double.POSITIVE_INFINITY, of2(special).kthLargest(3).get(), 0.0);
        assertEquals(1.0d, of2(special).kthLargest(4).get(), 0.0);
        assertEquals(Double.doubleToRawLongBits(0.0d), Double.doubleToRawLongBits(of2(special).kthLargest(5).get()));
        assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(of2(special).kthLargest(6).get()));
        assertEquals(Double.NEGATIVE_INFINITY, of2(special).kthLargest(7).get(), 0.0);
        assertFalse(of2(special).kthLargest(8).isPresent());

        // Heap array growth past initial capacity 16 (k > 16) with duplicates and negative values
        final int n = 80;
        final double[] values = new double[n];
        for (int i = 0; i < n; i++) {
            values[i] = ((i * 37) % n) - 40.5;
        }
        final double[] sorted = values.clone();
        java.util.Arrays.sort(sorted);

        assertEquals(sorted[n - 25], of2(values).kthLargest(25).get(), 0.0);
        assertEquals(sorted[n - 17], of2(values).kthLargest(17).get(), 0.0);
        assertEquals(sorted[0], of2(values).kthLargest(n).get(), 0.0);

        // Unsorted size < k (both size < 16 and size > 16)
        assertFalse(of2(3.0, 1.0, 2.0).kthLargest(5).isPresent());
        assertFalse(of2(values).kthLargest(n + 1).isPresent());
    }

    @Test
    public void testFlatMapArrayAndTopCloseResourceAndParallelEarlyClose() {
        try (final DoubleStream stream = of2(1.0, 2.0, 3.0).flatMapArray(d -> new double[] { d, d * 10.0 })) {
            final DoubleIteratorEx iter = stream.iteratorEx();
            assertEquals(1.0, iter.nextDouble(), 0.0);
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextDouble);
        }

        try (final DoubleStream stream = of2(5.0, 1.0, 4.0, 2.0, 3.0).top(3)) {
            final DoubleIteratorEx iter = stream.iteratorEx();
            assertTrue(iter.hasNext());
            iter.nextDouble();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextDouble);
            assertEquals(0L, iter.count());
            assertArrayEquals(new double[0], iter.toArray(), 0.0);
            assertTrue(iter.toList().isEmpty());
            iter.advance(1);
        }

        final double[] data = new double[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        // Stress loop: an early close (limit(1)) with parallel workers downstream must neither throw nor hang; the
        // element returned is whichever a worker delivered first, so only the count is asserted.
        for (int round = 0; round < 10; round++) {
            final double[] fmRes = of2(data).flatMapArray(d -> new double[] { d, d + 0.5, d + 1.0 }).parallel(4).filter(d -> d >= 0).limit(1).toArray();
            assertEquals(1, fmRes.length);

            final double[] topRes = of2(data).top(60).parallel(4).filter(d -> d >= 0).limit(1).toArray();
            assertEquals(1, topRes.length);
        }
    }

    /**
     * Round 3 (owner-approved revert to r144): on a sorted stream, {@code top(n, Comparator.naturalOrder())} takes the
     * same heap path as any other non-default comparator, so its element order equals that of an equivalent custom
     * comparator (the pre-round-3 WC returned the sorted tail instead, e.g. [9, 11, 12, 14, 16]).
     */
    @Test
    public void testTopJdkNaturalOrderOnSortedStreamMatchesEquivalentComparatorOrder() {
        final double[] sortedValues = { 1d, 1d, 2d, 4d, 6d, 6d, 8d, 9d, 9d, 9d, 11d, 12d, 14d, 16d };

        for (int n = 1; n <= sortedValues.length + 1; n++) {
            final double[] expected = new IteratorDoubleStream(DoubleIterator.of(sortedValues), true, null).top(n, (a, b) -> Double.compare(a, b)).toArray();
            final double[] actual = new IteratorDoubleStream(DoubleIterator.of(sortedValues), true, null).top(n, java.util.Comparator.naturalOrder()).toArray();

            assertArrayEquals(expected, actual, 0.0d, "n=" + n);
        }

        assertArrayEquals(new double[] { 9d, 11d, 14d, 12d, 16d },
                new IteratorDoubleStream(DoubleIterator.of(sortedValues), true, null).top(5, java.util.Comparator.naturalOrder()).toArray(), 0.0d);
    }

    @Test
    public void testTopZeroSortedTopPartialSortedToSetAndKthLargestMax() {
        try (DoubleStream emptyTop = new IteratorDoubleStream(DoubleIterator.of(3d, 1d), false, null).top(0)) {
            assertTrue(emptyTop.isSorted());
            assertEquals(0, emptyTop.count());
        }

        assertArrayEquals(new double[] { 1d, 2d, 3d }, new IteratorDoubleStream(DoubleIterator.of(1d, 2d, 3d), true, null).top(10).toArray(), 0.0d);
        assertEquals(3L, new IteratorDoubleStream(DoubleIterator.of(3d, 1d, 2d), false, null).top(10).count());

        final Set<Double> set = new IteratorDoubleStream(DoubleIterator.of(-1.5d, -1.5d, -0.0d, -0.0d, 0.0d, 0.0d, 2.5d, Double.NaN, Double.NaN), true, null)
                .toSet();
        assertEquals(Set.of(-1.5d, -0.0d, 0.0d, 2.5d, Double.NaN), set);

        assertFalse(new IteratorDoubleStream(DoubleIterator.of(1d, 2d), true, null).kthLargest(Integer.MAX_VALUE).isPresent());
        assertFalse(new IteratorDoubleStream(DoubleIterator.of(2d, 1d), false, null).kthLargest(Integer.MAX_VALUE).isPresent());
    }
}
