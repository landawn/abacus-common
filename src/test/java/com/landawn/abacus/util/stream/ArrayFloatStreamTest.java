package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ArrayFloatStreamTest extends TestBase {

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Float, List<Float>, List<Float>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Float>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Float>, Float> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Float>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Float>, List<Float>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Float>> grouped = FloatStream.of(1f, 2f, 3f).groupTo(e -> e == 2f, identityFinish);

        assertEquals(java.util.Arrays.asList((Float) 1f, (Float) 3f), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Float) 2f), grouped.get(true));
    }

    /**
     * The range constructor treats a {@code null} array as an empty array, so every operation sees an empty stream.
     */
    @Test
    public void testNullArrayRangeConstructorBehavesAsEmpty() {
        assertEquals(0, new ArrayFloatStream(null, 0, 0).toArray().length);
        assertEquals(0, new ArrayFloatStream(null, 0, 0, null).sorted().toArray().length);
        assertEquals(0L, new ArrayFloatStream(null, 0, 0, true, null).count());
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayFloatStream(null, 0, 1));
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

        assertThrows(NullPointerException.class, () -> new ArrayFloatStream((float[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(FloatStream.of(5f).distinct());
        assertReportsSorted(new ArrayFloatStream(new float[] { 3f, 1f }, 1, 1).distinct());
        assertReportsSorted(FloatStream.of(3f, 1f).limit(0));
        assertReportsSorted(FloatStream.of(3f, 1f).skip(2));
        assertReportsSorted(FloatStream.of(3f, 1f).skip(5));
        assertReportsSorted(FloatStream.of(3f, 1f).top(0));
        assertReportsSorted(new ArrayFloatStream(new float[] { 3f, 1f }, 1, 1).top(2));
        assertReportsSorted(new ArrayFloatStream(new float[] { 3f, 1f }, 1, 1).top(2, java.util.Comparator.reverseOrder()));

        assertArrayEquals(new float[] { 5f }, FloatStream.of(5f).distinct().sorted().toArray());
        assertEquals(0, FloatStream.of(3f, 1f).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final FloatStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final FloatStream cycled = FloatStream.of(5f).cycled();
        final FloatStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new float[] { 5f, 5f, 5f }, sorted.limit(3).toArray());
    }

    /**
     * {@code top(n, Comparators.naturalOrder())} returns the elements in the order {@code N.top} produces for that
     * comparator, also for {@code n > 64} where {@code N.top} selects in place instead of using a heap.
     */
    @Test
    public void testTopComparatorsNaturalOrderKeepsNTopElementOrder() {
        final java.util.Random rand = new java.util.Random(20261124L);
        final float[] a = new float[1000];

        for (int i = 0; i < a.length; i++) {
            final int v = rand.nextInt(400) - 200;
            a[i] = v / 4f;
        }

        a[7] = Float.NaN;
        a[8] = -0.0f;
        a[9] = 0.0f;
        a[500] = Float.NaN;

        final java.util.Comparator<Float> natural = com.landawn.abacus.util.Comparators.naturalOrder();

        for (final int n : new int[] { 1, 64, 65, 100, 250, 979 }) {
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 0, a.length, n, natural), FloatStream.of(a.clone()).top(n, natural).toArray(), "n=" + n);
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 13, 993, n, natural), FloatStream.of(a.clone(), 13, 993).top(n, natural).toArray(),
                    "range n=" + n);
        }
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final java.util.concurrent.atomic.AtomicInteger arrayMapperCalls = new java.util.concurrent.atomic.AtomicInteger();
        try (FloatStream s = FloatStream.of(1f, 2f, 3f).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new float[] { v, v + 10f, v + 20f };
        })) {
            final FloatIteratorEx it = s.iteratorEx();
            assertEquals(1f, it.nextFloat());
            s.close();
            org.junit.jupiter.api.Assertions.assertFalse(it.hasNext());
            assertThrows(java.util.NoSuchElementException.class, it::nextFloat);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<FloatStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(FloatStream.of(1f, 2f).flatmap(v -> new java.util.AbstractCollection<Float>() {
            @Override
            public java.util.Iterator<Float> iterator() {
                return new java.util.Iterator<Float>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Float next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final FloatIteratorEx closingIt = ref.get().iteratorEx();
        org.junit.jupiter.api.Assertions.assertFalse(closingIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingIt::nextFloat);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(FloatStream.of(1f, 2f).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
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
        org.junit.jupiter.api.Assertions.assertFalse(closingObjIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingObjIt::next);

        for (int i = 0; i < 5; i++) {
            org.junit.jupiter.api.Assertions
                    .assertTrue(FloatStream.of(1f, 2f, 3f, 4f).flatmap(v -> java.util.Arrays.asList(v, v + 10f)).parallel(2).anyMatch(v -> v == 11f));
            org.junit.jupiter.api.Assertions.assertTrue(
                    FloatStream.of(1f, 2f, 3f, 4f).flatmapToObj(v -> java.util.Arrays.asList("a" + v, "b" + v)).parallel(2).anyMatch("b1.0"::equals));
        }
    }
}
