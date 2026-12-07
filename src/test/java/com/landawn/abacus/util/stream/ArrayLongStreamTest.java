package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;

public class ArrayLongStreamTest extends TestBase {

    private LongStream createStream(long... elements) {
        return LongStream.of(elements);
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final java.util.concurrent.atomic.AtomicInteger closeCount = new java.util.concurrent.atomic.AtomicInteger();
        final LongStream source = createStream(1L, 2L, 3L).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testFilter() {
        long[] result = createStream(1L, 2L, 3L, 4L, 5L).filter(n -> n % 2 == 0).toArray();
        assertArrayEquals(new long[] { 2L, 4L }, result);
    }

    @Test
    public void testStep() {
        long[] result = createStream(1L, 2L, 3L, 4L, 5L, 6L).step(2).toArray();
        assertArrayEquals(new long[] { 1L, 3L, 5L }, result);
    }

    @Test
    public void testStepIteratorCountConsumes() {
        LongIterator iter = createStream(1L, 2L, 3L, 4L, 5L, 6L).step(2).iterator();
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testStep_One() {
        long[] result = createStream(1L, 2L, 3L).step(1).toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testStep_Three() {
        long[] result = createStream(1L, 2L, 3L, 4L, 5L, 6L, 7L).step(3).toArray();
        assertArrayEquals(new long[] { 1L, 4L, 7L }, result);
    }

    @Test
    public void testMap() {
        long[] result = createStream(1L, 2L, 3L).map(n -> n * 2).toArray();
        assertArrayEquals(new long[] { 2L, 4L, 6L }, result);
    }

    @Test
    public void testFlatmap() {
        long[] result = createStream(1L, 2L, 3L).flatMapArray(n -> new long[] { n, n * 10 }).toArray();
        assertArrayEquals(new long[] { 1L, 10L, 2L, 20L, 3L, 30L }, result);
    }

    @Test
    public void testFlatmap_EmptyResult() {
        long[] result = createStream(1L, 2L, 3L).flatMapArray(n -> new long[0]).toArray();
        assertArrayEquals(new long[0], result);
    }

    @Test
    public void testDistinct() {
        long[] result = createStream(1L, 2L, 2L, 3L, 3L, 3L).distinct().toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testLimit() {
        long[] result = createStream(1L, 2L, 3L, 4L, 5L).limit(3).toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testLimit_ExceedsSize() {
        long[] result = createStream(1L, 2L, 3L).limit(100).toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testLimit_Zero() {
        long[] result = createStream(1L, 2L, 3L).limit(0).toArray();
        assertArrayEquals(new long[0], result);
    }

    @Test
    public void testSkip() {
        long[] result = createStream(1L, 2L, 3L, 4L, 5L).skip(2).toArray();
        assertArrayEquals(new long[] { 3L, 4L, 5L }, result);
    }

    @Test
    public void testSkip_All() {
        long[] result = createStream(1L, 2L, 3L).skip(10).toArray();
        assertArrayEquals(new long[0], result);
    }

    @Test
    public void testSkip_Zero() {
        long[] result = createStream(1L, 2L, 3L).skip(0).toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testSkip_Negative() {
        assertThrows(IllegalArgumentException.class, () -> createStream(1L, 2L, 3L).skip(-1).toArray());
    }

    @Test
    public void testTop() {
        long[] result = createStream(5L, 2L, 8L, 1L, 9L, 3L).top(3).toArray();
        assertEquals(3, result.length);
        // Verify top 3 contains the largest values
        long[] sorted = result.clone();
        Arrays.sort(sorted);
        assertEquals(5L, sorted[0]);
        assertEquals(8L, sorted[1]);
        assertEquals(9L, sorted[2]);
    }

    @Test
    public void testTopWithComparator() {
        long[] result = createStream(5L, 2L, 8L, 1L, 9L, 3L).top(3, Comparator.naturalOrder()).toArray();
        assertEquals(3, result.length);
        long[] sorted = result.clone();
        Arrays.sort(sorted);
        assertEquals(5L, sorted[0]);
        assertEquals(8L, sorted[1]);
        assertEquals(9L, sorted[2]);
    }

    @Test
    public void testToArray() {
        long[] result = createStream(3L, 1L, 2L).toArray();
        assertArrayEquals(new long[] { 3L, 1L, 2L }, result);
    }

    @Test
    public void testSorted() {
        long[] result = createStream(3L, 1L, 4L, 1L, 5L, 9L, 2L, 6L).sorted().toArray();
        assertArrayEquals(new long[] { 1L, 1L, 2L, 3L, 4L, 5L, 6L, 9L }, result);
    }

    @Test
    public void testToArray_Empty() {
        long[] result = createStream().toArray();
        assertArrayEquals(new long[0], result);
    }

    @Test
    public void testMin() {
        OptionalLong min = createStream(5L, 2L, 8L, 1L, 9L).min();
        assertTrue(min.isPresent());
        assertEquals(1L, min.getAsLong());
    }

    @Test
    public void testMin_SingleElement() {
        OptionalLong min = createStream(42L).min();
        assertTrue(min.isPresent());
        assertEquals(42L, min.getAsLong());
    }

    @Test
    public void testMin_Empty() {
        OptionalLong min = createStream().min();
        assertFalse(min.isPresent());
    }

    @Test
    public void testMax() {
        OptionalLong max = createStream(5L, 2L, 8L, 1L, 9L).max();
        assertTrue(max.isPresent());
        assertEquals(9L, max.getAsLong());
    }

    @Test
    public void testMax_SingleElement() {
        OptionalLong max = createStream(42L).max();
        assertTrue(max.isPresent());
        assertEquals(42L, max.getAsLong());
    }

    @Test
    public void testMax_Empty() {
        OptionalLong max = createStream().max();
        assertFalse(max.isPresent());
    }

    @Test
    public void testKthLargest() {
        com.landawn.abacus.util.u.OptionalLong result = createStream(5L, 2L, 8L, 1L, 9L, 3L).kthLargest(1);
        assertTrue(result.isPresent());
        assertEquals(9L, result.get());
    }

    @Test
    public void testKthLargest_Second() {
        com.landawn.abacus.util.u.OptionalLong result = createStream(5L, 2L, 8L, 1L, 9L, 3L).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(8L, result.get());
    }

    @Test
    public void testKthLargest_Empty() {
        com.landawn.abacus.util.u.OptionalLong result = createStream().kthLargest(1);
        assertFalse(result.isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(15L, createStream(1L, 2L, 3L, 4L, 5L).sum());
    }

    @Test
    public void testAverageDoesNotOverflowItsRunningSum() {
        OptionalDouble average = createStream(Long.MAX_VALUE, Long.MAX_VALUE).average();

        assertTrue(average.isPresent());
        assertEquals(Long.MAX_VALUE, average.getAsDouble());
    }

    @Test
    public void testCount() {
        assertEquals(5L, createStream(1L, 2L, 3L, 4L, 5L).count());
    }

    @Test
    public void testToJdkStream() {
        java.util.stream.LongStream jdkStream = createStream(1L, 2L, 3L, 4L, 5L).toJdkStream();
        assertNotNull(jdkStream);
        assertEquals(15L, jdkStream.sum());
    }

    @Test
    public void testToJdkStream_Empty() {
        java.util.stream.LongStream jdkStream = createStream().toJdkStream();
        assertNotNull(jdkStream);
        assertEquals(0L, jdkStream.count());
    }

    @Test
    public void testCycled() {
        List<Long> result = createStream(1L, 2L, 3L).cycled(2).boxed().toList();
        assertEquals(6, result.size());
        assertEquals(Arrays.asList(1L, 2L, 3L, 1L, 2L, 3L), result);
    }

    @Test
    public void testCycled_One() {
        List<Long> result = createStream(1L, 2L, 3L).cycled(1).boxed().toList();
        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1L, 2L, 3L), result);
    }

    @Test
    public void testCycled_Zero() {
        List<Long> result = createStream(1L, 2L, 3L).cycled(0).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testConstructorWithCloseHandlers() {
        final AtomicInteger closed = new AtomicInteger();
        final java.util.List<StreamBase.LocalRunnable> handlers = new java.util.ArrayList<>();
        handlers.add(StreamBase.LocalRunnable.wrap((Runnable) closed::incrementAndGet));
        try (ArrayLongStream s = new ArrayLongStream(new long[] { 1, 2, 3 }, handlers)) {
            assertEquals(6L, s.sum());
        }
        assertEquals(1, closed.get());

        try (ArrayLongStream s = new ArrayLongStream(new long[] { 4 }, null)) {
            assertArrayEquals(new long[] { 4 }, s.toArray());
        }
    }

    @Test
    public void testStepThenSkipUsesBulkAdvance() {
        assertArrayEquals(new long[] { 3, 5 }, LongStream.of(1, 2, 3, 4, 5).step(2).skip(1).toArray());
    }

    @Test
    public void testFlatMapNullMappedStream() {
        assertArrayEquals(new long[] { 1, 3 }, LongStream.of(1, 2, 3).flatMap(x -> x == 2 ? null : LongStream.of(x)).toArray());
    }

    @Test
    public void testTopZero() {
        assertEquals(0, LongStream.of(3, 1, 2).top(0, Comparator.naturalOrder()).count());
    }

    @Test
    public void testSortedMinMaxKthLargest() {
        final long[] sorted = { 1, 2, 3 };
        assertEquals(1L, new ArrayLongStream(sorted, true, null).min().getAsLong());
        assertEquals(3L, new ArrayLongStream(sorted, true, null).max().getAsLong());
        assertEquals(2L, new ArrayLongStream(sorted, true, null).kthLargest(2).getAsLong());
    }

    @Test
    public void testToJdkStreamParallelWithoutCloseHandlers() {
        final java.util.stream.LongStream jdk = new ParallelArrayLongStream(new long[] { 1, 2, 3 }, 0, 3, false, 0, null, null, false, null).toJdkStream();
        assertTrue(jdk.isParallel());
        assertEquals(6L, jdk.sum());
    }

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Long, List<Long>, List<Long>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Long>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Long>, Long> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Long>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Long>, List<Long>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Long>> grouped = LongStream.of(1L, 2L, 3L).groupTo(e -> e == 2L, identityFinish);

        assertEquals(java.util.Arrays.asList((Long) 1L, (Long) 3L), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Long) 2L), grouped.get(true));
    }

    /**
     * The range constructor treats a {@code null} array as an empty array, so every operation sees an empty stream.
     */
    @Test
    public void testNullArrayRangeConstructorBehavesAsEmpty() {
        assertEquals(0, new ArrayLongStream(null, 0, 0).toArray().length);
        assertEquals(0, new ArrayLongStream(null, 0, 0, null).sorted().toArray().length);
        assertEquals(0L, new ArrayLongStream(null, 0, 0, true, null).count());
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayLongStream(null, 0, 1));
    }

    /**
     * The whole-array constructor with close handlers rejects a {@code null} array with a
     * {@code NullPointerException}, but runs the given close handlers first.
     */
    @Test
    public void testNullArrayConstructorWithCloseHandlersRunsHandlersThenThrows() {
        final java.util.concurrent.atomic.AtomicInteger closed = new java.util.concurrent.atomic.AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new java.util.ArrayList<>();
        handlers.add(StreamBase.LocalRunnable.wrap((Runnable) closed::incrementAndGet));

        assertThrows(NullPointerException.class, () -> new ArrayLongStream((long[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(LongStream.of(5L).distinct());
        assertReportsSorted(new ArrayLongStream(new long[] { 3L, 1L }, 1, 1).distinct());
        assertReportsSorted(LongStream.of(3L, 1L).limit(0));
        assertReportsSorted(LongStream.of(3L, 1L).skip(2));
        assertReportsSorted(LongStream.of(3L, 1L).skip(5));
        assertReportsSorted(LongStream.of(3L, 1L).top(0));
        assertReportsSorted(new ArrayLongStream(new long[] { 3L, 1L }, 1, 1).top(2));
        assertReportsSorted(new ArrayLongStream(new long[] { 3L, 1L }, 1, 1).top(2, java.util.Comparator.reverseOrder()));

        assertArrayEquals(new long[] { 5L }, LongStream.of(5L).distinct().sorted().toArray());
        assertEquals(0, LongStream.of(3L, 1L).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final LongStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final LongStream cycled = LongStream.of(5L).cycled();
        final LongStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new long[] { 5L, 5L, 5L }, sorted.limit(3).toArray());
    }

    /**
     * {@code top(n, Comparators.naturalOrder())} returns the elements in the order {@code N.top} produces for that
     * comparator, also for {@code n > 64} where {@code N.top} selects in place instead of using a heap.
     */
    @Test
    public void testTopComparatorsNaturalOrderKeepsNTopElementOrder() {
        final java.util.Random rand = new java.util.Random(20261124L);
        final long[] a = new long[1000];

        for (int i = 0; i < a.length; i++) {
            final int v = rand.nextInt(400) - 200;
            a[i] = v * 1_000_000_007L;
        }

        final java.util.Comparator<Long> natural = com.landawn.abacus.util.Comparators.naturalOrder();

        for (final int n : new int[] { 1, 64, 65, 100, 250, 979 }) {
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 0, a.length, n, natural), LongStream.of(a.clone()).top(n, natural).toArray(), "n=" + n);
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 13, 993, n, natural), LongStream.of(a.clone(), 13, 993).top(n, natural).toArray(),
                    "range n=" + n);
        }
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final AtomicInteger arrayMapperCalls = new AtomicInteger();
        try (LongStream s = LongStream.of(1L, 2L, 3L).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new long[] { v, v + 10L, v + 20L };
        })) {
            final LongIteratorEx it = s.iteratorEx();
            assertEquals(1L, it.nextLong());
            s.close();
            assertFalse(it.hasNext());
            assertThrows(java.util.NoSuchElementException.class, it::nextLong);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<LongStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(LongStream.of(1L, 2L).flatmap(v -> new java.util.AbstractCollection<Long>() {
            @Override
            public java.util.Iterator<Long> iterator() {
                return new java.util.Iterator<Long>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Long next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final LongIteratorEx closingIt = ref.get().iteratorEx();
        assertFalse(closingIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingIt::nextLong);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(LongStream.of(1L, 2L).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
            @Override
            public java.util.Iterator<String> iterator() {
                return new java.util.Iterator<String>() {
                    @Override
                    public boolean hasNext() {
                        objRef.get().close();
                        return true;
                    }

                    @Override
                    public String next() {
                        return "s" + v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final ObjIteratorEx<String> closingObjIt = objRef.get().iteratorEx();
        assertFalse(closingObjIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingObjIt::next);

        for (int i = 0; i < 5; i++) {
            assertTrue(LongStream.of(1L, 2L, 3L, 4L).flatmap(v -> Arrays.asList(v, v + 10L)).parallel(2).anyMatch(v -> v == 11L));
            assertTrue(LongStream.of(1L, 2L, 3L, 4L).flatmapToObj(v -> Arrays.asList("a" + v, "b" + v)).parallel(2).anyMatch("b1"::equals));
        }
    }
}
