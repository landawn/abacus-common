package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;

public class IteratorLongStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final long[] values = empty ? new long[0] : new long[] { 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final LongStream stream = arrayBacked ? LongStream.of(values) : LongStream.of(com.landawn.abacus.util.LongIterator.of(values))) {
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
            try (final LongStream stream = LongStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final LongIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextLong();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals(2, iterator.nextLong());
                assertEquals(3, iterator.nextLong());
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
        try (final LongStream stream = LongStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return delivered.getAndIncrement();
        }).limit(2)) {
            final LongIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals(1, iterator.nextLong());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextLong);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        for (final boolean range : new boolean[] { false, true }) {
            final long size = Long.MAX_VALUE;
            final long expected = range ? Long.MAX_VALUE - 1 : 7L;
            try (final LongStream source = range ? LongStream.range(0, Long.MAX_VALUE) : LongStream.repeat(7L, size)) {
                final LongIteratorEx delegate = source.iteratorEx();
                final long[] advanced = { 0 };
                final LongIteratorEx guard = new LongIteratorEx() {
                    @Override
                    boolean supportsFailureAtomicAdvance() {
                        return delegate.supportsFailureAtomicAdvance();
                    }

                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public long nextLong() {
                        // Fail immediately if a regression tries to traverse the huge skipped prefix.
                        assertEquals(size - 1, advanced[0]);
                        return delegate.nextLong();
                    }

                    @Override
                    public void advance(final long n) {
                        delegate.advance(n);
                        advanced[0] += n;
                    }
                };

                try (final LongStream result = LongStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                    final LongIteratorEx iterator = result.iteratorEx();
                    assertTrue(iterator.hasNext());
                    assertEquals(expected, iterator.nextLong());
                    assertFalse(iterator.hasNext());
                    assertEquals(size - 1, advanced[0]);
                }
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final LongStream stream = LongStream.of(LongIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return 7L;
        })).limit(1)) {
            final LongIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextLong);
            assertTrue(iterator.hasNext());
            assertEquals(7L, iterator.nextLong());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextLong);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed LongStream (IteratorLongStream) rather than array-backed
    private LongStream iter(long... values) {
        return LongStream.of(LongIterator.of(values));
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final java.util.concurrent.atomic.AtomicInteger closeCount = new java.util.concurrent.atomic.AtomicInteger();
        final LongStream source = iter(1L, 2L, 3L).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testTakeWhile() {
        long[] result = iter(1L, 2L, 5L, 3L).takeWhile(l -> l < 5).toArray();
        assertEquals(2, result.length);
        assertEquals(1L, result[0]);
        assertEquals(2L, result[1]);
    }

    @Test
    public void testFlatmapCollection() {
        long[] r = iter(1L, 2L).flatmap(n -> java.util.Arrays.asList(n, n * 10L)).toArray();
        assertEquals(4, r.length);
        assertEquals(1L, r[0]);
        assertEquals(10L, r[1]);
        assertEquals(2L, r[2]);
        assertEquals(20L, r[3]);

        // empty stream
        assertEquals(0, iter().flatmap(n -> java.util.Arrays.asList((Long) n)).toArray().length);

        // empty / null collection
        assertEquals(0, iter(1L).flatmap(n -> java.util.Collections.<Long> emptyList()).toArray().length);
        assertEquals(0, iter(1L).flatmap(n -> (java.util.Collection<Long>) null).toArray().length);

        // null elements -> 0L
        long[] withNulls = iter(1L).flatmap(n -> java.util.Arrays.asList((Long) null, 9L)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0L, withNulls[0]);
        assertEquals(9L, withNulls[1]);
    }

    // groupTo with map supplier
    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Long>> result = iter(1L, 2L, 3L, 4L).groupTo(l -> (l % 2 == 0), Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains(1L));
        assertTrue(result.get(true).contains(2L));
    }

    @Test
    public void testMapToDouble() {
        double[] result = iter(1L, 2L, 3L).mapToDouble(l -> l * 1.5).toArray();
        assertEquals(3, result.length);
        assertEquals(1.5, result[0], 0.001);
    }

    @Test
    public void testFlatMapToInt() {
        List<Integer> result = iter(1L, 2L, 3L).flatMapToInt(l -> IntStream.of((int) l, (int) (l * 10))).toList();
        assertEquals(6, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(30));
    }

    @Test
    public void testFlatMapToFloat() {
        List<Float> result = iter(1L, 2L).flatMapToFloat(l -> FloatStream.of(l, l + 0.5f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    public void testFlatMapToDouble() {
        List<Double> result = iter(1L, 2L).flatMapToDouble(l -> DoubleStream.of(l, l + 0.5)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testToLongList() {
        com.landawn.abacus.util.LongList result = iter(1L, 2L, 3L).toLongList();
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testToSet() {
        java.util.Set<Long> result = iter(1L, 2L, 1L).toSet();
        assertNotNull(result);
        assertEquals(2, result.size());
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Long> result = iter(1L, 2L, 1L, 3L).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount(1L));
        assertEquals(1, result.getCount(2L));
    }

    @Test
    public void testToMultiset_NoArg() {
        Multiset<Long> result = iter(1L, 2L, 1L).toMultiset();
        assertNotNull(result);
        assertEquals(2, result.getCount(1L));
    }

    @Test
    public void testReduce_WithIdentity() {
        long result = iter(1L, 2L, 3L).reduce(0L, Long::sum);
        assertEquals(6L, result);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalLong result = iter(1L, 2L, 3L).reduce(Long::sum);
        assertTrue(result.isPresent());
        assertEquals(6L, result.get());
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce(Long::sum).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalLong result = iter(3L, 1L, 4L, 2L).min();
        assertTrue(result.isPresent());
        assertEquals(1L, result.get());
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalLong result = iter(3L, 1L, 4L, 2L).max();
        assertTrue(result.isPresent());
        assertEquals(4L, result.get());
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalLong result = iter(3L, 1L, 4L, 2L, 5L).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(4L, result.get());
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10L, iter(1L, 2L, 3L, 4L).sum());
        assertEquals(0L, iter().sum());
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter(2L, 4L).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        LongSummaryStatistics stats = iter(1L, 2L, 3L, 4L, 5L).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals(1L, stats.getMin());
        assertEquals(5L, stats.getMax());
        assertEquals(15L, stats.getSum());
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter(1L, 2L, 3L).anyMatch(l -> l > 2));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter(1L, 2L, 3L).anyMatch(l -> l > 10));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter(1L, 2L, 3L).allMatch(l -> l > 0));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter(1L, 2L, 3L).allMatch(l -> l > 1));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter(1L, 2L, 3L).noneMatch(l -> l > 10));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter(1L, 2L, 3L).noneMatch(l -> l > 2));
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalLong result = iter(1L, 5L, 2L, 3L).findLast(l -> l < 3L);
        assertTrue(result.isPresent());
        assertEquals(2L, result.get());
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter(1L, 2L, 3L).findLast(l -> l > 10L).isPresent());
    }

    @Test
    public void testAsFloatStream() {
        float[] result = iter(1L, 2L, 3L).asFloatStream().toArray();
        assertEquals(3, result.length);
        assertEquals(1.0f, result[0], 0.001f);
    }

    @Test
    public void testAsDoubleStream() {
        double[] result = iter(1L, 2L, 3L).asDoubleStream().toArray();
        assertEquals(3, result.length);
        assertEquals(1.0, result[0], 0.001);
    }

    @Test
    public void testToJdkStream() {
        java.util.stream.LongStream jdk = iter(1L, 2L, 3L).toJdkStream();
        assertNotNull(jdk);
        assertEquals(6L, jdk.sum());
    }

    @Test
    public void testIfEmpty_NotTriggered() {
        boolean[] called = { false };
        iter(1L).ifEmpty(() -> called[0] = true).count();
        assertFalse(called[0]);
    }

    @Test
    public void testIfEmpty_Triggered() {
        boolean[] called = { false };
        iter().ifEmpty(() -> called[0] = true).count();
        assertTrue(called[0]);
    }

    @Test
    public void testIsEmpty_False() {
        assertFalse(iter(1L, 2L).isEmpty());
    }

    @Test
    public void testIsEmpty_True() {
        assertTrue(iter().isEmpty());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        long[] data = { 1L, 2L, 3L, 4L, 5L };
        // sorted ascending: kthLargest(1) = last element (5)
        assertEquals(5L, iter(data).sorted().kthLargest(1).get());
        // kthLargest(N) = first element (1)
        assertEquals(1L, iter(data).sorted().kthLargest(5).get());
        // middle
        assertEquals(3L, iter(data).sorted().kthLargest(3).get());
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get());
    }

    // sum() must wrap on overflow rather than throw, matching documented behavior
    // (see LongStream#sum: "The sum may overflow if the result exceeds Long.MAX_VALUE
    // or is less than Long.MIN_VALUE.") and matching ArrayLongStream#sum behavior.
    @Test
    public void testSum_OverflowWrapsSilently() {
        long expected = Long.MAX_VALUE + 1L; // wraps to Long.MIN_VALUE
        assertEquals(expected, iter(Long.MAX_VALUE, 1L).sum());

        long expected2 = Long.MIN_VALUE - 1L; // wraps to Long.MAX_VALUE
        assertEquals(expected2, iter(Long.MIN_VALUE, -1L).sum());
    }

    @Test
    public void testTop_RejectsNullComparator() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> iter(5L, 2L, 8L).top(2, null));
    }

    @Test
    public void testAverageDoesNotOverflowItsRunningSum() {
        assertEquals(Long.MAX_VALUE, iter(Long.MAX_VALUE, Long.MAX_VALUE).average().getAsDouble());
        assertEquals(0d, iter(Long.MAX_VALUE, Long.MIN_VALUE, 1L).average().getAsDouble());
    }

    @Test
    public void testHugeSelectionSizesDoNotPreallocateRequestedCapacity() {
        assertFalse(iter(1L).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
        assertArrayEquals(new long[] { 1L }, iter(1L).top(Integer.MAX_VALUE).toArray());
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final LongStream stream = iter(1L, 2L, 3L).onEach(value -> seen[0]++).skip(2);
        final LongIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals(3L, iterator.nextLong());
        assertEquals(3, seen[0]);
        stream.close();
    }

    // TODO: Remaining IteratorLongStream anonymous LongIteratorEx coverage is tied to internal iterator wrappers; exercise through public stream APIs when a stable external behavior gap appears.

    // ---- perf review 2026-09-26 G099 begin ----

    private static double g099ExactAverage(final long... values) {
        // deep review 2026-11-27 G24: the reference is the array-backed algorithm (exact total, rounded once after an overflow).
        return com.landawn.abacus.util.N.average(values);
    }

    // G099-05: average() counts long wraps instead of switching to a BigInteger accumulator - same double, bit for bit
    @Test
    public void testAverage_overflowCarryMatchesExactSum() {
        final long max = Long.MAX_VALUE;
        final long min = Long.MIN_VALUE;
        final long[][] cases = { { max, 1 }, { max, 1, -2 }, { max, max, max, min, min, 5 }, { min, -1 }, { min, min, min, 7 }, { min, -1, 2 },
                { max, max, min, min, min, max }, { max - 1, 1, 1, -3 }, { 1L << 62, 1L << 62, 1L << 62, -(1L << 62) }, { max, max, max, max, max, max, max },
                { min, min, min, min, min, min, min }, { 0 }, { 5 }, { -5, 5 } };

        for (final long[] values : cases) {
            assertEquals(g099ExactAverage(values), iter(values).average().getAsDouble(), 0d, java.util.Arrays.toString(values));
        }

        final java.util.Random random = new java.util.Random(20260926L);

        for (int round = 0; round < 200; round++) {
            final long[] values = new long[1 + random.nextInt(300)];

            for (int i = 0; i < values.length; i++) {
                values[i] = round % 3 == 0 ? random.nextLong() : (random.nextBoolean() ? max - random.nextInt(1000) : min + random.nextInt(1000));
            }

            assertEquals(g099ExactAverage(values), iter(values).average().getAsDouble(), 0d, "round=" + round);
        }

        // many wraps in one direction: 10,000 x (MAX_VALUE / 2 + 12345)
        final long[] many = new long[10_000];
        java.util.Arrays.fill(many, max / 2 + 12345);
        assertEquals(g099ExactAverage(many), iter(many).average().getAsDouble(), 0d);
    }

    // G099-07: kthLargest on a sorted stream - ring buffer wrap by compare instead of '%', every size around k
    @Test
    public void testKthLargest_sortedRingBufferWrap() {
        for (final int k : new int[] { 1, 2, 3, 15, 16, 17, 33, Integer.MAX_VALUE }) {
            for (int size = 0; size <= 40; size++) {
                final long[] values = new long[size];
                for (int i = 0; i < size; i++) {
                    values[i] = (i * 7L) % 11 - 5;
                }

                final long[] sorted = values.clone();
                java.util.Arrays.sort(sorted);

                final OptionalLong result = iter(values).sorted().kthLargest(k);

                if (k > size) {
                    assertFalse(result.isPresent(), "k=" + k + ", size=" + size);
                } else {
                    assertEquals(sorted[size - k], result.get(), "k=" + k + ", size=" + size);
                }
            }
        }
    }

    // ---- perf review 2026-09-26 G099 end ----

    // ---- deep review 2026-11-02 G105 begin ----

    // G105-01 (pin): top(n) with the natural comparator rejects candidates by a primitive compare; the result (incl. its
    // element order) must equal the generic comparator path, for edge values, duplicates and every n around the size.
    @Test
    public void testTop_naturalOrderMatchesComparatorPath() {
        final long[][] inputs = { {}, { 7L }, { 3L, 3L, 3L }, { Long.MIN_VALUE, Long.MAX_VALUE, 0L, -1L, 1L, 128L, -129L, Long.MAX_VALUE },
                { 5L, 1L, 9L, -3L, 1000L, 7L, 9L, -1000L, 2L, 8L, 6L, 4L, 1000L, 3L, -7L, 11L, 12L, 13L, 0L, 14L },
                { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L },
                { 19L, 18L, 17L, 16L, 15L, 14L, 13L, 12L, 11L, 10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L } };

        for (final long[] input : inputs) {
            for (int n = 1; n <= input.length + 2; n++) {
                final long[] expected = iter(input).top(n, (a, b) -> Long.compare(a, b)).toArray();
                final long[] actual = iter(input).top(n).toArray();
                assertArrayEquals(expected, actual, "n=" + n + ", input=" + java.util.Arrays.toString(input));

                final long[] sortedInput = input.clone();
                java.util.Arrays.sort(sortedInput);
                final long[] sortedActual = actual.clone();
                java.util.Arrays.sort(sortedActual);
                assertArrayEquals(java.util.Arrays.copyOfRange(sortedInput, Math.max(0, input.length - n), input.length), sortedActual);

                assertEquals(Math.max(0, Math.min(n, input.length) - 1), iter(input).top(n).skip(1).count());
            }
        }
    }

    // G105-01 (pin): the natural-order heap survives a failed source read, so a retry resumes with the accepted values.
    @Test
    public void testTop_naturalOrderRetryAfterSourceFailure() {
        final long[] values = { 4L, 9L, 1L, 7L, 300L, -2L };
        final int[] calls = { 0 };
        final LongIterator failingOnce = new LongIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public long nextLong() {
                if (cursor == 3 && calls[0]++ == 0) {
                    throw new IllegalStateException("source failure");
                }

                return values[cursor++];
            }
        };

        try (LongStream stream = LongStream.of(failingOnce).top(2)) {
            final LongIterator top = stream.iterator();
            assertThrows(IllegalStateException.class, top::hasNext);

            final List<Long> result = new java.util.ArrayList<>();
            while (top.hasNext()) {
                result.add(top.nextLong());
            }
            result.sort(null);
            assertEquals(java.util.Arrays.asList(9L, 300L), result);
        }
    }

    // ---- deep review 2026-11-02 G105 end ----

    private static LongStream iterStream(final long... values) {
        return new IteratorLongStream(LongIteratorEx.of(values));
    }

    @Test
    public void testFlatMapNullMappedStream() {
        assertArrayEquals(new long[] { 1, 3 }, iterStream(1, 2, 3).flatMap(x -> x == 2 ? null : LongStream.of(x)).toArray());
    }

    @Test
    public void testSortedMax() {
        assertEquals(3L, new IteratorLongStream(LongIterator.of(1, 2, 3), true, null).max().getAsLong());
    }

    @Test
    public void testFindLastEmpty() {
        assertFalse(iterStream().findLast(x -> true).isPresent());
    }

    @Test
    public void testAsFloatAndDoubleStreamSkip() {
        assertArrayEquals(new float[] { 3f }, iterStream(1, 2, 3).asFloatStream().skip(2).toArray());
        assertArrayEquals(new double[] { 3d }, iterStream(1, 2, 3).asDoubleStream().skip(2).toArray(), 0d);
    }

    @Test
    public void testIfEmptyIteratorMethods() {
        final AtomicInteger calls = new AtomicInteger();
        final LongIterator iter = iterStream(5, 6, 7).ifEmpty(calls::incrementAndGet).iterator();
        assertEquals(5L, iter.nextLong());
        assertEquals(0, calls.get());

        assertArrayEquals(new long[] { 7 }, iterStream(5, 6, 7).ifEmpty(calls::incrementAndGet).skip(2).toArray());
        assertArrayEquals(new long[] { 5, 6 }, iterStream(5, 6).ifEmpty(calls::incrementAndGet).skip(0).toArray());
        assertEquals(0, calls.get());
    }

    @Test
    public void testKthLargestUnsortedFastPathMinHeapGrowthAndBoundaries() {
        // Normal non-empty unsorted k == 1 fast path, including Long.MIN_VALUE and Long.MAX_VALUE
        assertEquals(42L, iterStream(42L).kthLargest(1).get());
        assertEquals(Long.MAX_VALUE, iterStream(Long.MIN_VALUE, 0L, Long.MAX_VALUE, -1L, 100L).kthLargest(1).get());
        assertEquals(Long.MIN_VALUE, iterStream(Long.MIN_VALUE).kthLargest(1).get());

        // Multi-level sift-down with right-child < left-child comparisons (heap of size k = 7)
        // Initial heap inserts: [1, 10, 2, 20, 15, 5, 3] -> right children (2, 3) are smaller than left children (10, 5)
        final long[] siftRightData = { 1L, 10L, 2L, 20L, 15L, 5L, 3L, 100L, 50L, 4L, 25L, 30L };
        final long[] siftRightSorted = siftRightData.clone();
        java.util.Arrays.sort(siftRightSorted);
        assertEquals(siftRightSorted[siftRightData.length - 7], iterStream(siftRightData).kthLargest(7).get());

        // Heap growth past initial capacity 16 (k > 16) with extremes and duplicates
        final int n = 100;
        final long[] values = new long[n];
        values[0] = Long.MIN_VALUE;
        values[1] = Long.MAX_VALUE;
        values[2] = Long.MIN_VALUE;
        values[3] = Long.MAX_VALUE;
        for (int i = 4; i < n; i++) {
            values[i] = ((i * 53L) % 97L) - 48L;
        }
        final long[] sorted = values.clone();
        java.util.Arrays.sort(sorted);

        assertEquals(sorted[n - 1], iterStream(values).kthLargest(1).get());
        assertEquals(sorted[n - 2], iterStream(values).kthLargest(2).get());
        assertEquals(sorted[n - 17], iterStream(values).kthLargest(17).get());
        assertEquals(sorted[n - 25], iterStream(values).kthLargest(25).get());
        assertEquals(Long.MIN_VALUE, iterStream(values).kthLargest(n).get());

        // Unsorted k > size returns empty
        assertFalse(iterStream(3L, 1L, 2L).kthLargest(5).isPresent());
        assertFalse(iterStream(values).kthLargest(n + 1).isPresent());
    }

    @Test
    public void testFlatMapArrayCloseResourceAndParallelEarlyClose() {
        try (final LongStream stream = iterStream(1L, 2L, 3L).flatMapArray(v -> new long[] { v, v * 10L })) {
            final LongIteratorEx iter = stream.iteratorEx();
            assertEquals(1L, iter.nextLong());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextLong);
        }

        final long[] data = new long[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        for (int round = 0; round < 10; round++) {
            final long[] res = iterStream(data).flatMapArray(v -> new long[] { v, v + 1, v + 2 }).parallel(4).filter(v -> v >= 0).limit(1).toArray();
            assertEquals(1, res.length);

            final long[] resIndirect = iterStream(data).flatMapArray(v -> new long[] { v, v + 1 })
                    .map(v -> v + 10)
                    .parallel(4)
                    .filter(v -> v >= 10)
                    .limit(1)
                    .toArray();
            assertEquals(1, resIndirect.length);
        }
    }

    @Test
    public void testTopCloseResourceAndParallelEarlyClose() {
        try (final LongStream stream = iterStream(5L, 1L, 4L, 2L, 3L).top(3)) {
            final LongIteratorEx iter = stream.iteratorEx();
            assertTrue(iter.hasNext());
            iter.nextLong();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextLong);
            assertEquals(0L, iter.count());
            assertArrayEquals(new long[0], iter.toArray());
            assertTrue(iter.toList().isEmpty());
            iter.advance(1);
        }

        final long[] data = new long[150];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        for (int round = 0; round < 10; round++) {
            final long[] parallelTopRes = iterStream(data).parallel(4).top(100).filter(v -> v >= 0).limit(1).toArray();
            assertEquals(1, parallelTopRes.length);

            final long[] seqThenParallelRes = iterStream(data).top(100).parallel(4).filter(v -> v >= 0).limit(1).toArray();
            assertEquals(1, seqThenParallelRes.length);
        }
    }

    /**
     * Round 3 (owner-approved revert to r144): on a sorted stream, {@code top(n, Comparator.naturalOrder())} takes the
     * same heap path as any other non-default comparator, so its element order equals that of an equivalent custom
     * comparator (the pre-round-3 WC returned the sorted tail instead, e.g. [9, 11, 12, 14, 16]).
     */
    @Test
    public void testTopJdkNaturalOrderOnSortedStreamMatchesEquivalentComparatorOrder() {
        final long[] sortedValues = { 1L, 1L, 2L, 4L, 6L, 6L, 8L, 9L, 9L, 9L, 11L, 12L, 14L, 16L };

        for (int n = 1; n <= sortedValues.length + 1; n++) {
            final long[] expected = new IteratorLongStream(LongIterator.of(sortedValues), true, null).top(n, (a, b) -> Long.compare(a, b)).toArray();
            final long[] actual = new IteratorLongStream(LongIterator.of(sortedValues), true, null).top(n, java.util.Comparator.naturalOrder()).toArray();

            assertArrayEquals(expected, actual, "n=" + n);
        }

        assertArrayEquals(new long[] { 9L, 11L, 14L, 12L, 16L },
                new IteratorLongStream(LongIterator.of(sortedValues), true, null).top(5, java.util.Comparator.naturalOrder()).toArray());
    }

    @Test
    public void testTopZeroSortedTopPartialSortedToSetAndAverageWrapBackToLongRange() {
        try (LongStream emptyTop = new IteratorLongStream(LongIterator.of(3L, 1L), false, null).top(0)) {
            assertTrue(emptyTop.isSorted());
            assertEquals(0, emptyTop.count());
        }

        assertArrayEquals(new long[] { 1L, 2L, 3L }, new IteratorLongStream(LongIterator.of(1L, 2L, 3L), true, null).top(10).toArray());
        assertEquals(3L, new IteratorLongStream(LongIterator.of(3L, 1L, 2L), false, null).top(10).count());

        assertEquals(java.util.Set.of(-1000L, 0L, 500L, Long.MAX_VALUE),
                new IteratorLongStream(LongIterator.of(-1000L, -1000L, 0L, 500L, 500L, Long.MAX_VALUE), true, null).toSet());

        // Partial sum wraps past Long.MAX_VALUE and a later negative element returns carry to 0; exactMean avoids double-rounding.
        assertEquals(6004799503160662.0d,
                new IteratorLongStream(LongIterator.of(Long.MAX_VALUE, 1L, -(Long.MAX_VALUE - ((1L << 54) + 1L))), false, null).average().orElseThrow());

        assertFalse(new IteratorLongStream(LongIterator.of(1L, 2L), true, null).kthLargest(Integer.MAX_VALUE).isPresent());
        assertFalse(new IteratorLongStream(LongIterator.of(2L, 1L), false, null).kthLargest(Integer.MAX_VALUE).isPresent());
    }
}
