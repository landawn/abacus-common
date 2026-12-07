package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;

public class IteratorIntStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final int[] values = empty ? new int[0] : new int[] { 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final IntStream stream = arrayBacked ? IntStream.of(values) : IntStream.of(com.landawn.abacus.util.IntIterator.of(values))) {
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
            try (final IntStream stream = IntStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final IntIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextInt();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals(2, iterator.nextInt());
                assertEquals(3, iterator.nextInt());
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
        try (final IntStream stream = IntStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return delivered.getAndIncrement();
        }).limit(2)) {
            final IntIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals(1, iterator.nextInt());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextInt);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        for (final boolean range : new boolean[] { false, true }) {
            final long size = range ? (long) Integer.MAX_VALUE - Integer.MIN_VALUE : Long.MAX_VALUE;
            final int expected = range ? Integer.MAX_VALUE - 1 : 7;
            try (final IntStream source = range ? IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE) : IntStream.repeat(7, size)) {
                final IntIteratorEx delegate = source.iteratorEx();
                final long[] advanced = { 0 };
                final IntIteratorEx guard = new IntIteratorEx() {
                    @Override
                    boolean supportsFailureAtomicAdvance() {
                        return delegate.supportsFailureAtomicAdvance();
                    }

                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public int nextInt() {
                        // Fail immediately if a regression tries to traverse the huge skipped prefix.
                        assertEquals(size - 1, advanced[0]);
                        return delegate.nextInt();
                    }

                    @Override
                    public void advance(final long n) {
                        delegate.advance(n);
                        advanced[0] += n;
                    }
                };

                try (final IntStream result = IntStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                    final IntIteratorEx iterator = result.iteratorEx();
                    assertTrue(iterator.hasNext());
                    assertEquals(expected, iterator.nextInt());
                    assertFalse(iterator.hasNext());
                    assertEquals(size - 1, advanced[0]);
                }
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final IntStream stream = IntStream.of(IntIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return 7;
        })).limit(1)) {
            final IntIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextInt);
            assertTrue(iterator.hasNext());
            assertEquals(7, iterator.nextInt());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextInt);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed IntStream (IteratorIntStream) rather than array-backed
    private IntStream iter(int... values) {
        return IntStream.of(IntIterator.of(values));
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final java.util.concurrent.atomic.AtomicInteger closeCount = new java.util.concurrent.atomic.AtomicInteger();
        final IntStream source = iter(1, 2, 3).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testTakeWhile() {
        int[] result = iter(1, 2, 5, 3).takeWhile(n -> n < 5).toArray();
        assertEquals(2, result.length);
        assertEquals(1, result[0]);
        assertEquals(2, result[1]);
    }

    @Test
    public void testFlatmapCollection() {
        int[] r = iter(1, 2).flatmap(i -> java.util.Arrays.asList(i, i * 10)).toArray();
        assertEquals(4, r.length);
        assertEquals(1, r[0]);
        assertEquals(10, r[1]);
        assertEquals(2, r[2]);
        assertEquals(20, r[3]);

        // empty stream
        assertEquals(0, iter().flatmap(i -> java.util.Arrays.asList((Integer) i)).toArray().length);

        // empty / null collection
        assertEquals(0, iter(1).flatmap(i -> java.util.Collections.<Integer> emptyList()).toArray().length);
        assertEquals(0, iter(1).flatmap(i -> (java.util.Collection<Integer>) null).toArray().length);

        // null elements -> 0
        int[] withNulls = iter(1).flatmap(i -> java.util.Arrays.asList((Integer) null, 9)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0, withNulls[0]);
        assertEquals(9, withNulls[1]);
    }

    @Test
    public void testToIntList() {
        com.landawn.abacus.util.IntList result = iter(1, 2, 3).toIntList();
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testToSet() {
        java.util.Set<Integer> result = iter(1, 2, 1).toSet();
        assertNotNull(result);
        assertEquals(2, result.size());
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Integer> result = iter(1, 2, 1, 3).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount(1));
        assertEquals(1, result.getCount(2));
    }

    @Test
    public void testToMultiset_NoArg() {
        Multiset<Integer> result = iter(1, 2, 1).toMultiset();
        assertNotNull(result);
        assertEquals(2, result.getCount(1));
    }

    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Integer>> result = iter(1, 2, 3, 4).groupTo(n -> (n % 2 == 0), Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains(1));
        assertTrue(result.get(true).contains(2));
    }

    @Test
    public void testReduce_WithIdentity() {
        int result = iter(1, 2, 3).reduce(0, (a, b) -> a + b);
        assertEquals(6, result);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalInt result = iter(1, 2, 3).reduce((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals(6, result.getAsInt());
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce((a, b) -> a + b).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalInt result = iter(3, 1, 4, 2).min();
        assertTrue(result.isPresent());
        assertEquals(1, result.getAsInt());
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalInt result = iter(3, 1, 4, 2).max();
        assertTrue(result.isPresent());
        assertEquals(4, result.getAsInt());
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalInt result = iter(3, 1, 4, 2, 5).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(4, result.getAsInt());
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10, iter(1, 2, 3, 4).sum());
        assertEquals(0, iter().sum());
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter(2, 4).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        IntSummaryStatistics stats = iter(1, 2, 3, 4, 5).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals(1, stats.getMin());
        assertEquals(5, stats.getMax());
        assertEquals(15, stats.getSum());
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter(1, 2, 3).anyMatch(n -> n > 2));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter(1, 2, 3).anyMatch(n -> n > 10));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter(1, 2, 3).allMatch(n -> n > 0));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter(1, 2, 3).allMatch(n -> n > 1));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter(1, 2, 3).noneMatch(n -> n > 10));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter(1, 2, 3).noneMatch(n -> n > 2));
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalInt result = iter(1, 5, 2, 3).findLast(n -> n < 3);
        assertTrue(result.isPresent());
        assertEquals(2, result.getAsInt());
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter(1, 2, 3).findLast(n -> n > 10).isPresent());
    }

    @Test
    public void testIfEmpty_NotTriggered() {
        boolean[] called = { false };
        iter(1).ifEmpty(() -> called[0] = true).count();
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
        assertFalse(iter(1, 2).isEmpty());
    }

    @Test
    public void testIsEmpty_True() {
        assertTrue(iter().isEmpty());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        int[] data = { 1, 2, 3, 4, 5 };
        // sorted ascending: kthLargest(1) = last element (5)
        assertEquals(5, iter(data).sorted().kthLargest(1).get());
        // kthLargest(N) = first element (1)
        assertEquals(1, iter(data).sorted().kthLargest(5).get());
        // middle
        assertEquals(3, iter(data).sorted().kthLargest(3).get());
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get());
    }

    @Test
    public void testTop_RejectsNullComparator() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> iter(5, 2, 8).top(2, null));
    }

    @Test
    public void testHugeSelectionSizesDoNotPreallocateRequestedCapacity() {
        assertFalse(iter(1).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
        assertArrayEquals(new int[] { 1 }, iter(1).top(Integer.MAX_VALUE).toArray());
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final IntStream stream = iter(1, 2, 3).onEach(value -> seen[0]++).skip(2);
        final IntIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals(3, iterator.nextInt());
        assertEquals(3, seen[0]);
        stream.close();
    }

    @Test
    public void testTopRetriesAfterSourceFailureDuringInit() {
        final java.util.concurrent.atomic.AtomicInteger pulls = new java.util.concurrent.atomic.AtomicInteger();
        final IntIterator src = new IntIterator() {
            @Override
            public boolean hasNext() {
                return pulls.get() < 4;
            }

            @Override
            public int nextInt() {
                final int n = pulls.getAndIncrement();
                if (n == 1) {
                    throw new IllegalStateException("top drain failed");
                }
                if (n == 0) {
                    return 10;
                }
                return n;
            }
        };
        final IntIteratorEx iter = IntStream.of(src).top(2).iteratorEx();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(iter.hasNext());
        final int[] top = iter.toArray();
        assertEquals(2, top.length);
        assertTrue(top[0] == 10 || top[1] == 10);
    }

    // ---- perf review 2026-09-26 G098 begin ----

    // G098-02: sorted kthLargest ring buffer wraps with a compare; pins every k against the sorted reference.
    @Test
    public void testKthLargest_sortedRingWrapAllK() {
        final int[] data = new int[37];
        for (int i = 0; i < data.length; i++) {
            data[i] = (i * 7) % 23 - 11;
        }
        final int[] sortedData = data.clone();
        java.util.Arrays.sort(sortedData);

        for (int k = 1; k <= data.length + 2; k++) {
            final OptionalInt result = iter(data).sorted().kthLargest(k);
            if (k <= data.length) {
                assertEquals(sortedData[data.length - k], result.get());
            } else {
                assertFalse(result.isPresent());
            }
        }

        for (int k = 1; k <= 20; k++) {
            final OptionalInt result = iter(sortedData).sorted().kthLargest(k);
            assertEquals(sortedData[data.length - k], result.get());
        }
    }

    // G098-02: IntStream.range is a sorted IteratorIntStream; kthLargest over a long run wraps the ring many times.
    @Test
    public void testKthLargest_sortedRangeManyWraps() {
        for (final int k : new int[] { 1, 2, 3, 16, 17, 100, 1000 }) {
            assertEquals(10_000 - k, IntStream.range(0, 10_000).kthLargest(k).get());
        }
        assertFalse(IntStream.range(0, 10).kthLargest(11).isPresent());
        assertFalse(IntStream.range(0, 0).kthLargest(1).isPresent());
    }

    // ---- perf review 2026-09-26 G098 end ----

    // ---- deep review 2026-11-02 G124 begin ----

    // G124-01 (pin): top(n) with the natural comparator rejects candidates by a primitive compare; the result (incl. its
    // element order) must equal the generic comparator path, for edge values, duplicates and every n around the size.
    @Test
    public void testTop_naturalOrderMatchesComparatorPath() {
        final int[][] inputs = { {}, { 7 }, { 3, 3, 3 }, { Integer.MIN_VALUE, Integer.MAX_VALUE, 0, -1, 1, 128, -129, Integer.MAX_VALUE },
                { 5, 1, 9, -3, 1000, 7, 9, -1000, 2, 8, 6, 4, 1000, 3, -7, 11, 12, 13, 0, 14 },
                { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19 }, { 19, 18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1 } };

        for (final int[] input : inputs) {
            for (int n = 1; n <= input.length + 2; n++) {
                final int[] expected = iter(input).top(n, (a, b) -> Integer.compare(a, b)).toArray();
                final int[] actual = iter(input).top(n).toArray();
                assertArrayEquals(expected, actual, "n=" + n + ", input=" + java.util.Arrays.toString(input));

                final int[] sortedInput = input.clone();
                java.util.Arrays.sort(sortedInput);
                final int[] sortedActual = actual.clone();
                java.util.Arrays.sort(sortedActual);
                assertArrayEquals(java.util.Arrays.copyOfRange(sortedInput, Math.max(0, input.length - n), input.length), sortedActual);

                assertEquals(Math.max(0, Math.min(n, input.length) - 1), iter(input).top(n).skip(1).count());
            }
        }
    }

    // G124-01 (pin): the natural-order heap survives a failed source read, so a retry resumes with the accepted values.
    @Test
    public void testTop_naturalOrderRetryAfterSourceFailure() {
        final int[] values = { 4, 9, 1, 7, 300, -2 };
        final int[] calls = { 0 };
        final IntIterator failingOnce = new IntIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public int nextInt() {
                if (cursor == 3 && calls[0]++ == 0) {
                    throw new IllegalStateException("source failure");
                }

                return values[cursor++];
            }
        };

        try (IntStream stream = IntStream.of(failingOnce).top(2)) {
            final IntIterator top = stream.iterator();
            assertThrows(IllegalStateException.class, top::hasNext);

            final List<Integer> result = new java.util.ArrayList<>();
            while (top.hasNext()) {
                result.add(top.nextInt());
            }
            result.sort(null);
            assertEquals(java.util.Arrays.asList(9, 300), result);
        }
    }

    // ---- deep review 2026-11-02 G124 end ----

    private static IntStream iterStream(final int... a) {
        return IntStream.of(IntStream.of(a).iterator());
    }

    @Test
    public void testSourceIsIteratorStream() {
        assertTrue(iterStream(1) instanceof IteratorIntStream);
    }

    @Test
    public void testFlatMapNullMappedStream() {
        assertArrayEquals(new int[] { 1, 1, 3, 3 }, iterStream(1, 2, 3).flatMap(x -> x == 2 ? null : IntStream.of(x, x)).toArray());
    }

    @Test
    public void testFlatMapArrayParallel() {
        assertArrayEquals(new int[] { 1, 1, 2, 2 }, iterStream(1, 2).parallel(2).flatMapArray(x -> new int[] { x, x }).sorted().toArray());
    }

    @Test
    public void testFindFirstAndLastEmptyResults() {
        assertFalse(iterStream(1, 2, 3).findFirst(x -> x > 5).isPresent());
        assertFalse(iterStream().findLast(x -> true).isPresent());
    }

    @Test
    public void testAsOtherStreamsAdvance() {
        final LongIteratorEx l = (LongIteratorEx) iterStream(1, 2, 3).asLongStream().iterator();
        l.advance(2);
        assertEquals(3L, l.nextLong());

        final FloatIteratorEx f = (FloatIteratorEx) iterStream(1, 2, 3).asFloatStream().iterator();
        f.advance(1);
        assertEquals(2f, f.nextFloat());

        final DoubleIteratorEx d = (DoubleIteratorEx) iterStream(1, 2, 3).asDoubleStream().iterator();
        d.advance(1);
        assertEquals(2d, d.nextDouble());
    }

    @Test
    public void testToJdkStreamWithoutCloseHandlers() {
        assertEquals(6, iterStream(1, 2, 3).toJdkStream().sum());
    }

    @Test
    public void testIfEmptyNextAndAdvance() {
        final AtomicInteger calls = new AtomicInteger();
        IntIteratorEx it = (IntIteratorEx) iterStream(1, 2, 3).ifEmpty(calls::incrementAndGet).iterator();
        assertEquals(1, it.nextInt());
        assertEquals(0, calls.get());

        it = (IntIteratorEx) iterStream(1, 2, 3).ifEmpty(calls::incrementAndGet).iterator();
        it.advance(0);
        it.advance(2);
        assertEquals(3, it.nextInt());
        assertFalse(it.hasNext());

        it = (IntIteratorEx) iterStream().ifEmpty(calls::incrementAndGet).iterator();
        it.advance(1);
        assertFalse(it.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testKthLargestMinHeapGrowthAndBoundaries() {
        // Normal non-empty unsorted k == 1 fast path, including Integer.MIN_VALUE and Integer.MAX_VALUE
        assertEquals(42, iterStream(42).kthLargest(1).get());
        assertEquals(Integer.MAX_VALUE, iterStream(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, -1, 100).kthLargest(1).get());
        assertEquals(Integer.MIN_VALUE, iterStream(Integer.MIN_VALUE).kthLargest(1).get());

        // Heap growth past initial capacity 16 (k > 16) with extremes and duplicates
        final int n = 100;
        final int[] values = new int[n];
        values[0] = Integer.MIN_VALUE;
        values[1] = Integer.MAX_VALUE;
        values[2] = Integer.MIN_VALUE;
        values[3] = Integer.MAX_VALUE;
        for (int i = 4; i < n; i++) {
            values[i] = ((i * 53) % 97) - 48;
        }
        final int[] sorted = values.clone();
        java.util.Arrays.sort(sorted);

        assertEquals(sorted[n - 1], iterStream(values).kthLargest(1).get());
        assertEquals(sorted[n - 2], iterStream(values).kthLargest(2).get());
        assertEquals(sorted[n - 17], iterStream(values).kthLargest(17).get());
        assertEquals(sorted[n - 25], iterStream(values).kthLargest(25).get());
        assertEquals(Integer.MIN_VALUE, iterStream(values).kthLargest(n).get());

        // Unsorted size < k (both below and above initial heap capacity 16)
        assertFalse(iterStream(3, 1, 2).kthLargest(5).isPresent());
        assertFalse(iterStream(values).kthLargest(n + 1).isPresent());
    }

    /**
     * IDENTITY_FINISH collector: finisher() must be skipped. (The null downstream-container part of this test was
     * removed in round 3: the owner reverted that caching to r144, and its behaviour is deliberately not pinned.)
     */
    @Test
    public void testGroupToIdentityFinishSkipsFinisher() {
        final AtomicInteger finisherCalls = new AtomicInteger();
        final java.util.stream.Collector<Integer, List<Integer>, List<Integer>> identityFinishCollector = java.util.stream.Collector
                .of(java.util.ArrayList::new, List::add, (a, b) -> {
                    a.addAll(b);
                    return a;
                }, list -> {
                    finisherCalls.incrementAndGet();
                    throw new AssertionError("finisher must not be invoked when IDENTITY_FINISH is set");
                }, java.util.stream.Collector.Characteristics.IDENTITY_FINISH);

        final Map<Integer, List<Integer>> groupedIdentity = iterStream(1, 2, 3, 4).groupTo(v -> v % 2, identityFinishCollector, java.util.HashMap::new);
        assertEquals(0, finisherCalls.get());
        assertEquals(java.util.Arrays.asList(2, 4), groupedIdentity.get(0));
        assertEquals(java.util.Arrays.asList(1, 3), groupedIdentity.get(1));
    }

    @Test
    public void testFlatMapArrayAndTopCloseResourceAndParallelEarlyClose() {
        try (final IntStream stream = iterStream(1, 2, 3).flatMapArray(i -> new int[] { i, i * 10 })) {
            final IntIteratorEx iter = stream.iteratorEx();
            assertEquals(1, iter.nextInt());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextInt);
        }

        try (final IntStream stream = iterStream(5, 1, 4, 2, 3).top(3)) {
            final IntIteratorEx iter = stream.iteratorEx();
            assertTrue(iter.hasNext());
            iter.nextInt();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextInt);
            assertEquals(0L, iter.count());
            assertArrayEquals(new int[0], iter.toArray());
            assertTrue(iter.toList().isEmpty());
            iter.advance(1);
        }

        final int[] data = new int[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        // Stress loop: an early close (limit(1)) with parallel workers downstream must neither throw nor hang; the
        // element returned is whichever a worker delivered first, so only the count is asserted.
        for (int round = 0; round < 10; round++) {
            final int[] fmRes = iterStream(data).flatMapArray(i -> new int[] { i, i + 1, i + 2 }).parallel(4).filter(i -> i >= 0).limit(1).toArray();
            assertEquals(1, fmRes.length);

            final int[] topRes = iterStream(data).top(60).parallel(4).filter(i -> i >= 0).limit(1).toArray();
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
        final int[] sortedValues = { 1, 1, 2, 4, 6, 6, 8, 9, 9, 9, 11, 12, 14, 16 };

        for (int n = 1; n <= sortedValues.length + 1; n++) {
            final int[] expected = new IteratorIntStream(IntIterator.of(sortedValues), true, null).top(n, (a, b) -> Integer.compare(a, b)).toArray();
            final int[] actual = new IteratorIntStream(IntIterator.of(sortedValues), true, null).top(n, java.util.Comparator.naturalOrder()).toArray();

            assertArrayEquals(expected, actual, "n=" + n);
        }

        assertArrayEquals(new int[] { 9, 11, 14, 12, 16 },
                new IteratorIntStream(IntIterator.of(sortedValues), true, null).top(5, java.util.Comparator.naturalOrder()).toArray());
    }

    @Test
    public void testWave7Fixes_dropWhileNoPrefetchFlatMapArrayCloseDistinctCloseIfEmptyLatchAndGroupTo() {
        // dropWhile must not prefetch next upstream element inside hasNext() once drop phase completes
        final IntStream a = iterStream(1, 2, 3).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new int[] { 20 }, IntStream.zip(a, IntStream.of(10), (x, y) -> x * y).toArray());

        // flatMapArray re-checks closed after mapper.apply() closes the stream
        final IntStream[] fmRef = new IntStream[1];
        fmRef[0] = iterStream(1, 2).flatMapArray(x -> {
            fmRef[0].close();
            return new int[] { x };
        });
        assertArrayEquals(new int[0], fmRef[0].toArray());

        // distinct() does not emit prefetched element after close()
        try (IntStream distinctStream = iterStream(1, 2, 3).distinct()) {
            final IntIteratorEx dIter = distinctStream.iteratorEx();
            assertTrue(dIter.hasNext());
            distinctStream.close();
            assertFalse(dIter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, dIter::nextInt);
        }

        // ifEmpty latches empty state so mutable/re-pollable source is not polled again after action
        final java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        final IntIterator mutableIter = new IntIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public int nextInt() {
                return q.poll();
            }
        };
        final IntStream latched = IntStream.of(mutableIter).ifEmpty(() -> q.add(99));
        assertArrayEquals(new int[0], latched.toArray());

        // appendIfEmpty self-return throws IllegalStateException
        final IntStream[] selfRef = new IntStream[1];
        selfRef[0] = iterStream().appendIfEmpty(() -> selfRef[0]);
        assertThrows(IllegalStateException.class, () -> selfRef[0].toArray());

        // groupTo resolves downstream.finisher() before traversing elements AND handles null container once per key
        final java.util.concurrent.atomic.AtomicInteger keyMapperCalls = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterStream(1, 2, 3).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new java.util.stream.Collector<Integer, Object, Object>() {
            @Override
            public java.util.function.Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public java.util.function.BiConsumer<Object, Integer> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public java.util.function.BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public java.util.function.Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.Collections.emptySet();
            }
        }, java.util.HashMap::new));
        assertEquals(0, keyMapperCalls.get());

        // kthLargest(1) on sorted iterator stream and sorted CharStream.toSet()
        assertEquals(9, new IteratorIntStream(IntIterator.of(1, 4, 9), true, null).kthLargest(1).get());
        assertEquals(java.util.Set.of('a', 'b', 'c'),
                new IteratorCharStream(com.landawn.abacus.util.CharIterator.of('a', 'a', 'b', 'c', 'c'), true, null).toSet());
    }

    @Test
    public void testTopZeroSortedTopPartialSortedToSetAndKthLargestMax() {
        try (IntStream emptyTop = new IteratorIntStream(IntIterator.of(3, 1, 2), false, null).top(0)) {
            assertTrue(emptyTop.isSorted());
            assertEquals(0, emptyTop.count());
        }

        assertArrayEquals(new int[] { 1, 2, 3, 4 }, new IteratorIntStream(IntIterator.of(1, 2, 3, 4), true, null).top(10).toArray());
        assertEquals(4L, new IteratorIntStream(IntIterator.of(4, 1, 3, 2), false, null).top(10).count());

        final AtomicInteger closed = new AtomicInteger();
        final java.util.Set<Integer> set = new IteratorIntStream(IntIterator.of(-1000, -1000, 0, 500, 500, 500, Integer.MAX_VALUE), true, null)
                .onClose(closed::incrementAndGet)
                .toSet();
        assertEquals(java.util.Set.of(-1000, 0, 500, Integer.MAX_VALUE), set);
        assertEquals(1, closed.get());

        assertFalse(new IteratorIntStream(IntIterator.of(1, 2, 3), true, null).kthLargest(Integer.MAX_VALUE).isPresent());
        assertFalse(new IteratorIntStream(IntIterator.of(3, 1, 2), false, null).kthLargest(Integer.MAX_VALUE).isPresent());
    }

    @Test
    public void testFlatmapStopsWhenMappedIteratorClosesTheStream() {
        // Same contract as ArrayIntStream.flatmap/flatmapToObj: if querying the mapped collection's iterator closes this
        // stream, hasNext() reports false instead of true followed by NoSuchElementException.
        final java.util.concurrent.atomic.AtomicReference<Runnable> closer = new java.util.concurrent.atomic.AtomicReference<>();

        final IntStream arrayBacked = IntStream.of(1, 2).flatmap(v -> closingCollection(closer, v));
        closer.set(arrayBacked::close);
        assertFalse(arrayBacked.iterator().hasNext());

        final IntStream iteratorBacked = new IteratorIntStream(IntIterator.of(1, 2), false, null).flatmap(v -> closingCollection(closer, v));
        closer.set(iteratorBacked::close);
        assertFalse(iteratorBacked.iterator().hasNext());

        final Stream<Integer> objStream = new IteratorIntStream(IntIterator.of(1, 2), false, null).flatmapToObj(v -> closingCollection(closer, v));
        closer.set(objStream::close);
        assertFalse(objStream.iterator().hasNext());

        // Unaffected otherwise.
        assertArrayEquals(new int[] { 1, 1, 2, 2 }, new IteratorIntStream(IntIterator.of(1, 2), false, null).flatmap(v -> List.of(v, v)).toArray());
    }

    private static java.util.Collection<Integer> closingCollection(final java.util.concurrent.atomic.AtomicReference<Runnable> closer, final int value) {
        return new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<Integer> iterator() {
                return new java.util.Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        closer.get().run();
                        return true;
                    }

                    @Override
                    public Integer next() {
                        return value;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }
}
