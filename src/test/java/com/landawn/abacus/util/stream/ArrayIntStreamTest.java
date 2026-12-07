package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.u.OptionalInt;

public class ArrayIntStreamTest extends TestBase {

    private IntStream createStream(int... elements) {
        return IntStream.of(elements);
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final java.util.concurrent.atomic.AtomicInteger closeCount = new java.util.concurrent.atomic.AtomicInteger();
        final IntStream source = createStream(1, 2, 3).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testFilter() {
        int[] result = createStream(1, 2, 3, 4, 5).filter(n -> n % 2 == 0).toArray();
        assertArrayEquals(new int[] { 2, 4 }, result);
    }

    @Test
    public void testStep() {
        int[] result = createStream(1, 2, 3, 4, 5, 6).step(2).toArray();
        assertArrayEquals(new int[] { 1, 3, 5 }, result);
    }

    @Test
    public void testStepIteratorCountConsumes() {
        IntIterator iter = createStream(1, 2, 3, 4, 5, 6).step(2).iterator();
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testStep_One() {
        int[] result = createStream(1, 2, 3).step(1).toArray();
        assertArrayEquals(new int[] { 1, 2, 3 }, result);
    }

    @Test
    public void testStep_Three() {
        int[] result = createStream(1, 2, 3, 4, 5, 6, 7).step(3).toArray();
        assertArrayEquals(new int[] { 1, 4, 7 }, result);
    }

    @Test
    public void testMap() {
        int[] result = createStream(1, 2, 3).map(n -> n * 2).toArray();
        assertArrayEquals(new int[] { 2, 4, 6 }, result);
    }

    @Test
    public void testFlatmap() {
        int[] result = createStream(1, 2, 3).flatMapArray(n -> new int[] { n, n * 10 }).toArray();
        assertArrayEquals(new int[] { 1, 10, 2, 20, 3, 30 }, result);
    }

    @Test
    public void testFlatmap_EmptyResult() {
        int[] result = createStream(1, 2, 3).flatMapArray(n -> new int[0]).toArray();
        assertArrayEquals(new int[0], result);
    }

    @Test
    public void testDistinct() {
        int[] result = createStream(1, 2, 2, 3, 3, 3).distinct().toArray();
        assertArrayEquals(new int[] { 1, 2, 3 }, result);
    }

    @Test
    public void testLimit() {
        int[] result = createStream(1, 2, 3, 4, 5).limit(3).toArray();
        assertArrayEquals(new int[] { 1, 2, 3 }, result);
    }

    @Test
    public void testLimit_ExceedsSize() {
        int[] result = createStream(1, 2, 3).limit(100).toArray();
        assertArrayEquals(new int[] { 1, 2, 3 }, result);
    }

    @Test
    public void testLimit_Zero() {
        int[] result = createStream(1, 2, 3).limit(0).toArray();
        assertArrayEquals(new int[0], result);
    }

    @Test
    public void testLimit_Negative() {
        assertThrows(IllegalArgumentException.class, () -> createStream(1, 2, 3).limit(-1).toArray());
    }

    @Test
    public void testSkip() {
        int[] result = createStream(1, 2, 3, 4, 5).skip(2).toArray();
        assertArrayEquals(new int[] { 3, 4, 5 }, result);
    }

    @Test
    public void testSkip_All() {
        int[] result = createStream(1, 2, 3).skip(10).toArray();
        assertArrayEquals(new int[0], result);
    }

    @Test
    public void testSkip_Zero() {
        int[] result = createStream(1, 2, 3).skip(0).toArray();
        assertArrayEquals(new int[] { 1, 2, 3 }, result);
    }

    @Test
    public void testSkip_Negative() {
        assertThrows(IllegalArgumentException.class, () -> createStream(1, 2, 3).skip(-1).toArray());
    }

    @Test
    public void testTop() {
        int[] result = createStream(5, 2, 8, 1, 9, 3).top(3).toArray();
        assertEquals(3, result.length);
        int[] sorted = result.clone();
        Arrays.sort(sorted);
        assertEquals(5, sorted[0]);
        assertEquals(8, sorted[1]);
        assertEquals(9, sorted[2]);
    }

    @Test
    public void testTopWithComparator() {
        int[] result = createStream(5, 2, 8, 1, 9, 3).top(3, Comparator.naturalOrder()).toArray();
        assertEquals(3, result.length);
        int[] sorted = result.clone();
        Arrays.sort(sorted);
        assertEquals(5, sorted[0]);
        assertEquals(8, sorted[1]);
        assertEquals(9, sorted[2]);
    }

    @Test
    public void testToArray() {
        int[] result = createStream(3, 1, 2).toArray();
        assertArrayEquals(new int[] { 3, 1, 2 }, result);
    }

    @Test
    public void testSorted() {
        int[] result = createStream(3, 1, 4, 1, 5, 9, 2, 6).sorted().toArray();
        assertArrayEquals(new int[] { 1, 1, 2, 3, 4, 5, 6, 9 }, result);
    }

    @Test
    public void testToArray_Empty() {
        int[] result = createStream().toArray();
        assertArrayEquals(new int[0], result);
    }

    @Test
    public void testMin() {
        OptionalInt min = createStream(5, 2, 8, 1, 9).min();
        assertTrue(min.isPresent());
        assertEquals(1, min.getAsInt());
    }

    @Test
    public void testMin_SingleElement() {
        OptionalInt min = createStream(42).min();
        assertTrue(min.isPresent());
        assertEquals(42, min.getAsInt());
    }

    @Test
    public void testMin_Empty() {
        OptionalInt min = createStream().min();
        assertFalse(min.isPresent());
    }

    @Test
    public void testMax() {
        OptionalInt max = createStream(5, 2, 8, 1, 9).max();
        assertTrue(max.isPresent());
        assertEquals(9, max.getAsInt());
    }

    @Test
    public void testMax_SingleElement() {
        OptionalInt max = createStream(42).max();
        assertTrue(max.isPresent());
        assertEquals(42, max.getAsInt());
    }

    @Test
    public void testMax_Empty() {
        OptionalInt max = createStream().max();
        assertFalse(max.isPresent());
    }

    @Test
    public void testKthLargest() {
        com.landawn.abacus.util.u.OptionalInt result = createStream(5, 2, 8, 1, 9, 3).kthLargest(1);
        assertTrue(result.isPresent());
        assertEquals(9, result.get());
    }

    @Test
    public void testKthLargest_Second() {
        com.landawn.abacus.util.u.OptionalInt result = createStream(5, 2, 8, 1, 9, 3).kthLargest(2);
        assertTrue(result.isPresent());
        assertEquals(8, result.get());
    }

    @Test
    public void testKthLargest_Empty() {
        com.landawn.abacus.util.u.OptionalInt result = createStream().kthLargest(1);
        assertFalse(result.isPresent());
    }

    @Test
    public void testSum() {
        assertEquals(15, createStream(1, 2, 3, 4, 5).sum());
    }

    @Test
    public void testCount() {
        assertEquals(5L, createStream(1, 2, 3, 4, 5).count());
    }

    @Test
    public void testToJdkStream() {
        java.util.stream.IntStream jdkStream = createStream(1, 2, 3, 4, 5).toJdkStream();
        assertNotNull(jdkStream);
        assertEquals(15, jdkStream.sum());
    }

    @Test
    public void testToJdkStream_Empty() {
        java.util.stream.IntStream jdkStream = createStream().toJdkStream();
        assertNotNull(jdkStream);
        assertEquals(0L, jdkStream.count());
    }

    @Test
    public void testCycled() {
        List<Integer> result = createStream(1, 2, 3).cycled(2).boxed().toList();
        assertEquals(6, result.size());
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3), result);
    }

