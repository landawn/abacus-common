package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;

public class IteratorFloatStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final float[] values = empty ? new float[0] : new float[] { 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final FloatStream stream = arrayBacked ? FloatStream.of(values) : FloatStream.of(com.landawn.abacus.util.FloatIterator.of(values))) {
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
            try (final FloatStream stream = FloatStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final FloatIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextFloat();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals(2, iterator.nextFloat());
                assertEquals(3, iterator.nextFloat());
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
        try (final FloatStream stream = FloatStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return delivered.getAndIncrement();
        }).limit(2)) {
            final FloatIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals(1, iterator.nextFloat());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextFloat);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        final long size = Long.MAX_VALUE;
        final float expected = 7f;
        try (final FloatStream source = FloatStream.repeat(7f, size)) {
            final FloatIteratorEx delegate = source.iteratorEx();
            final long[] advanced = { 0 };
            final FloatIteratorEx guard = new FloatIteratorEx() {
                @Override
                boolean supportsFailureAtomicAdvance() {
                    return delegate.supportsFailureAtomicAdvance();
                }

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public float nextFloat() {
                    // Fail immediately if a regression tries to traverse the huge skipped prefix.
                    assertEquals(size - 1, advanced[0]);
                    return delegate.nextFloat();
                }

                @Override
                public void advance(final long n) {
                    delegate.advance(n);
                    advanced[0] += n;
                }
            };

            try (final FloatStream result = FloatStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                final FloatIteratorEx iterator = result.iteratorEx();
                assertTrue(iterator.hasNext());
                assertEquals(expected, iterator.nextFloat());
                assertFalse(iterator.hasNext());
                assertEquals(size - 1, advanced[0]);
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final FloatStream stream = FloatStream.of(FloatIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return 7f;
        })).limit(1)) {
            final FloatIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextFloat);
            assertTrue(iterator.hasNext());
            assertEquals(7f, iterator.nextFloat());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextFloat);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed FloatStream (IteratorFloatStream) rather than array-backed
    private FloatStream iter(float... values) {
        return FloatStream.of(FloatIterator.of(values));
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Float> result = iter(1.0f, 2.0f, 1.0f, 3.0f).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount(1.0f));
        assertEquals(1, result.getCount(2.0f));
    }

    @Test
    public void testFlatmapCollection() {
        float[] r = iter(1f, 2f).flatmap(f -> java.util.Arrays.asList(f, f * 10f)).toArray();
        assertEquals(4, r.length);
        assertEquals(1f, r[0], 0.0001f);
        assertEquals(10f, r[1], 0.0001f);
        assertEquals(2f, r[2], 0.0001f);
        assertEquals(20f, r[3], 0.0001f);

        // empty stream
        assertEquals(0, iter().flatmap(f -> java.util.Arrays.asList((Float) f)).toArray().length);

        // empty / null collection
        assertEquals(0, iter(1f).flatmap(f -> java.util.Collections.<Float> emptyList()).toArray().length);
        assertEquals(0, iter(1f).flatmap(f -> (java.util.Collection<Float>) null).toArray().length);

        // null elements -> 0f
        float[] withNulls = iter(1f).flatmap(f -> java.util.Arrays.asList((Float) null, 7.5f)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0f, withNulls[0], 0.0001f);
        assertEquals(7.5f, withNulls[1], 0.0001f);
    }

    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Float>> result = iter(1.0f, 2.0f, 3.0f, 4.0f).groupTo(f -> (f % 2 == 0), Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains(1.0f));
        assertTrue(result.get(true).contains(2.0f));
    }

    @Test
    public void testReduce_WithIdentity() {
        float result = iter(1.0f, 2.0f, 3.0f).reduce(0.0f, (a, b) -> a + b);
        assertEquals(6.0f, result, 0.001f);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalFloat result = iter(1.0f, 2.0f, 3.0f).reduce((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals(6.0f, result.get(), 0.001f);
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce((a, b) -> a + b).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalFloat result = iter(3.0f, 1.0f, 4.0f, 2.0f).min();
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.001f);
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalFloat result = iter(3.0f, 1.0f, 4.0f, 2.0f).max();
        assertTrue(result.isPresent());
        assertEquals(4.0f, result.get(), 0.001f);
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalFloat result = iter(3.0f, 1.0f, 4.0f, 2.0f, 5.0f).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(4.0f, result.get(), 0.001f);
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        FloatSummaryStatistics stats = iter(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals(1.0f, stats.getMin(), 0.001f);
        assertEquals(5.0f, stats.getMax(), 0.001f);
        assertEquals(15.0f, stats.getSum(), 0.001f);
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter(1.0f, 2.0f, 3.0f).anyMatch(f -> f > 2.0f));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter(1.0f, 2.0f, 3.0f).anyMatch(f -> f > 10.0f));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter(1.0f, 2.0f, 3.0f).allMatch(f -> f > 0.0f));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter(1.0f, 2.0f, 3.0f).allMatch(f -> f > 1.0f));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter(1.0f, 2.0f, 3.0f).noneMatch(f -> f > 10.0f));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter(1.0f, 2.0f, 3.0f).noneMatch(f -> f > 2.0f));
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalFloat result = iter(1.0f, 5.0f, 2.0f, 3.0f).findLast(f -> f < 3.0f);
        assertTrue(result.isPresent());
        assertEquals(2.0f, result.get(), 0.001f);
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter(1.0f, 2.0f, 3.0f).findLast(f -> f > 10.0f).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10.0f, iter(1.0f, 2.0f, 3.0f, 4.0f).sum(), 0.001f);
        assertEquals(0.0f, iter().sum(), 0.001f);
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter(2.0f, 4.0f).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        float[] data = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        // sorted ascending: kthLargest(1) = last element (5.0)
        assertEquals(5.0f, iter(data).sorted().kthLargest(1).get(), 0.001f);
        // kthLargest(N) = first element (1.0)
        assertEquals(1.0f, iter(data).sorted().kthLargest(5).get(), 0.001f);
        // middle
        assertEquals(3.0f, iter(data).sorted().kthLargest(3).get(), 0.001f);
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get(), 0.001f);
    }

    // Verifies NaN propagates through min()/max() so iterator-backed and array-backed
    // FloatStream behave consistently (and consistently with FloatSummaryStatistics, which
    // accumulates with Math.min/Math.max).
    @Test
    public void testMinMax_NaNPropagation_IteratorVsArray() {
        float[] data = { 1.0f, Float.NaN, 2.0f };

        OptionalFloat iterMin = iter(data).min();
        OptionalFloat iterMax = iter(data).max();
        assertTrue(iterMin.isPresent());
        assertTrue(iterMax.isPresent());
        assertTrue(Float.isNaN(iterMin.get()), "iterator min should be NaN when stream contains NaN");
        assertTrue(Float.isNaN(iterMax.get()), "iterator max should be NaN when stream contains NaN");

        // Array-backed produces NaN for both — iterator-backed must agree.
        OptionalFloat arrMin = FloatStream.of(data).min();
        OptionalFloat arrMax = FloatStream.of(data).max();
        assertEquals(Float.isNaN(arrMin.get()), Float.isNaN(iterMin.get()));
        assertEquals(Float.isNaN(arrMax.get()), Float.isNaN(iterMax.get()));
    }

    @Test
    public void testTop_RejectsNullComparator() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> iter(5f, 2f, 8f).top(2, null));
    }

    @Test
    public void testHugeSelectionSizesDoNotPreallocateRequestedCapacity() {
        assertFalse(iter(1f).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
        assertArrayEquals(new float[] { 1f }, iter(1f).top(Integer.MAX_VALUE).toArray(), 0f);
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final FloatStream stream = iter(1f, 2f, 3f).onEach(value -> seen[0]++).skip(2);
        final FloatIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals(3f, iterator.nextFloat(), 0f);
        assertEquals(3, seen[0]);
        stream.close();
    }

    // ---- perf review 2026-09-26 G098 begin ----

    // G098-02: sorted kthLargest ring buffer wraps with a compare; pins every k against the sorted reference.
    @Test
    public void testKthLargest_sortedRingWrapAllK() {
        final float[] data = new float[37];
        for (int i = 0; i < data.length; i++) {
            data[i] = (i % 5 == 0) ? -0.0f : (i % 11 == 0 ? Float.NaN : ((i * 7) % 23 - 11) * 0.5f);
        }
        final float[] sortedData = data.clone();
        java.util.Arrays.sort(sortedData);

        for (int k = 1; k <= data.length + 2; k++) {
            final OptionalFloat result = iter(data).sorted().kthLargest(k);
            if (k <= data.length) {
                assertEquals(sortedData[data.length - k], result.get(), 0f);
            } else {
                assertFalse(result.isPresent());
            }
        }

        for (int k = 1; k <= 20; k++) {
            final OptionalFloat result = iter(sortedData).sorted().kthLargest(k);
            assertEquals(sortedData[data.length - k], result.get(), 0f);
        }
    }

    // ---- perf review 2026-09-26 G098 end ----

    // ---- deep review 2026-11-02 G124 begin ----

    // G124-01 (pin): top(n) with the natural comparator rejects candidates by a primitive Float.compare (the same total order
    // as the comparator, NaN largest, -0.0 below 0.0); the result (incl. its element order and the sign of zeros) must equal
    // the generic comparator path, for NaN/-0.0/infinity mixes, duplicates and every n around the size.
    @Test
    public void testTop_naturalOrderMatchesComparatorPath() {
        final float[][] inputs = { {}, { 7f }, { -0.0f }, { 0.0f, -0.0f }, { -0.0f, 0.0f, -0.0f, 0.0f }, { Float.NaN, Float.NaN, 1f },
                { 3f, Float.NaN, -0.0f, Float.NEGATIVE_INFINITY, 0.0f, Float.POSITIVE_INFINITY, Float.NaN, -1f, Float.MAX_VALUE, -0.0f, Float.MIN_VALUE, 0.0f,
                        -Float.MAX_VALUE, 2.5f, 3f, -Float.MIN_VALUE },
                { 5f, 1f, 9f, -3f, 1000f, 7f, 9f, -1000f, 2f, 8f, 6f, 4f, 1000f, 3f, -7f, 11f, 12f, 13f, 0f, 14f },
                { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f, 12f, 13f, 14f, 15f, 16f, 17f, 18f, 19f },
                { 19f, 18f, 17f, 16f, 15f, 14f, 13f, 12f, 11f, 10f, 9f, 8f, 7f, 6f, 5f, 4f, 3f, 2f, 1f } };

        for (final float[] input : inputs) {
            for (int n = 1; n <= input.length + 2; n++) {
                final float[] expected = iter(input).top(n, (a, b) -> Float.compare(a, b)).toArray();
                final float[] actual = iter(input).top(n).toArray();
                // assertArrayEquals(float[], float[]) compares bit patterns: -0.0 != 0.0, NaN == NaN
                assertArrayEquals(expected, actual, "n=" + n + ", input=" + java.util.Arrays.toString(input));

                final float[] sortedInput = input.clone();
                java.util.Arrays.sort(sortedInput);
                final float[] sortedActual = actual.clone();
                java.util.Arrays.sort(sortedActual);
                assertArrayEquals(java.util.Arrays.copyOfRange(sortedInput, Math.max(0, input.length - n), input.length), sortedActual);

                assertEquals(Math.max(0, Math.min(n, input.length) - 1), iter(input).top(n).skip(1).count());
            }
        }

        // -0.0 ranks below 0.0, NaN above +infinity
        assertArrayEquals(new float[] { 0.0f }, iter(-0.0f, 0.0f, -0.0f).top(1).toArray());
        assertArrayEquals(new float[] { Float.NaN }, iter(1f, Float.NaN, Float.POSITIVE_INFINITY).top(1).toArray());
    }

    // G124-01 (pin): the natural-order heap survives a failed source read, so a retry resumes with the accepted values.
    @Test
    public void testTop_naturalOrderRetryAfterSourceFailure() {
        final float[] values = { 4f, Float.NaN, 1f, -0.0f, 300f, 0.0f };
        final int[] calls = { 0 };
        final FloatIterator failingOnce = new FloatIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public float nextFloat() {
                if (cursor == 3 && calls[0]++ == 0) {
                    throw new IllegalStateException("source failure");
                }

                return values[cursor++];
            }
        };

        try (FloatStream stream = FloatStream.of(failingOnce).top(2)) {
            final FloatIterator top = stream.iterator();
            assertThrows(IllegalStateException.class, top::hasNext);

            final List<Float> result = new java.util.ArrayList<>();
            while (top.hasNext()) {
                result.add(top.nextFloat());
            }
            result.sort(null);
            assertEquals(java.util.Arrays.asList(300f, Float.NaN), result);
        }
    }

    // ---- deep review 2026-11-02 G124 end ----

    private static IteratorFloatStream it(final float... a) {
        return new IteratorFloatStream(FloatIterator.of(a));
    }

    private static IteratorFloatStream sortedIt(final float... a) {
        return new IteratorFloatStream(FloatIterator.of(a), true, null);
    }

    @Test
    public void testFlatMapWithNullMappedStream() {
        assertArrayEquals(new float[] { 2f, 2f }, it(1f, 2f, 3f).flatMap(x -> x == 2f ? FloatStream.of(x, x) : null).toArray());
    }

    @Test
    public void testToSetAndToMultiset() {
        final Set<Float> set = it(1f, 2f, 2f).toSet();
        assertEquals(2, set.size());
        assertTrue(set.contains(2f));

        final Multiset<Float> ms = it(1f, 2f, 2f).toMultiset();
        assertEquals(2, ms.count(2f));
        assertEquals(1, ms.count(1f));
    }

    @Test
    public void testMaxOnSortedIterator() {
        assertEquals(3f, sortedIt(1f, 2f, 3f).max().get());
    }

    @Test
    public void testFindLastOnEmpty() {
        assertFalse(it().findLast(x -> true).isPresent());
    }

    @Test
    public void testAsDoubleStreamAdvance() {
        final DoubleIteratorEx iter = it(1f, 2f, 3f).asDoubleStream().iteratorEx();
        iter.advance(2);
        assertEquals(3d, iter.nextDouble());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testAppendIfEmptyIteratorPaths() {
        final FloatIteratorEx iter = it().appendIfEmpty(() -> FloatStream.of(7f, 8f, 9f)).iteratorEx();
        assertEquals(7f, iter.nextFloat());
        iter.advance(0);
        iter.advance(1);
        assertEquals(9f, iter.nextFloat());
        assertFalse(iter.hasNext());

        final FloatIteratorEx iter2 = it().appendIfEmpty(() -> FloatStream.of(7f, 8f, 9f)).iteratorEx();
        iter2.advance(2);
        assertEquals(9f, iter2.nextFloat());
    }

    @Test
    public void testIfEmptyIteratorPaths() {
        final int[] runs = { 0 };
        final FloatIteratorEx iter = it(1f, 2f, 3f, 4f).ifEmpty(() -> runs[0]++).iteratorEx();
        assertEquals(1f, iter.nextFloat());
        iter.advance(0);
        iter.advance(1);
        assertEquals(3f, iter.nextFloat());

        final FloatIteratorEx iter2 = it(1f, 2f, 3f).ifEmpty(() -> runs[0]++).iteratorEx();
        iter2.advance(2);
        assertEquals(3f, iter2.nextFloat());
        assertFalse(iter2.hasNext());
        assertEquals(0, runs[0]);

        final FloatIteratorEx iter3 = it().ifEmpty(() -> runs[0]++).iteratorEx();
        iter3.advance(1);
        assertFalse(iter3.hasNext());
        assertEquals(1, runs[0]);
    }

    @Test
    public void testIsEmpty() {
        assertTrue(it().isEmpty());
        assertFalse(it(1f).isEmpty());
    }

    @Test
    public void testKthLargestMinHeapEdgeCases() {
        // Primitive min-heap (k >= 2) total ordering with NaN, +/-Infinity, +0.0f, and -0.0f
        final float[] special = { -0.0f, 1.0f, Float.NEGATIVE_INFINITY, Float.NaN, 0.0f, Float.POSITIVE_INFINITY, Float.NaN };
        // Sorted by Float.compare ascending: [-Inf, -0.0f, +0.0f, 1.0f, +Inf, NaN, NaN]
        assertTrue(Float.isNaN(it(special).kthLargest(1).get()));
        assertTrue(Float.isNaN(it(special).kthLargest(2).get()));
        assertEquals(Float.POSITIVE_INFINITY, it(special).kthLargest(3).get(), 0.0f);
        assertEquals(1.0f, it(special).kthLargest(4).get(), 0.0f);
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(it(special).kthLargest(5).get()));
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(it(special).kthLargest(6).get()));
        assertEquals(Float.NEGATIVE_INFINITY, it(special).kthLargest(7).get(), 0.0f);
        assertFalse(it(special).kthLargest(8).isPresent());

        // Heap array growth past initial capacity 16 (k > 16) with negative values
        final int n = 80;
        final float[] values = new float[n];
        for (int i = 0; i < n; i++) {
            values[i] = ((i * 37) % n) - 40.5f;
        }
        final float[] sorted = values.clone();
        java.util.Arrays.sort(sorted);

        assertEquals(sorted[n - 25], it(values).kthLargest(25).get(), 0.0f);
        assertEquals(sorted[n - 17], it(values).kthLargest(17).get(), 0.0f);
        assertEquals(sorted[0], it(values).kthLargest(n).get(), 0.0f);

        // Unsorted size < k (both size < 16 and size > 16)
        assertFalse(it(3.0f, 1.0f, 2.0f).kthLargest(5).isPresent());
        assertFalse(it(values).kthLargest(n + 1).isPresent());
    }

    @Test
    public void testFlatMapArrayAndTopCloseResourceAndParallelEarlyClose() {
        try (final FloatStream stream = it(1.0f, 2.0f, 3.0f).flatMapArray(f -> new float[] { f, f * 10.0f })) {
            final FloatIteratorEx iter = stream.iteratorEx();
            assertEquals(1.0f, iter.nextFloat(), 0.0f);
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextFloat);
        }

        try (final FloatStream stream = it(5.0f, 1.0f, 4.0f, 2.0f, 3.0f).top(3)) {
            final FloatIteratorEx iter = stream.iteratorEx();
            assertTrue(iter.hasNext());
            iter.nextFloat();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextFloat);
            assertEquals(0L, iter.count());
            assertArrayEquals(new float[0], iter.toArray(), 0.0f);
            assertTrue(iter.toList().isEmpty());
            iter.advance(1);
        }

        final float[] data = new float[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        // Stress loop: an early close (limit(1)) with parallel workers downstream must neither throw nor hang; the
        // element returned is whichever a worker delivered first, so only the count is asserted.
        for (int round = 0; round < 10; round++) {
            final float[] fmRes = it(data).flatMapArray(f -> new float[] { f, f + 0.5f, f + 1.0f }).parallel(4).filter(f -> f >= 0).limit(1).toArray();
            assertEquals(1, fmRes.length);

            final float[] topRes = it(data).top(60).parallel(4).filter(f -> f >= 0).limit(1).toArray();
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
        final float[] sortedValues = { 1f, 1f, 2f, 4f, 6f, 6f, 8f, 9f, 9f, 9f, 11f, 12f, 14f, 16f };

        for (int n = 1; n <= sortedValues.length + 1; n++) {
            final float[] expected = new IteratorFloatStream(FloatIterator.of(sortedValues), true, null).top(n, (a, b) -> Float.compare(a, b)).toArray();
            final float[] actual = new IteratorFloatStream(FloatIterator.of(sortedValues), true, null).top(n, java.util.Comparator.naturalOrder()).toArray();

            assertArrayEquals(expected, actual, 0.0f, "n=" + n);
        }

        assertArrayEquals(new float[] { 9f, 11f, 14f, 12f, 16f },
                new IteratorFloatStream(FloatIterator.of(sortedValues), true, null).top(5, java.util.Comparator.naturalOrder()).toArray(), 0.0f);
    }

    @Test
    public void testTopZeroSortedTopPartialSortedToSetAndKthLargestMax() {
        try (FloatStream emptyTop = new IteratorFloatStream(FloatIterator.of(3f, 1f), false, null).top(0)) {
            assertTrue(emptyTop.isSorted());
            assertEquals(0, emptyTop.count());
        }

        assertArrayEquals(new float[] { 1f, 2f, 3f }, new IteratorFloatStream(FloatIterator.of(1f, 2f, 3f), true, null).top(10).toArray(), 0.0f);
        assertEquals(3L, new IteratorFloatStream(FloatIterator.of(3f, 1f, 2f), false, null).top(10).count());

        final Set<Float> set = new IteratorFloatStream(FloatIterator.of(-1.5f, -1.5f, -0.0f, -0.0f, 0.0f, 0.0f, 2.5f, Float.NaN, Float.NaN), true, null)
                .toSet();
        assertEquals(Set.of(-1.5f, -0.0f, 0.0f, 2.5f, Float.NaN), set);

        assertFalse(new IteratorFloatStream(FloatIterator.of(1f, 2f), true, null).kthLargest(Integer.MAX_VALUE).isPresent());
        assertFalse(new IteratorFloatStream(FloatIterator.of(2f, 1f), false, null).kthLargest(Integer.MAX_VALUE).isPresent());
    }
}
