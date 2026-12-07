package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalShort;

public class IteratorShortStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final short[] values = empty ? new short[0] : new short[] { (short) 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final ShortStream stream = arrayBacked ? ShortStream.of(values) : ShortStream.of(com.landawn.abacus.util.ShortIterator.of(values))) {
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
            try (final ShortStream stream = ShortStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return (short) delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final ShortIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextShort();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals((short) 2, iterator.nextShort());
                assertEquals((short) 3, iterator.nextShort());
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
        try (final ShortStream stream = ShortStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return (short) delivered.getAndIncrement();
        }).limit(2)) {
            final ShortIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals((short) 1, iterator.nextShort());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextShort);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        final long size = Long.MAX_VALUE;
        final short expected = (short) 7;
        try (final ShortStream source = ShortStream.repeat((short) 7, size)) {
            final ShortIteratorEx delegate = source.iteratorEx();
            final long[] advanced = { 0 };
            final ShortIteratorEx guard = new ShortIteratorEx() {
                @Override
                boolean supportsFailureAtomicAdvance() {
                    return delegate.supportsFailureAtomicAdvance();
                }

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public short nextShort() {
                    // Fail immediately if a regression tries to traverse the huge skipped prefix.
                    assertEquals(size - 1, advanced[0]);
                    return delegate.nextShort();
                }

                @Override
                public void advance(final long n) {
                    delegate.advance(n);
                    advanced[0] += n;
                }
            };

            try (final ShortStream result = ShortStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                final ShortIteratorEx iterator = result.iteratorEx();
                assertTrue(iterator.hasNext());
                assertEquals(expected, iterator.nextShort());
                assertFalse(iterator.hasNext());
                assertEquals(size - 1, advanced[0]);
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final ShortStream stream = ShortStream.of(ShortIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return (short) 7;
        })).limit(1)) {
            final ShortIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextShort);
            assertTrue(iterator.hasNext());
            assertEquals((short) 7, iterator.nextShort());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextShort);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed ShortStream (IteratorShortStream) rather than array-backed
    private ShortStream iter(short... values) {
        return ShortStream.of(ShortIterator.of(values));
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Short> result = iter((short) 1, (short) 2, (short) 1, (short) 3).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount((short) 1));
        assertEquals(1, result.getCount((short) 2));
    }

    @Test
    public void testFlatmapCollection() {
        short[] r = iter((short) 1, (short) 2).flatmap(s -> java.util.Arrays.asList((Short) s, (short) (s * 10))).toArray();
        assertEquals(4, r.length);
        assertEquals((short) 1, r[0]);
        assertEquals((short) 10, r[1]);
        assertEquals((short) 2, r[2]);
        assertEquals((short) 20, r[3]);

        // empty stream
        assertEquals(0, iter().flatmap(s -> java.util.Arrays.asList((Short) s)).toArray().length);

        // empty / null collection
        assertEquals(0, iter((short) 1).flatmap(s -> java.util.Collections.<Short> emptyList()).toArray().length);
        assertEquals(0, iter((short) 1).flatmap(s -> (java.util.Collection<Short>) null).toArray().length);

        // null elements -> (short) 0
        short[] withNulls = iter((short) 1).flatmap(s -> java.util.Arrays.asList((Short) null, (short) 9)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals((short) 0, withNulls[0]);
        assertEquals((short) 9, withNulls[1]);
    }

    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Short>> result = iter((short) 1, (short) 2, (short) 3, (short) 4).groupTo(s -> (s % 2 == 0), Collectors.toList(),
                java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains((short) 1));
        assertTrue(result.get(true).contains((short) 2));
    }

    @Test
    public void testReduce_WithIdentity() {
        short result = iter((short) 1, (short) 2, (short) 3).reduce((short) 0, (a, b) -> (short) (a + b));
        assertEquals((short) 6, result);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalShort result = iter((short) 1, (short) 2, (short) 3).reduce((a, b) -> (short) (a + b));
        assertTrue(result.isPresent());
        assertEquals((short) 6, result.get());
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce((a, b) -> (short) (a + b)).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalShort result = iter((short) 3, (short) 1, (short) 4, (short) 2).min();
        assertTrue(result.isPresent());
        assertEquals((short) 1, result.get());
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalShort result = iter((short) 3, (short) 1, (short) 4, (short) 2).max();
        assertTrue(result.isPresent());
        assertEquals((short) 4, result.get());
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalShort result = iter((short) 3, (short) 1, (short) 4, (short) 2, (short) 5).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals((short) 4, result.get());
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10, iter((short) 1, (short) 2, (short) 3, (short) 4).sum());
        assertEquals(0, iter().sum());
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter((short) 2, (short) 4).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        ShortSummaryStatistics stats = iter((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals((short) 1, stats.getMin());
        assertEquals((short) 5, stats.getMax());
        assertEquals(15, stats.getSum());
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter((short) 1, (short) 2, (short) 3).anyMatch(s -> s > 2));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter((short) 1, (short) 2, (short) 3).anyMatch(s -> s > 10));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter((short) 1, (short) 2, (short) 3).allMatch(s -> s > 0));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter((short) 1, (short) 2, (short) 3).allMatch(s -> s > 1));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter((short) 1, (short) 2, (short) 3).noneMatch(s -> s > 10));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter((short) 1, (short) 2, (short) 3).noneMatch(s -> s > 2));
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalShort result = iter((short) 1, (short) 5, (short) 2, (short) 3).findLast(s -> s < 3);
        assertTrue(result.isPresent());
        assertEquals((short) 2, result.get());
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter((short) 1, (short) 2, (short) 3).findLast(s -> s > 10).isPresent());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        short[] data = { 1, 2, 3, 4, 5 };
        // sorted ascending: kthLargest(1) = last element (5)
        assertEquals((short) 5, iter(data).sorted().kthLargest(1).get());
        // kthLargest(N) = first element (1)
        assertEquals((short) 1, iter(data).sorted().kthLargest(5).get());
        // middle
        assertEquals((short) 3, iter(data).sorted().kthLargest(3).get());
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get());
    }

    @Test
    public void testTop_RejectsNullComparator() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> iter((short) 5, (short) 2, (short) 8).top(2, null));
    }

    @Test
    public void testHugeSelectionSizesDoNotPreallocateRequestedCapacity() {
        assertFalse(iter((short) 1).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
        assertArrayEquals(new short[] { 1 }, iter((short) 1).top(Integer.MAX_VALUE).toArray());
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final ShortStream stream = iter((short) 1, (short) 2, (short) 3).onEach(value -> seen[0]++).skip(2);
        final ShortIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals((short) 3, iterator.nextShort());
        assertEquals(3, seen[0]);
        stream.close();
    }

    // ---- perf review 2026-09-26 G099 begin ----

    // G099-06: unsorted distinct() tracks seen values in a BitSet indexed by the unsigned value - first-occurrence
    // order, negative values, both extremes, laziness per element
    @Test
    public void testDistinct_unsortedBitSetMatchesLinkedHashSet() {
        final short[] fixed = { 5, -1, Short.MIN_VALUE, 5, Short.MAX_VALUE, 0, -1, 127, 128, -128, -129, Short.MIN_VALUE, 0, Short.MAX_VALUE, 1, -32767 };
        assertArrayEquals(new short[] { 5, -1, Short.MIN_VALUE, Short.MAX_VALUE, 0, 127, 128, -128, -129, 1, -32767 }, iter(fixed).distinct().toArray());
        assertArrayEquals(new short[0], iter().distinct().toArray());
        assertArrayEquals(new short[] { 7 }, iter((short) 7, (short) 7, (short) 7).distinct().toArray());

        final java.util.Random random = new java.util.Random(20260926L);

        for (int round = 0; round < 50; round++) {
            final short[] values = new short[random.nextInt(2000)];

            for (int i = 0; i < values.length; i++) {
                values[i] = (short) (round % 2 == 0 ? random.nextInt(65536) : random.nextInt(64) - 32);
            }

            final java.util.Set<Short> expected = new java.util.LinkedHashSet<>();
            for (final short v : values) {
                expected.add(v);
            }

            final short[] expectedArray = new short[expected.size()];
            int i = 0;
            for (final Short v : expected) {
                expectedArray[i++] = v;
            }

            assertArrayEquals(expectedArray, iter(values).distinct().toArray(), "round=" + round);
        }

        // lazy: each element is pulled once, and only as far as needed
        final int[] pulled = { 0 };
        final short[] source = { 1, 2, 1, 3, 2, 4 };
        final ShortStream lazy = ShortStream.of(new ShortIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < source.length;
            }

            @Override
            public short nextShort() {
                pulled[0]++;
                return source[cursor++];
            }
        }).distinct();
        assertArrayEquals(new short[] { 1, 2, 3 }, lazy.limit(3).toArray());
        assertEquals(4, pulled[0]);
    }

    // G099-07: kthLargest on a sorted stream - ring buffer wrap by compare instead of '%', every size around k
    @Test
    public void testKthLargest_sortedRingBufferWrap() {
        for (final int k : new int[] { 1, 2, 3, 15, 16, 17, 33, Integer.MAX_VALUE }) {
            for (int size = 0; size <= 40; size++) {
                final short[] values = new short[size];
                for (int i = 0; i < size; i++) {
                    values[i] = (short) ((i * 7) % 11 - 5);
                }

                final short[] sorted = values.clone();
                java.util.Arrays.sort(sorted);

                final OptionalShort result = iter(values).sorted().kthLargest(k);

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
        final short[][] inputs = { {}, { (short) 7 }, { (short) 3, (short) 3, (short) 3 },
                { Short.MIN_VALUE, Short.MAX_VALUE, (short) 0, (short) -1, (short) 1, (short) 128, (short) -129, Short.MAX_VALUE },
                { (short) 5, (short) 1, (short) 9, (short) -3, (short) 1000, (short) 7, (short) 9, (short) -1000, (short) 2, (short) 8, (short) 6, (short) 4,
                        (short) 1000, (short) 3, (short) -7, (short) 11, (short) 12, (short) 13, (short) 0, (short) 14 },
                { (short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6, (short) 7, (short) 8, (short) 9, (short) 10, (short) 11, (short) 12,
                        (short) 13, (short) 14, (short) 15, (short) 16, (short) 17, (short) 18, (short) 19 },
                { (short) 19, (short) 18, (short) 17, (short) 16, (short) 15, (short) 14, (short) 13, (short) 12, (short) 11, (short) 10, (short) 9, (short) 8,
                        (short) 7, (short) 6, (short) 5, (short) 4, (short) 3, (short) 2, (short) 1 } };

        for (final short[] input : inputs) {
            for (int n = 1; n <= input.length + 2; n++) {
                final short[] expected = iter(input).top(n, (a, b) -> Short.compare(a, b)).toArray();
                final short[] actual = iter(input).top(n).toArray();
                assertArrayEquals(expected, actual, "n=" + n + ", input=" + java.util.Arrays.toString(input));

                final short[] sortedInput = input.clone();
                java.util.Arrays.sort(sortedInput);
                final short[] sortedActual = actual.clone();
                java.util.Arrays.sort(sortedActual);
                assertArrayEquals(java.util.Arrays.copyOfRange(sortedInput, Math.max(0, input.length - n), input.length), sortedActual);

                assertEquals(Math.max(0, Math.min(n, input.length) - 1), iter(input).top(n).skip(1).count());
            }
        }
    }

    // G105-01 (pin): the natural-order heap survives a failed source read, so a retry resumes with the accepted values.
    @Test
    public void testTop_naturalOrderRetryAfterSourceFailure() {
        final short[] values = { (short) 4, (short) 9, (short) 1, (short) 7, (short) 300, (short) -2 };
        final int[] calls = { 0 };
        final ShortIterator failingOnce = new ShortIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public short nextShort() {
                if (cursor == 3 && calls[0]++ == 0) {
                    throw new IllegalStateException("source failure");
                }

                return values[cursor++];
            }
        };

        try (ShortStream stream = ShortStream.of(failingOnce).top(2)) {
            final ShortIterator top = stream.iterator();
            assertThrows(IllegalStateException.class, top::hasNext);

            final List<Short> result = new java.util.ArrayList<>();
            while (top.hasNext()) {
                result.add(top.nextShort());
            }
            result.sort(null);
            assertEquals(java.util.Arrays.asList((short) 9, (short) 300), result);
        }
    }

    // ---- deep review 2026-11-02 G105 end ----

    private static IteratorShortStream it(final short... a) {
        return new IteratorShortStream(ShortIterator.of(a));
    }

    @Test
    public void testFlatMapNullMappedStream() {
        final short[] result = it((short) 1, (short) 2, (short) 3).flatMap(x -> x == 2 ? null : ShortStream.of(x, x)).toArray();
        assertArrayEquals(new short[] { 1, 1, 3, 3 }, result);
    }

    @Test
    public void testParallelFlatMapArray() {
        final short[] result = it((short) 1, (short) 2).parallel(2).flatMapArray(x -> new short[] { x, (short) (x * 10) }).sorted().toArray();
        assertArrayEquals(new short[] { 1, 2, 10, 20 }, result);
    }

    @Test
    public void testToSetAndToMultiset() {
        assertEquals(new HashSet<>(Arrays.asList((short) 1, (short) 2)), it((short) 1, (short) 2, (short) 1).toSet());

        final Multiset<Short> ms = it((short) 1, (short) 2, (short) 1).toMultiset();
        assertEquals(2, ms.count((short) 1));
        assertEquals(1, ms.count((short) 2));
    }

    @Test
    public void testSortedMax() {
        final IteratorShortStream sorted = new IteratorShortStream(ShortIterator.of((short) 1, (short) 4, (short) 9), true, null);
        assertEquals(9, sorted.max().get());
    }

    @Test
    public void testSumAndAverageWithNegativeValues() {
        assertEquals(-3, it((short) -1, (short) -2).sum());
        assertEquals(-1.5, it((short) -1, (short) -2).average().getAsDouble(), 0.0);
    }

    @Test
    public void testFindLastOnEmpty() {
        assertFalse(it().findLast(x -> true).isPresent());
    }

    @Test
    public void testAsIntStreamAdvance() {
        final IntIteratorEx iter = it((short) 1, (short) 2, (short) 3).asIntStream().iteratorEx();
        iter.advance(2);
        assertEquals(3, iter.nextInt());
    }

    @Test
    public void testIfEmptyIteratorPaths() {
        final AtomicInteger calls = new AtomicInteger();

        final ShortIteratorEx a = it((short) 1, (short) 2).ifEmpty(calls::incrementAndGet).iteratorEx();
        assertEquals(1, a.nextShort());

        final ShortIteratorEx b = it((short) 1, (short) 2, (short) 3).ifEmpty(calls::incrementAndGet).iteratorEx();
        b.advance(0);
        b.advance(2);
        assertEquals(3, b.nextShort());

        final ShortIteratorEx c = it((short) 1, (short) 2, (short) 3).ifEmpty(calls::incrementAndGet).iteratorEx();
        assertEquals(3, c.count());

        final ShortIteratorEx d = it().ifEmpty(calls::incrementAndGet).iteratorEx();
        assertEquals(0, d.count());
        assertEquals(1, calls.get());
    }

    @Test
    public void testIsEmpty() {
        assertTrue(it().isEmpty());
        assertFalse(it((short) 1).isEmpty());
    }

    @Test
    public void testKthLargestUnsortedFastPathHistogramSpillAndSortedLargeKFallback() {
        // Normal non-empty unsorted k == 1 fast path with Short.MIN_VALUE and Short.MAX_VALUE
        assertEquals((short) 7, it((short) 7).kthLargest(1).get());
        assertEquals(Short.MAX_VALUE, it(Short.MIN_VALUE, (short) 0, Short.MAX_VALUE, (short) -1).kthLargest(1).get());
        assertEquals(Short.MIN_VALUE, it(Short.MIN_VALUE).kthLargest(1).get());

        // Small unsorted input, k > size
        assertFalse(it((short) 3, (short) 1, (short) 2).kthLargest(4).isPresent());

        // Larger unsorted input (1500 elements): primitive min-heap path, including k > 512 below the 4096-element
        // histogram spill (see testKthLargestHeapAndHistogramThresholdsMatchFullSort for the spill itself)
        final int total = 1500;
        final short[] data = new short[total];
        data[0] = Short.MIN_VALUE;
        data[1] = Short.MAX_VALUE;
        data[2] = Short.MAX_VALUE;
        data[3] = Short.MIN_VALUE;
        for (int i = 4; i < total; i++) {
            data[i] = (short) ((i * 7919) - 32768);
        }
        final short[] sorted = data.clone();
        Arrays.sort(sorted);

        assertEquals(sorted[total - 1], it(data).kthLargest(1).get());
        assertEquals(Short.MAX_VALUE, it(data).kthLargest(2).get());
        assertEquals(sorted[total - 3], it(data).kthLargest(3).get());
        assertEquals(sorted[total - 500], it(data).kthLargest(500).get());
        assertEquals(Short.MIN_VALUE, it(data).kthLargest(total).get());
        assertEquals(Short.MIN_VALUE, it(data).kthLargest(total - 1).get());
        assertFalse(it(data).kthLargest(total + 1).isPresent());

        // Sorted stream with k > 262144 falls back to the non-ring-buffer path and returns empty when size < k
        assertFalse(new IteratorShortStream(ShortIterator.of((short) -5, (short) 0, (short) 5), true, null).kthLargest(300_000).isPresent());
    }

    @Test
    public void testFlatMapArrayCloseResourceAndParallelEarlyClose() {
        try (final ShortStream stream = it((short) 1, (short) 2, (short) 3).flatMapArray(v -> new short[] { v, (short) (v * 10) })) {
            final ShortIteratorEx iter = stream.iteratorEx();
            assertEquals((short) 1, iter.nextShort());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextShort);
        }

        final short[] data = new short[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) i;
        }
        for (int round = 0; round < 10; round++) {
            final short[] res = it(data).flatMapArray(v -> new short[] { v, (short) (v + 1), (short) (v + 2) })
                    .parallel(4)
                    .filter(v -> v >= 0)
                    .limit(1)
                    .toArray();
            assertEquals(1, res.length);

            final short[] resIndirect = it(data).flatMapArray(v -> new short[] { v, (short) (v + 1) })
                    .map(v -> (short) (v + 10))
                    .parallel(4)
                    .filter(v -> v >= 10)
                    .limit(1)
                    .toArray();
            assertEquals(1, resIndirect.length);
        }
    }

    @Test
    public void testTopCloseResourceAndParallelEarlyClose() {
        try (final ShortStream stream = it((short) 5, (short) 1, (short) 4, (short) 2, (short) 3).top(3)) {
            final ShortIteratorEx iter = stream.iteratorEx();
            assertTrue(iter.hasNext());
            iter.nextShort();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextShort);
            assertEquals(0L, iter.count());
            assertArrayEquals(new short[0], iter.toArray());
            assertTrue(iter.toList().isEmpty());
            iter.advance(1);
        }

        final short[] data = new short[150];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) i;
        }
        for (int round = 0; round < 10; round++) {
            final short[] parallelTopRes = it(data).parallel(4).top(100).filter(v -> v >= 0).limit(1).toArray();
            assertEquals(1, parallelTopRes.length);

            final short[] seqThenParallelRes = it(data).top(100).parallel(4).filter(v -> v >= 0).limit(1).toArray();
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
        final short[] sortedValues = { (short) 1, (short) 1, (short) 2, (short) 4, (short) 6, (short) 6, (short) 8, (short) 9, (short) 9, (short) 9, (short) 11,
                (short) 12, (short) 14, (short) 16 };

        for (int n = 1; n <= sortedValues.length + 1; n++) {
            final short[] expected = new IteratorShortStream(ShortIterator.of(sortedValues), true, null).top(n, (a, b) -> Short.compare(a, b)).toArray();
            final short[] actual = new IteratorShortStream(ShortIterator.of(sortedValues), true, null).top(n, java.util.Comparator.naturalOrder()).toArray();

            assertArrayEquals(expected, actual, "n=" + n);
        }

        assertArrayEquals(new short[] { (short) 9, (short) 11, (short) 14, (short) 12, (short) 16 },
                new IteratorShortStream(ShortIterator.of(sortedValues), true, null).top(5, java.util.Comparator.naturalOrder()).toArray());
    }

    /**
     * Round 3: the unsorted {@code kthLargest} uses a primitive min-heap and switches to the 65536-bin histogram only for
     * {@code k > 512} after 4096 elements. Every case around both thresholds must equal a full sort.
     */
    @Test
    public void testKthLargestHeapAndHistogramThresholdsMatchFullSort() {
        final java.util.Random rnd = new java.util.Random(20261124L);

        for (final int n : new int[] { 511, 512, 513, 4095, 4096, 4097, 4098, 9000 }) {
            for (final int range : new int[] { 65536, 5, 700 }) {
                final short[] data = new short[n];

                for (int i = 0; i < n; i++) {
                    data[i] = (short) (rnd.nextInt(range) - (range == 65536 ? 32768 : range / 2));
                }

                if (range == 700) {
                    // ascending prefix: every element replaces the heap minimum
                    Arrays.sort(data, 0, n / 2);
                }

                final short[] sorted = data.clone();
                Arrays.sort(sorted);

                for (final int k : new int[] { 1, 2, 10, 511, 512, 513, 514, 4095, 4096, 4097, n / 2, n - 1, n }) {
                    if (k > n) {
                        continue;
                    }

                    assertEquals(sorted[n - k], it(data).kthLargest(k).get(), "n=" + n + ", range=" + range + ", k=" + k);
                }

                assertFalse(it(data).kthLargest(n + 1).isPresent());
                assertFalse(it(data).kthLargest(Integer.MAX_VALUE).isPresent());
            }
        }
    }

    /**
     * Round 3: an unsorted {@code kthLargest} over a small input no longer allocates the 512 KB histogram (the
     * pre-round-3 WC allocated it for any input above 1024 elements, e.g. kthLargest(10) of 1025 elements).
     */
    // Tagged "slow-test": memory-tuning regressions stay out of the regular suite (AbacusCoreTestSuite excludes
    // "slow-test"). Run this method directly when changing kthLargest.
    @Tag("slow-test")
    @Test
    public void testKthLargestSmallInputDoesNotAllocateHistogram() {
        final java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported() && mx.isThreadAllocatedMemoryEnabled());

        final short[] small = new short[1025];
        final short[] medium = new short[4096];

        for (int i = 0; i < medium.length; i++) {
            medium[i] = (short) (i * 7919);

            if (i < small.length) {
                small[i] = medium[i];
            }
        }

        for (final int[] c : new int[][] { { 0, 10 }, { 0, 1000 }, { 1, 10 }, { 1, 513 }, { 1, 4096 } }) {
            final short[] data = c[0] == 0 ? small : medium;
            final int k = c[1];
            final short[] sorted = data.clone();
            Arrays.sort(sorted);

            // warm up (class loading / lambda linkage allocate on the first call)
            assertEquals(sorted[data.length - k], it(data).kthLargest(k).get());

            long minAllocated = Long.MAX_VALUE;

            for (int round = 0; round < 5; round++) {
                final long before = mx.getCurrentThreadAllocatedBytes();
                assertEquals(sorted[data.length - k], it(data).kthLargest(k).get());
                minAllocated = Math.min(minAllocated, mx.getCurrentThreadAllocatedBytes() - before);
            }

            // the histogram alone is 512 KB; r144's boxed queue needs ~200 KB for k = 4096
            assertTrue(minAllocated < 256 * 1024, "n=" + data.length + ", k=" + k + " allocated " + minAllocated + " bytes");
        }
    }

    @Test
    public void testSortedToSetFastPathDeduplicatesAndHandlesExtremes() {
        assertTrue(it(new short[0]).sorted().toSet().isEmpty());
        assertEquals(java.util.Set.of((short) 42), it((short) 42).sorted().toSet());

        final java.util.Set<Short> set = it(Short.MAX_VALUE, (short) 0, Short.MIN_VALUE, (short) 0, Short.MAX_VALUE, Short.MIN_VALUE, (short) -1, (short) -1)
                .sorted()
                .toSet();
        assertEquals(java.util.Set.of(Short.MIN_VALUE, (short) -1, (short) 0, Short.MAX_VALUE), set);
        assertEquals(4, set.size());
    }

    @Test
    public void testTopZeroSortedTopPartialAndToMultisetSpill() {
        try (ShortStream emptyTop = it((short) 3, (short) 1).top(0)) {
            assertTrue(emptyTop.isSorted());
            assertEquals(0, emptyTop.count());
        }

        assertArrayEquals(new short[] { 1, 2, 3 }, new IteratorShortStream(ShortIterator.of((short) 1, (short) 2, (short) 3), true, null).top(10).toArray());
        assertEquals(3L, it((short) 3, (short) 1, (short) 2).top(10).count());

        final Multiset<Short> sortedMs = new IteratorShortStream(
                ShortIterator.of(Short.MIN_VALUE, Short.MIN_VALUE, (short) -200, (short) 300, (short) 300, Short.MAX_VALUE), true, null).toMultiset();
        assertEquals(2, sortedMs.getCount(Short.MIN_VALUE));
        assertEquals(1, sortedMs.getCount((short) -200));
        assertEquals(2, sortedMs.getCount((short) 300));
        assertEquals(1, sortedMs.getCount(Short.MAX_VALUE));

        final short[] data = new short[6000];
        for (int i = 0; i < data.length; i++) {
            data[i] = i < 4096 ? (short) (-500 + (i % 60)) : (short) (-470 + (i % 90));
        }

        final Multiset<Short> actual = it(data).toMultiset();
        final Multiset<Short> expected = it(data).toMultiset(com.landawn.abacus.util.Suppliers.ofMultiset());
        assertEquals(expected, actual);
        assertEquals(new java.util.ArrayList<>(expected.entrySet()), new java.util.ArrayList<>(actual.entrySet()));
    }
}