    @Test
    public void testCycled_One() {
        List<Integer> result = createStream(1, 2, 3).cycled(1).boxed().toList();
        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    public void testCycled_Zero() {
        List<Integer> result = createStream(1, 2, 3).cycled(0).boxed().toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testPrimitiveMapToObjIteratorTypedArrayNullTerminatesOversizedArray() {
        assertOversizedArrayNullTerminated(ByteStream.of((byte) 1, (byte) 2).mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(CharStream.of('a', 'b').mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(ShortStream.of((short) 1, (short) 2).mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(IntStream.of(1, 2).mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(LongStream.of(1L, 2L).mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(FloatStream.of(1.0f, 2.0f).mapToObj(e -> "v"));
        assertOversizedArrayNullTerminated(DoubleStream.of(1.0d, 2.0d).mapToObj(e -> "v"));
    }

    private String[] staleArray() {
        return new String[] { "old0", "old1", "stale" };
    }

    private void assertOversizedArrayNullTerminated(final Stream<String> stream) {
        try (stream) {
            final String[] actual = stream.iterator().toArray(staleArray());

            assertArrayEquals(new String[] { "v", "v", null }, actual);
            assertNull(actual[2]);
        }
    }

    @Test
    public void testConstructorWithCloseHandlers() {
        final AtomicInteger closed = new AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();
        handlers.add(StreamBase.LocalRunnable.wrap((Runnable) closed::incrementAndGet));
        try (ArrayIntStream s = new ArrayIntStream(new int[] { 1, 2, 3 }, handlers)) {
            assertEquals(6, s.sum());
        }
        assertEquals(1, closed.get());
    }

    @Test
    public void testTopZero() {
        assertEquals(0, IntStream.of(3, 1, 2).top(0, Comparator.naturalOrder()).count());
    }

    @Test
    public void testSortedMinMaxKthLargest() {
        final int[] sorted = { 1, 2, 3 };
        assertEquals(1, new ArrayIntStream(sorted, true, null).min().getAsInt());
        assertEquals(3, new ArrayIntStream(sorted, true, null).max().getAsInt());
        assertEquals(2, new ArrayIntStream(sorted, true, null).kthLargest(2).getAsInt());
    }

    @Test
    public void testToJdkStreamParallelWithoutCloseHandlers() {
        final java.util.stream.IntStream jdk = new ParallelArrayIntStream(new int[] { 1, 2, 3 }, 0, 3, false, 0, null, null, false, null).toJdkStream();
        assertTrue(jdk.isParallel());
        assertEquals(6, jdk.sum());
    }

    @Test
    public void testFlatMapNullMappedStream() {
        assertArrayEquals(new int[] { 1, 3 }, IntStream.of(1, 2, 3).flatMap(x -> x == 2 ? null : IntStream.of(x)).toArray());
    }

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Integer, List<Integer>, List<Integer>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Integer>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Integer>> grouped = IntStream.of(1, 2, 3).groupTo(e -> e == 2, identityFinish);

        assertEquals(java.util.Arrays.asList((Integer) 1, (Integer) 3), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Integer) 2), grouped.get(true));
    }

    /**
     * The range constructor treats a {@code null} array as an empty array, so every operation sees an empty stream.
     */
    @Test
    public void testNullArrayRangeConstructorBehavesAsEmpty() {
        assertEquals(0, new ArrayIntStream(null, 0, 0).toArray().length);
        assertEquals(0, new ArrayIntStream(null, 0, 0, null).sorted().toArray().length);
        assertEquals(0L, new ArrayIntStream(null, 0, 0, true, null).count());
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayIntStream(null, 0, 1));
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

        assertThrows(NullPointerException.class, () -> new ArrayIntStream((int[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(IntStream.of(5).distinct());
        assertReportsSorted(new ArrayIntStream(new int[] { 3, 1 }, 1, 1).distinct());
        assertReportsSorted(IntStream.of(3, 1).limit(0));
        assertReportsSorted(IntStream.of(3, 1).skip(2));
        assertReportsSorted(IntStream.of(3, 1).skip(5));
        assertReportsSorted(IntStream.of(3, 1).top(0));
        assertReportsSorted(new ArrayIntStream(new int[] { 3, 1 }, 1, 1).top(2));
        assertReportsSorted(new ArrayIntStream(new int[] { 3, 1 }, 1, 1).top(2, java.util.Comparator.reverseOrder()));

        assertArrayEquals(new int[] { 5 }, IntStream.of(5).distinct().sorted().toArray());
        assertEquals(0, IntStream.of(3, 1).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final IntStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final IntStream cycled = IntStream.of(5).cycled();
        final IntStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new int[] { 5, 5, 5 }, sorted.limit(3).toArray());
    }

    /**
     * {@code top(n, Comparators.naturalOrder())} returns the elements in the order {@code N.top} produces for that
     * comparator, also for {@code n > 64} where {@code N.top} selects in place instead of using a heap.
     */
    @Test
    public void testTopComparatorsNaturalOrderKeepsNTopElementOrder() {
        final java.util.Random rand = new java.util.Random(20261124L);
        final int[] a = new int[1000];

        for (int i = 0; i < a.length; i++) {
            final int v = rand.nextInt(400) - 200;
            a[i] = v;
        }

        final java.util.Comparator<Integer> natural = com.landawn.abacus.util.Comparators.naturalOrder();

        for (final int n : new int[] { 1, 64, 65, 100, 250, 979 }) {
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 0, a.length, n, natural), IntStream.of(a.clone()).top(n, natural).toArray(), "n=" + n);
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 13, 993, n, natural), IntStream.of(a.clone(), 13, 993).top(n, natural).toArray(),
                    "range n=" + n);
        }
    }

    @Test
    public void testWave7Fixes_distinctOnEachDropWhileAppendIfEmptyCycledAndGroupToNullContainer() {
        // Primitive IntDistinctSet handles 0, MIN_VALUE, MAX_VALUE, duplicates
        assertArrayEquals(new int[] { 0, Integer.MIN_VALUE, Integer.MAX_VALUE, 1, -1 },
                IntStream.of(0, 0, Integer.MIN_VALUE, Integer.MAX_VALUE, 0, 1, -1, Integer.MIN_VALUE, 1).distinct().toArray());

        // Double distinct preserves -0.0 vs +0.0 and collapses distinct NaN bit patterns
        final double[] dDistinct = DoubleStream.of(0.0, -0.0, 0.0, Double.NaN, Double.longBitsToDouble(0x7ff8000000000001L), -0.0).distinct().toArray();
        assertEquals(3, dDistinct.length);
        assertEquals(0L, Double.doubleToRawLongBits(dDistinct[0]));
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(dDistinct[1]));
        assertTrue(Double.isNaN(dDistinct[2]));

        // onEach advances past failing element
        final com.landawn.abacus.util.IntIterator onEachIter = IntStream.of(10, 20, 30).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, onEachIter::nextInt);
        assertEquals(20, onEachIter.nextInt());
        assertEquals(30, onEachIter.nextInt());

        // dropWhile bulk count/toArray/toList
        assertEquals(3L, IntStream.of(1, 2, 3, 4, 5).dropWhile(x -> x < 3).count());
        assertArrayEquals(new int[] { 3, 4, 5 }, IntStream.of(1, 2, 3, 4, 5).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new int[] { 3, 4, 5 }, IntStream.of(1, 2, 3, 4, 5).dropWhile(x -> x < 3).toIntList().toArray());

        // appendIfEmpty supportsFailureAtomicAdvance -> O(1) skip over huge cycled fallback
        assertArrayEquals(new int[] { 2 }, IntStream.empty().appendIfEmpty(() -> IntStream.of(1, 2, 3).cycled()).skip(1_000_000_000L).limit(1).toArray());

        // appendIfEmpty self-return throws IllegalStateException instead of StackOverflowError
        final IntStream[] selfRef = new IntStream[1];
        selfRef[0] = IntStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertThrows(IllegalStateException.class, () -> selfRef[0].count());

        // appendIfEmpty throwing close handler on rejected stream leaves iterator empty
        final IntStream[] outerRef = new IntStream[1];
        outerRef[0] = IntStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return IntStream.of(7, 8).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final com.landawn.abacus.util.IntIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());

        // cycled(rounds) bulk toArray / toList (including after partial skip)
        assertArrayEquals(new int[] { 1, 2, 1, 2, 1, 2 }, IntStream.of(1, 2).cycled(3).toArray());
        assertArrayEquals(new int[] { 2, 1, 2, 1, 2 }, IntStream.of(1, 2).cycled(3).skip(1).toIntList().toArray());

        // groupTo with null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final java.util.concurrent.atomic.AtomicInteger supplierCalls = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.Map<String, String> grouped = IntStream.of(1, 2, 3, 4).groupTo(v -> "k", java.util.stream.Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), java.util.HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));

        // ByteStream kthLargest >64 elements, toSet/distinct early stop at 256, summaryStatistics
        final byte[] bigBytes = new byte[1024];
        for (int i = 0; i < bigBytes.length; i++) {
            bigBytes[i] = (byte) (i - 128);
        }
        assertEquals((byte) 127, ByteStream.of(bigBytes).kthLargest(1).get());
        assertEquals((byte) 126, ByteStream.of(bigBytes).kthLargest(5).get());
        assertEquals((byte) -128, ByteStream.of(bigBytes).kthLargest(1024).get());
        assertEquals(256, ByteStream.of(bigBytes).distinct().count());
        assertEquals(256, ByteStream.of(bigBytes).toSet().size());
        final com.landawn.abacus.util.ByteSummaryStatistics bss = ByteStream.of((byte) -10, (byte) 5, (byte) 20).summaryStatistics();
        assertEquals(3L, bss.getCount());
        assertEquals((byte) -10, bss.getMin());
        assertEquals((byte) 20, bss.getMax());
        assertEquals(15L, bss.getSum());
    }

