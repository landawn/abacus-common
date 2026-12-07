package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteSummaryStatistics;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalDouble;

public class IteratorByteStreamTest extends TestBase {
    @Test
    public void testGroupToRejectsNullDownstreamBeforeInvokingMapFactory() {
        for (final boolean arrayBacked : new boolean[] { true, false }) {
            for (final boolean empty : new boolean[] { true, false }) {
                final byte[] values = empty ? new byte[0] : new byte[] { (byte) 1 };
                final java.util.concurrent.atomic.AtomicInteger factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
                try (final ByteStream stream = arrayBacked ? ByteStream.of(values) : ByteStream.of(com.landawn.abacus.util.ByteIterator.of(values))) {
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
            try (final ByteStream stream = ByteStream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return (byte) delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final ByteIteratorEx iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.nextByte();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray();
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals((byte) 2, iterator.nextByte());
                assertEquals((byte) 3, iterator.nextByte());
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
        try (final ByteStream stream = ByteStream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return (byte) delivered.getAndIncrement();
        }).limit(2)) {
            final ByteIteratorEx iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals((byte) 1, iterator.nextByte());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextByte);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        final long size = Long.MAX_VALUE;
        final byte expected = (byte) 7;
        try (final ByteStream source = ByteStream.repeat((byte) 7, size)) {
            final ByteIteratorEx delegate = source.iteratorEx();
            final long[] advanced = { 0 };
            final ByteIteratorEx guard = new ByteIteratorEx() {
                @Override
                boolean supportsFailureAtomicAdvance() {
                    return delegate.supportsFailureAtomicAdvance();
                }

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public byte nextByte() {
                    // Fail immediately if a regression tries to traverse the huge skipped prefix.
                    assertEquals(size - 1, advanced[0]);
                    return delegate.nextByte();
                }

                @Override
                public void advance(final long n) {
                    delegate.advance(n);
                    advanced[0] += n;
                }
            };

            try (final ByteStream result = ByteStream.of(guard).limit(size).skip(1).skip(size - 2)) {
                final ByteIteratorEx iterator = result.iteratorEx();
                assertTrue(iterator.hasNext());
                assertEquals(expected, iterator.nextByte());
                assertFalse(iterator.hasNext());
                assertEquals(size - 1, advanced[0]);
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final ByteStream stream = ByteStream.of(ByteIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return (byte) 7;
        })).limit(1)) {
            final ByteIterator iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::nextByte);
            assertTrue(iterator.hasNext());
            assertEquals((byte) 7, iterator.nextByte());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::nextByte);
            assertEquals(2, attempts.get());
        }
    }

    // Creates an iterator-backed ByteStream (IteratorByteStream) rather than array-backed
    private ByteStream iter(byte... values) {
        return ByteStream.of(ByteIterator.of(values));
    }

    @Test
    public void testTakeWhile() {
        byte[] result = iter((byte) 1, (byte) 2, (byte) 5, (byte) 3).takeWhile(b -> b < 5).toArray();
        assertEquals(2, result.length);
        assertEquals((byte) 1, result[0]);
        assertEquals((byte) 2, result[1]);
    }

    @Test
    public void testMapToInt() {
        int[] result = iter((byte) 1, (byte) 2, (byte) 3).mapToInt(b -> b * 2).toArray();
        assertEquals(3, result.length);
        assertEquals(2, result[0]);
        assertEquals(4, result[1]);
        assertEquals(6, result[2]);
    }

    @Test
    public void testMapToObj() {
        java.util.List<String> result = iter((byte) 65, (byte) 66).mapToObj(b -> String.valueOf((char) b)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("A"));
        assertTrue(result.contains("B"));
    }

    @Test
    public void testFlatMap_ByteStream() {
        byte[] result = iter((byte) 1, (byte) 2).flatMap(b -> ByteStream.of(b, (byte) (b * 2))).toArray();
        assertEquals(4, result.length);
    }

    @Test
    public void testFlatmap_ByteArray() {
        byte[] result = iter((byte) 1, (byte) 2).flatMapArray(b -> new byte[] { b, (byte) (b + 10) }).toArray();
        assertEquals(4, result.length);
    }

    @Test
    public void testFlatmap_Collection() {
        // multi-element
        byte[] r = iter((byte) 1, (byte) 2).flatmap(b -> java.util.Arrays.asList((Byte) b, (byte) (b * 10))).toArray();
        assertEquals(4, r.length);
        assertEquals(1, r[0]);
        assertEquals(10, r[1]);
        assertEquals(2, r[2]);
        assertEquals(20, r[3]);

        // empty stream
        assertEquals(0, iter().flatmap(b -> java.util.Arrays.asList((Byte) b)).toArray().length);

        // empty collection
        assertEquals(0, iter((byte) 1, (byte) 2).flatmap(b -> java.util.Collections.<Byte> emptyList()).toArray().length);

        // null collection
        assertEquals(0, iter((byte) 1).flatmap(b -> (java.util.Collection<Byte>) null).toArray().length);

        // null elements -> (byte) 0
        byte[] withNulls = iter((byte) 1).flatmap(b -> java.util.Arrays.asList((Byte) null, (byte) 9)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0, withNulls[0]);
        assertEquals(9, withNulls[1]);
    }

    @Test
    public void testFlatMapToInt() {
        int[] result = iter((byte) 1, (byte) 2, (byte) 3).flatMapToInt(b -> IntStream.of(b, b * 2)).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatmapToObj() {
        java.util.List<Integer> result = iter((byte) 1, (byte) 2).flatmapToObj(b -> java.util.Arrays.asList((int) b, b * 10)).toList();
        assertEquals(4, result.size());
    }

    @Test
    public void testToByteList() {
        com.landawn.abacus.util.ByteList result = iter((byte) 1, (byte) 2, (byte) 3).toByteList();
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testToSet() {
        java.util.Set<Byte> result = iter((byte) 1, (byte) 2, (byte) 1).toSet();
        assertNotNull(result);
        assertEquals(2, result.size());
    }

    @Test
    public void testToMultiset_WithSupplier() {
        Multiset<Byte> result = iter((byte) 1, (byte) 2, (byte) 1, (byte) 3).toMultiset(Multiset::new);
        assertNotNull(result);
        assertEquals(2, result.getCount((byte) 1));
        assertEquals(1, result.getCount((byte) 2));
    }

    @Test
    public void testToMultiset_NoArg() {
        Multiset<Byte> result = iter((byte) 1, (byte) 2, (byte) 1).toMultiset();
        assertNotNull(result);
        assertEquals(2, result.getCount((byte) 1));
    }

    // groupTo(keyMapper, collector, mapSupplier) - uses 3-arg variant
    @Test
    public void testGroupTo_WithMapSupplier() {
        Map<Boolean, List<Byte>> result = iter((byte) 1, (byte) 2, (byte) 3, (byte) 4).groupTo(b -> (b % 2 == 0), Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(false).contains((byte) 1));
        assertTrue(result.get(true).contains((byte) 2));
    }

    @Test
    public void testReduce_WithIdentity() {
        byte result = iter((byte) 1, (byte) 2, (byte) 3).reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals((byte) 6, result);
    }

    @Test
    public void testReduce_WithoutIdentity_Present() {
        OptionalByte result = iter((byte) 1, (byte) 2, (byte) 3).reduce((a, b) -> (byte) (a + b));
        assertTrue(result.isPresent());
        assertEquals((byte) 6, result.get());
    }

    @Test
    public void testReduce_WithoutIdentity_Empty() {
        assertFalse(iter().reduce((a, b) -> (byte) (a + b)).isPresent());
    }

    @Test
    public void testMin_Present() {
        OptionalByte result = iter((byte) 3, (byte) 1, (byte) 4, (byte) 2).min();
        assertTrue(result.isPresent());
        assertEquals((byte) 1, result.get());
    }

    @Test
    public void testMin_Empty() {
        assertFalse(iter().min().isPresent());
    }

    @Test
    public void testMax_Present() {
        OptionalByte result = iter((byte) 3, (byte) 1, (byte) 4, (byte) 2).max();
        assertTrue(result.isPresent());
        assertEquals((byte) 4, result.get());
    }

    @Test
    public void testMax_Empty() {
        assertFalse(iter().max().isPresent());
    }

    @Test
    public void testKthLargest() {
        OptionalByte result = iter((byte) 3, (byte) 1, (byte) 4, (byte) 2, (byte) 5).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals((byte) 4, result.get());
    }

    @Test
    public void testKthLargest_Empty() {
        assertFalse(iter().kthLargest(1).isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(10, iter((byte) 1, (byte) 2, (byte) 3, (byte) 4).sum());
        assertEquals(0, iter().sum());
    }

    @Test
    public void testAverage_Present() {
        OptionalDouble avg = iter((byte) 2, (byte) 4).average();
        assertTrue(avg.isPresent());
        assertEquals(3.0, avg.getAsDouble(), 0.001);
    }

    @Test
    public void testAverage_Empty() {
        assertFalse(iter().average().isPresent());
    }

    @Test
    public void testSummaryStatistics() {
        ByteSummaryStatistics stats = iter((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).summaryStatistics();
        assertNotNull(stats);
        assertEquals(5, stats.getCount());
        assertEquals((byte) 1, stats.getMin());
        assertEquals((byte) 5, stats.getMax());
        assertEquals(15, stats.getSum());
    }

    @Test
    public void testAnyMatch_True() {
        assertTrue(iter((byte) 1, (byte) 2, (byte) 3).anyMatch(b -> b > 2));
    }

    @Test
    public void testAnyMatch_False() {
        assertFalse(iter((byte) 1, (byte) 2, (byte) 3).anyMatch(b -> b > 10));
    }

    @Test
    public void testAllMatch_True() {
        assertTrue(iter((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b > 0));
    }

    @Test
    public void testAllMatch_False() {
        assertFalse(iter((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b > 1));
    }

    @Test
    public void testNoneMatch_True() {
        assertTrue(iter((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b > 10));
    }

    @Test
    public void testNoneMatch_False() {
        assertFalse(iter((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b > 2));
    }

    @Test
    public void testFindFirst_WithPredicate_Found() {
        OptionalByte result = iter((byte) 3, (byte) 1, (byte) 4, (byte) 2).findFirst(b -> b < 2);
        assertTrue(result.isPresent());
        assertEquals((byte) 1, result.get());
    }

    @Test
    public void testFindFirst_WithPredicate_NotFound() {
        assertFalse(iter((byte) 3, (byte) 1, (byte) 4, (byte) 2).findFirst(b -> b > 10).isPresent());
    }

    @Test
    public void testFindLast_WithPredicate_Found() {
        OptionalByte result = iter((byte) 1, (byte) 5, (byte) 2, (byte) 3).findLast(b -> b < 3);
        assertTrue(result.isPresent());
        assertEquals((byte) 2, result.get());
    }

    @Test
    public void testFindLast_WithPredicate_NotFound() {
        assertFalse(iter((byte) 1, (byte) 2, (byte) 3).findLast(b -> b > 10).isPresent());
    }

    @Test
    public void testAppendIfEmpty_NotEmpty() {
        byte[] result = iter((byte) 1).appendIfEmpty((byte) 99).toArray();
        assertEquals(1, result.length);
        assertEquals((byte) 1, result[0]);
    }

    @Test
    public void testAppendIfEmpty_Empty() {
        byte[] result = iter().appendIfEmpty((byte) 99).toArray();
        assertEquals(1, result.length);
        assertEquals((byte) 99, result[0]);
    }

    @Test
    public void testIfEmpty_NotTriggered() {
        boolean[] called = { false };
        iter((byte) 1).ifEmpty(() -> called[0] = true).count();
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
        assertFalse(iter((byte) 1, (byte) 2).isEmpty());
    }

    @Test
    public void testIsEmpty_True() {
        assertTrue(iter().isEmpty());
    }

    @Test
    public void testKthLargest_SortedFastPath() {
        byte[] data = { 1, 2, 3, 4, 5 };
        // sorted ascending: kthLargest(1) = last element (5)
        assertEquals((byte) 5, iter(data).sorted().kthLargest(1).get());
        // kthLargest(N) = first element (1)
        assertEquals((byte) 1, iter(data).sorted().kthLargest(5).get());
        // middle
        assertEquals((byte) 3, iter(data).sorted().kthLargest(3).get());
        // kthLargest(N+1) = empty
        assertFalse(iter(data).sorted().kthLargest(6).isPresent());
        // result must match non-sorted path on the same data
        assertEquals(iter(data).kthLargest(2).get(), iter(data).sorted().kthLargest(2).get());
    }

    @Test
    public void testKthLargestHugeRankDoesNotPreallocateRequestedCapacity() {
        assertFalse(iter((byte) 1).sorted().kthLargest(Integer.MAX_VALUE).isPresent());
    }

    @Test
    public void testSkipIteratorAdvanceIgnoresNonPositiveCounts() {
        final int[] seen = { 0 };
        final ByteStream stream = iter((byte) 1, (byte) 2, (byte) 3).onEach(value -> seen[0]++).skip(2);
        final ByteIteratorEx iterator = stream.iteratorEx();

        iterator.advance(0);
        iterator.advance(-1);
        assertEquals(0, seen[0]);
        assertEquals((byte) 3, iterator.nextByte());
        assertEquals(3, seen[0]);
        stream.close();
    }

    // ---- perf review 2026-09-26 G097 begin ----
    // G097-01: unsorted distinct() uses a 256-slot presence table; pins first-occurrence order, extremes and laziness.
    @Test
    public void testDistinct_unsortedPresenceTable() {
        assertEquals(0, iter().distinct().toArray().length);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[] { 5, Byte.MIN_VALUE, Byte.MAX_VALUE, 0, -1 },
                iter((byte) 5, Byte.MIN_VALUE, Byte.MAX_VALUE, (byte) 5, (byte) 0, (byte) -1, Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) 0, (byte) -1).distinct()
                        .toArray());

        final java.util.Random random = new java.util.Random(7);
        for (final int size : new int[] { 1, 2, 17, 300, 5000 }) {
            final byte[] data = new byte[size];
            random.nextBytes(data);
            final java.util.LinkedHashSet<Byte> expected = new java.util.LinkedHashSet<>();
            for (final byte b : data) {
                expected.add(b);
            }
            final byte[] expectedArray = new byte[expected.size()];
            int i = 0;
            for (final Byte b : expected) {
                expectedArray[i++] = b;
            }
            org.junit.jupiter.api.Assertions.assertArrayEquals(expectedArray, iter(data).distinct().toArray());
            org.junit.jupiter.api.Assertions.assertArrayEquals(expectedArray, iter(data).parallel(2).distinct().toArray());
            assertEquals(expected.size(), iter(data).distinct().count());
        }

        // lazy: only the elements needed to produce two distinct values are pulled
        final int[] pulled = { 0 };
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[] { 1, 2 },
                iter((byte) 1, (byte) 1, (byte) 2, (byte) 3, (byte) 4).onEach(value -> pulled[0]++).distinct().limit(2).toArray());
        assertEquals(3, pulled[0]);
    }

    // G097-02: unsorted kthLargest(k) counts the 256 byte values; pins ranks with duplicates, extremes and k beyond size.
    @Test
    public void testKthLargest_unsortedCountingTable() {
        final java.util.Random random = new java.util.Random(11);
        for (final int size : new int[] { 1, 2, 3, 10, 257, 2000 }) {
            final byte[] data = new byte[size];
            random.nextBytes(data);
            if (size > 3) {
                data[0] = Byte.MIN_VALUE;
                data[1] = Byte.MAX_VALUE;
                data[2] = data[3];
            }
            final byte[] sorted = data.clone();
            java.util.Arrays.sort(sorted);
            for (final int k : new int[] { 1, 2, 3, size / 2 + 1, size - 1, size, size + 1, Integer.MAX_VALUE }) {
                if (k < 1) {
                    continue;
                }
                final OptionalByte actual = iter(data).kthLargest(k);
                if (k > size) {
                    assertFalse(actual.isPresent(), "size=" + size + ", k=" + k);
                } else {
                    assertEquals(sorted[size - k], actual.get(), "size=" + size + ", k=" + k);
                }
            }
        }

        assertEquals((byte) 7, iter((byte) 7, (byte) 7, (byte) 7).kthLargest(3).get());
        assertFalse(iter((byte) 7, (byte) 7, (byte) 7).kthLargest(4).isPresent());
        assertEquals((byte) -3, iter((byte) -1, (byte) -3, (byte) -2).kthLargest(3).get());
        assertEquals((byte) -1, iter((byte) 1, (byte) 2, (byte) 3).map(value -> (byte) -value).parallel(2).kthLargest(1).get());
        assertThrows(IllegalArgumentException.class, () -> iter((byte) 1).kthLargest(0));
    }

    // G097-02: close handlers run exactly once, on success and on an upstream failure (which keeps propagating).
    @Test
    public void testKthLargest_unsortedClosesOnceOnSuccessAndFailure() {
        final int[] closed = { 0 };
        assertEquals((byte) 2, iter((byte) 3, (byte) 1, (byte) 2).onClose(() -> closed[0]++).kthLargest(2).get());
        assertEquals(1, closed[0]);

        closed[0] = 0;
        final ByteStream failing = iter((byte) 3, (byte) 1, (byte) 2).onClose(() -> closed[0]++).map(value -> {
            if (value == 2) {
                throw new IllegalStateException("boom");
            }
            return value;
        });
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> failing.kthLargest(1));
        assertEquals("boom", e.getMessage());
        assertEquals(1, closed[0]);

        final RuntimeException closeFailure = new RuntimeException("close failed");
        final ByteStream failingClose = iter((byte) 3, (byte) 1).onClose(() -> {
            throw closeFailure;
        });
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> failingClose.kthLargest(1));
        org.junit.jupiter.api.Assertions.assertSame(closeFailure, thrown);
    }

    // G097-04: sorted kthLargest(k) ring buffer wraps with a compare instead of '%'; pins ranks on a sorted iterator stream.
    @Test
    public void testKthLargest_sortedIteratorRingBufferWrap() {
        final java.util.Random random = new java.util.Random(5);
        for (final int size : new int[] { 1, 2, 5, 16, 17, 100, 1000 }) {
            final byte[] data = new byte[size];
            random.nextBytes(data);
            java.util.Arrays.sort(data);
            for (final int k : new int[] { 1, 2, 3, 7, 16, 17, size - 1, size, size + 1, Integer.MAX_VALUE }) {
                if (k < 1) {
                    continue;
                }
                // sorted().filter(..) keeps the sorted flag on an iterator-backed stream
                final ByteStream stream = ByteStream.of(data).sorted().filter(value -> true);
                assertTrue(stream instanceof IteratorByteStream);
                final OptionalByte actual = stream.kthLargest(k);
                if (k > size) {
                    assertFalse(actual.isPresent(), "size=" + size + ", k=" + k);
                } else {
                    assertEquals(data[size - k], actual.get(), "size=" + size + ", k=" + k);
                }
            }
        }
    }
    // ---- perf review 2026-09-26 G097 end ----

    private static IteratorByteStream of2(final byte... a) {
        return new IteratorByteStream(ByteIterator.of(a));
    }

    @Test
    public void testFlatMapWithNullMappedStream() {
        assertArrayEquals(new byte[] { 1, 1, 3, 3 }, of2((byte) 1, (byte) 2, (byte) 3).flatMap(x -> x == 2 ? null : ByteStream.of(x, x)).toArray());
    }

    @Test
    public void testFindLastOnEmpty() {
        assertFalse(of2().findLast(x -> true).isPresent());
        assertEquals(2, of2((byte) 1, (byte) 2).findLast(x -> x > 0).get());
    }

    @Test
    public void testAsIntStreamAdvance() {
        final IntIteratorEx it = of2((byte) 1, (byte) 2, (byte) 3).asIntStream().iteratorEx();
        it.advance(2);
        assertTrue(it.hasNext());
        assertEquals(3, it.nextInt());
        assertFalse(it.hasNext());
    }

    @Test
    public void testIfEmptyIteratorPaths() {
        final AtomicInteger calls = new AtomicInteger();

        final ByteIteratorEx it1 = of2((byte) 5, (byte) 6).ifEmpty(calls::incrementAndGet).iteratorEx();
        assertEquals(5, it1.nextByte());
        assertEquals(6, it1.nextByte());
        assertFalse(it1.hasNext());

        final ByteIteratorEx it2 = of2((byte) 1, (byte) 2, (byte) 3).ifEmpty(calls::incrementAndGet).iteratorEx();
        it2.advance(0);
        it2.advance(2);
        assertEquals(3, it2.nextByte());
        assertEquals(0, calls.get());

        final ByteIteratorEx it3 = of2().ifEmpty(calls::incrementAndGet).iteratorEx();
        it3.advance(-1);
        assertFalse(it3.hasNext());
        assertEquals(1, calls.get());
    }

    // AbstractByteStream paths reached through the iterator-backed implementation

    @Test
    public void testParallelRateLimitedDelayMergeAndPercentiles() {
        final ByteStream p = of2((byte) 3, (byte) 1, (byte) 2).parallel(2);
        final byte[] limited = p.rateLimited(com.landawn.abacus.util.RateLimiter.create(100000)).sorted().toArray();
        assertArrayEquals(new byte[] { 1, 2, 3 }, limited);

        assertArrayEquals(new byte[] { 1, 2, 3 }, of2((byte) 3, (byte) 1, (byte) 2).parallel(2).delay(java.time.Duration.ZERO).sorted().toArray());

        final byte[] merged = of2((byte) 1, (byte) 3).parallel(2)
                .mergeWith(ByteStream.of((byte) 2, (byte) 4),
                        (a, b) -> a <= b ? com.landawn.abacus.util.MergeResult.TAKE_FIRST : com.landawn.abacus.util.MergeResult.TAKE_SECOND)
                .sorted()
                .toArray();
        assertArrayEquals(new byte[] { 1, 2, 3, 4 }, merged);

        assertEquals(Byte.valueOf((byte) 1), of2((byte) 3, (byte) 1, (byte) 2).parallel(2).percentiles().get().values().iterator().next());
        assertEquals(3, of2((byte) 3, (byte) 1, (byte) 2).parallel(2).summaryStatisticsAndPercentiles().left().getCount());
    }

    @Test
    public void testStepOneAndCycled() {
        assertArrayEquals(new byte[] { 1, 2 }, of2((byte) 1, (byte) 2).step(1).toArray());

        final ByteIteratorEx it = of2((byte) 1, (byte) 2).cycled(2).iteratorEx();
        int n = 0;
        while (it.hasNext()) {
            it.nextByte();
            n++;
        }
        assertEquals(4, n);
        assertFalse(it.hasNext());
    }

    @Test
    public void testAppendIfEmptyClosedBeforeInitDoesNotPollUpstream() {
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ByteIteratorEx upstream = new ByteIteratorEx() {
            private boolean consumed = false;

            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return !consumed;
            }

            @Override
            public byte nextByte() {
                consumed = true;
                return (byte) 42;
            }
        };

        final ByteStream stream = new IteratorByteStream(upstream).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ByteStream.of((byte) 99);
        });
        final ByteIteratorEx iter = stream.iteratorEx();
        stream.close();

        assertFalse(iter.hasNext());
        assertThrows(java.util.NoSuchElementException.class, iter::nextByte);
        assertArrayEquals(new byte[0], iter.toArray());
        assertEquals(0, hasNextCalls.get());
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmptyAndIfEmptySupportsFailureAtomicAdvanceUsesBulkAdvance() {
        final AtomicInteger advanceCalls = new AtomicInteger();
        final AtomicInteger nextCalls = new AtomicInteger();
        final ByteIteratorEx atomicSource = new ByteIteratorEx() {
            private final byte[] data = { 1, 2, 3, 4, 5 };
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < data.length;
            }

            @Override
            public byte nextByte() {
                nextCalls.incrementAndGet();
                return data[idx++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                advanceCalls.incrementAndGet();
                idx = (int) Math.min(data.length, idx + Math.max(0L, n));
            }
        };

        // Verify skip(3) directly on a fresh, uninitialized appendIfEmpty stream uses bulk advance(3) rather than looping nextByte().
        assertArrayEquals(new byte[] { 4, 5 }, new IteratorByteStream(atomicSource).appendIfEmpty(() -> ByteStream.of((byte) 9)).skip(3).toArray());
        assertEquals(1, advanceCalls.get());
        assertEquals(2, nextCalls.get());

        // Also verify supportsFailureAtomicAdvance() initializes an unconsumed appendIfEmpty iterator directly.
        assertTrue(new IteratorByteStream(ByteIteratorEx.of((byte) 1, (byte) 2)).appendIfEmpty(() -> ByteStream.of((byte) 9))
                .iteratorEx()
                .supportsFailureAtomicAdvance());

        final AtomicInteger ifEmptyAdvanceCalls = new AtomicInteger();
        final AtomicInteger ifEmptyNextCalls = new AtomicInteger();
        final AtomicInteger emptyActionCalls = new AtomicInteger();
        final ByteIteratorEx atomicSource2 = new ByteIteratorEx() {
            private final byte[] data = { 10, 20, 30, 40, 50 };
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < data.length;
            }

            @Override
            public byte nextByte() {
                ifEmptyNextCalls.incrementAndGet();
                return data[idx++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                ifEmptyAdvanceCalls.incrementAndGet();
                idx = (int) Math.min(data.length, idx + Math.max(0L, n));
            }
        };

        assertArrayEquals(new byte[] { 40, 50 }, new IteratorByteStream(atomicSource2).ifEmpty(emptyActionCalls::incrementAndGet).skip(3).toArray());
        assertEquals(1, ifEmptyAdvanceCalls.get());
        assertEquals(2, ifEmptyNextCalls.get());
        assertEquals(0, emptyActionCalls.get());

        assertTrue(new IteratorByteStream(ByteIteratorEx.of((byte) 1, (byte) 2)).ifEmpty(emptyActionCalls::incrementAndGet)
                .iteratorEx()
                .supportsFailureAtomicAdvance());
    }

    @Test
    public void testFlatMapArrayCloseResourceAndParallelEarlyClose() {
        try (final ByteStream stream = of2((byte) 1, (byte) 2, (byte) 3).flatMapArray(b -> new byte[] { b, (byte) (b + 10) })) {
            final ByteIteratorEx iter = stream.iteratorEx();
            assertEquals((byte) 1, iter.nextByte());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextByte);
        }

        final byte[] data = new byte[100];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        for (int round = 0; round < 10; round++) {
            final byte[] res = of2(data).flatMapArray(b -> new byte[] { b, (byte) (b + 1), (byte) (b + 2) }).parallel(4).filter(v -> v >= 0).limit(1).toArray();
            assertEquals(1, res.length);
        }
    }

    @Test
    public void testSortedToSetFastPathDeduplicatesAndHandlesExtremes() {
        assertTrue(of2(new byte[0]).sorted().toSet().isEmpty());
        assertEquals(java.util.Set.of((byte) 42), of2((byte) 42).sorted().toSet());

        final java.util.Set<Byte> set = of2(Byte.MAX_VALUE, (byte) 0, Byte.MIN_VALUE, (byte) 0, Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) -1, (byte) -1).sorted()
                .toSet();
        assertEquals(java.util.Set.of(Byte.MIN_VALUE, (byte) -1, (byte) 0, Byte.MAX_VALUE), set);
        assertEquals(4, set.size());
    }

    @Test
    public void testExactMeanSingleRoundingAndSmallAverage() {
        // StreamBase.exactMean is the correctly rounded overflow path of IteratorLongStream.average(); the int/short/char/
        // byte iterator averages keep their own (r162) overflow rounding by owner decision 2026-11-27.
        final long intCount = (1L << 32) + 1020L;
        final java.math.BigInteger intTotal = java.math.BigInteger.valueOf(Integer.MAX_VALUE).multiply(java.math.BigInteger.valueOf(intCount));
        final long intLow = intTotal.longValue();
        final long intCarry = intTotal.shiftRight(64).longValue() + (intLow < 0 ? 1L : 0L);
        assertEquals((double) Integer.MAX_VALUE, StreamBase.exactMean(intCarry, intLow, intCount));

        final long byteCount = (1L << 56) + 120L;
        final java.math.BigInteger byteTotal = java.math.BigInteger.valueOf(127L).multiply(java.math.BigInteger.valueOf(byteCount));
        final long byteLow = byteTotal.longValue();
        final long byteCarry = byteTotal.shiftRight(64).longValue() + (byteLow < 0 ? 1L : 0L);
        assertEquals(127.0d, StreamBase.exactMean(byteCarry, byteLow, byteCount));

        assertEquals(6004799503160662.0d, StreamBase.exactMean(0L, (1L << 54) + 2L, 3L));
        assertEquals(20.0d, of2((byte) 10, (byte) 20, (byte) 30).average().orElseThrow());
    }
}