    @Test
    public void testFlatMapReleaseOnFailureGroupToNullFinisherDistinctCloseAndCycledDropWhileFastPaths() {
        // 1. flatMap releaseOnFailure closes adopted stream and attaches suppressed close failure when iteratorEx() throws
        final IllegalStateException iterBoom = new IllegalStateException("iteratorEx boom");
        final IllegalArgumentException closeBoom = new IllegalArgumentException("close boom");
        final java.util.concurrent.atomic.AtomicReference<IntStream> subRef = new java.util.concurrent.atomic.AtomicReference<>();
        final IntStream outerFlat = IntStream.of(1, 2).flatMap(v -> {
            final IntStream s = new IteratorIntStream(IntIteratorEx.EMPTY) {
                @Override
                IntIteratorEx iteratorEx() {
                    throw iterBoom;
                }
            }.onClose(() -> {
                throw closeBoom;
            });
            subRef.set(s);
            return s;
        });
        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> outerFlat.iteratorEx().hasNext());
        org.junit.jupiter.api.Assertions.assertSame(iterBoom, thrown);
        assertTrue(subRef.get().isClosed());
        assertEquals(1, thrown.getSuppressed().length);
        org.junit.jupiter.api.Assertions.assertSame(closeBoom, thrown.getSuppressed()[0]);

        // 2. groupTo with non-identity Collector returning null finisher throws NullPointerException
        final java.util.stream.Collector<Integer, java.util.List<Integer>, String> nullFinisherCollector = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<java.util.List<Integer>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<java.util.List<Integer>, Integer> accumulator() {
                return java.util.List::add;
            }

            @Override
            public java.util.function.BinaryOperator<java.util.List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<java.util.List<Integer>, String> finisher() {
                return null;
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.Collections.emptySet();
            }
        };
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2).groupTo(x -> "k", nullFinisherCollector, java.util.HashMap::new));

        // 3. distinct() mid-iteration close() stops iteration on IntStream, LongStream, FloatStream, DoubleStream
        final IntStream distinctInt = IntStream.of(1, 2, 1, 3).distinct();
        final IntIteratorEx dIntIt = distinctInt.iteratorEx();
        assertEquals(1, dIntIt.nextInt());
        distinctInt.close();
        assertFalse(dIntIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, dIntIt::nextInt);

        final LongStream distinctLong = LongStream.of(1L, 2L, 1L, 3L).distinct();
        final LongIteratorEx dLongIt = distinctLong.iteratorEx();
        assertEquals(1L, dLongIt.nextLong());
        distinctLong.close();
        assertFalse(dLongIt.hasNext());

        final FloatStream distinctFloat = FloatStream.of(1f, 2f, 1f, 3f).distinct();
        final FloatIteratorEx dFloatIt = distinctFloat.iteratorEx();
        assertEquals(1f, dFloatIt.nextFloat());
        distinctFloat.close();
        assertFalse(dFloatIt.hasNext());

        final DoubleStream distinctDouble = DoubleStream.of(1.0, 2.0, 1.0, 3.0).distinct();
        final DoubleIteratorEx dDoubleIt = distinctDouble.iteratorEx();
        assertEquals(1.0, dDoubleIt.nextDouble());
        distinctDouble.close();
        assertFalse(dDoubleIt.hasNext());

        // 4. dropWhile & cycled(long) iteratorEx() bulk methods (count, toArray, toList) across primitive streams
        final IntIteratorEx dropSome = IntStream.of(1, 2, 3, 4, 5).dropWhile(x -> x < 3).iteratorEx();
        assertEquals(3, dropSome.nextInt());
        assertArrayEquals(new int[] { 4, 5 }, dropSome.toArray());
        assertEquals(0L, IntStream.of(1, 2, 3).dropWhile(x -> true).iteratorEx().count());
        assertTrue(IntStream.of(1, 2, 3).dropWhile(x -> true).iteratorEx().toList().isEmpty());

        assertEquals(2L, ByteStream.of((byte) 1, (byte) 2, (byte) 3).dropWhile(x -> x < 2).iteratorEx().count());
        assertArrayEquals(new char[] { 'b', 'c' }, CharStream.of('a', 'b', 'c').dropWhile(x -> x < 'b').iteratorEx().toArray());
        assertEquals(2, ShortStream.of((short) 1, (short) 2, (short) 3).dropWhile(x -> x < 2).iteratorEx().toList().size());
        assertEquals(2L, LongStream.of(1L, 2L, 3L).dropWhile(x -> x < 2L).iteratorEx().count());
        assertArrayEquals(new float[] { 2f, 3f }, FloatStream.of(1f, 2f, 3f).dropWhile(x -> x < 2f).iteratorEx().toArray());
        assertEquals(2, DoubleStream.of(1.0, 2.0, 3.0).dropWhile(x -> x < 2.0).iteratorEx().toList().size());

        // cycled(6) partial consumption to round boundary (cursor == toIndex) + multi-round doubling + OOME guard
        final IntIteratorEx cycArrIt = IntStream.of(10, 20).cycled(6).iteratorEx();
        assertEquals(10, cycArrIt.nextInt());
        assertEquals(20, cycArrIt.nextInt());
        assertArrayEquals(new int[] { 10, 20, 10, 20, 10, 20, 10, 20, 10, 20 }, cycArrIt.toArray());

        final IntIteratorEx cycListIt = IntStream.of(10, 20).cycled(6).iteratorEx();
        assertEquals(10, cycListIt.nextInt());
        assertEquals(20, cycListIt.nextInt());
        assertArrayEquals(new int[] { 10, 20, 10, 20, 10, 20, 10, 20, 10, 20 }, cycListIt.toList().toArray());

        // 2026-11-27 owner decision: the size is checked before allocating -> IllegalStateException (was OutOfMemoryError)
        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2).cycled(Long.MAX_VALUE).iteratorEx().toArray());
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final AtomicInteger arrayMapperCalls = new AtomicInteger();
        try (IntStream s = IntStream.of(1, 2, 3).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new int[] { v, v + 10, v + 20 };
        })) {
            final IntIteratorEx it = s.iteratorEx();
            assertEquals(1, it.nextInt());
            s.close();
            assertFalse(it.hasNext());
            assertThrows(java.util.NoSuchElementException.class, it::nextInt);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<IntStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(IntStream.of(1, 2).flatmap(v -> new java.util.AbstractCollection<Integer>() {
            @Override
            public java.util.Iterator<Integer> iterator() {
                return new java.util.Iterator<Integer>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Integer next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final IntIteratorEx closingIt = ref.get().iteratorEx();
        assertFalse(closingIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingIt::nextInt);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(IntStream.of(1, 2).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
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
            assertTrue(IntStream.of(1, 2, 3, 4).flatmap(v -> Arrays.asList(v, v + 10)).parallel(2).anyMatch(v -> v == 11));
            assertTrue(IntStream.of(1, 2, 3, 4).flatmapToObj(v -> Arrays.asList("a" + v, "b" + v)).parallel(2).anyMatch("b1"::equals));
        }
    }

    @Test
    public void testIntegralSumAndAverageDelegateToN() {
        // Array{Int,Long,Short,Char,Byte}Stream sum()/average() delegate to N.sum/N.average over the backing range: same
        // values and the same ArithmeticException on an int-range overflow; an empty range stays an empty OptionalDouble.
        final java.util.Random rnd = new java.util.Random(20261128);

        for (int t = 0; t < 20_000; t++) {
            final int len = rnd.nextInt(10);
            final int n = len + 2;
            final int from = rnd.nextInt(2);
            final int to = from + len;
            final int[] ints = new int[n];
            final long[] longs = new long[n];
            final short[] shorts = new short[n];
            final char[] chars = new char[n];
            final byte[] bytes = new byte[n];

            for (int i = 0; i < n; i++) {
                ints[i] = rnd.nextInt(4) == 0 ? (rnd.nextBoolean() ? Integer.MAX_VALUE : Integer.MIN_VALUE) : rnd.nextInt();
                longs[i] = rnd.nextInt(4) == 0 ? (rnd.nextBoolean() ? Long.MAX_VALUE : Long.MIN_VALUE) : rnd.nextLong();
                shorts[i] = (short) rnd.nextInt();
                chars[i] = (char) rnd.nextInt();
                bytes[i] = (byte) rnd.nextInt();
            }

            assertEquals(outcome(() -> com.landawn.abacus.util.N.sum(ints, from, to)), outcome(() -> IntStream.of(ints, from, to).sum()));
            assertEquals(com.landawn.abacus.util.N.sum(longs, from, to), LongStream.of(longs, from, to).sum());
            assertEquals(com.landawn.abacus.util.N.sum(shorts, from, to), ShortStream.of(shorts, from, to).sum());
            assertEquals(com.landawn.abacus.util.N.sum(chars, from, to), CharStream.of(chars, from, to).sum());
            assertEquals(com.landawn.abacus.util.N.sum(bytes, from, to), ByteStream.of(bytes, from, to).sum());

            if (from == to) {
                assertFalse(IntStream.of(ints, from, to).average().isPresent());
                assertFalse(LongStream.of(longs, from, to).average().isPresent());
                assertFalse(ShortStream.of(shorts, from, to).average().isPresent());
                assertFalse(CharStream.of(chars, from, to).average().isPresent());
                assertFalse(ByteStream.of(bytes, from, to).average().isPresent());
            } else {
                assertEquals(com.landawn.abacus.util.N.average(ints, from, to), IntStream.of(ints, from, to).average().orElseThrow());
                assertEquals(com.landawn.abacus.util.N.average(longs, from, to), LongStream.of(longs, from, to).average().orElseThrow());
                assertEquals(com.landawn.abacus.util.N.average(shorts, from, to), ShortStream.of(shorts, from, to).average().orElseThrow());
                assertEquals(com.landawn.abacus.util.N.average(chars, from, to), CharStream.of(chars, from, to).average().orElseThrow());
                assertEquals(com.landawn.abacus.util.N.average(bytes, from, to), ByteStream.of(bytes, from, to).average().orElseThrow());
            }
        }

        assertThrows(ArithmeticException.class, () -> IntStream.of(Integer.MAX_VALUE, 1).sum());
        assertEquals((Integer.MAX_VALUE + 1.0) / 2, IntStream.of(Integer.MAX_VALUE, 1).average().orElseThrow());
    }

    private static Object outcome(final java.util.concurrent.Callable<Object> call) {
        try {
            return call.call();
        } catch (final Exception e) {
            return e.getClass();
        }
    }
}
