package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ArrayDoubleStreamTest extends TestBase {

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Double, List<Double>, List<Double>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Double>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Double>, Double> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Double>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Double>, List<Double>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Double>> grouped = DoubleStream.of(1d, 2d, 3d).groupTo(e -> e == 2d, identityFinish);

        assertEquals(java.util.Arrays.asList((Double) 1d, (Double) 3d), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Double) 2d), grouped.get(true));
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

        assertThrows(NullPointerException.class, () -> new ArrayDoubleStream((double[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(DoubleStream.of(5d).distinct());
        assertReportsSorted(new ArrayDoubleStream(new double[] { 3d, 1d }, 1, 1).distinct());
        assertReportsSorted(DoubleStream.of(3d, 1d).limit(0));
        assertReportsSorted(DoubleStream.of(3d, 1d).skip(2));
        assertReportsSorted(DoubleStream.of(3d, 1d).skip(5));
        assertReportsSorted(DoubleStream.of(3d, 1d).top(0));
        assertReportsSorted(new ArrayDoubleStream(new double[] { 3d, 1d }, 1, 1).top(2));
        assertReportsSorted(new ArrayDoubleStream(new double[] { 3d, 1d }, 1, 1).top(2, java.util.Comparator.reverseOrder()));

        assertArrayEquals(new double[] { 5d }, DoubleStream.of(5d).distinct().sorted().toArray());
        assertEquals(0, DoubleStream.of(3d, 1d).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final DoubleStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final DoubleStream cycled = DoubleStream.of(5d).cycled();
        final DoubleStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new double[] { 5d, 5d, 5d }, sorted.limit(3).toArray());
    }

    /**
     * {@code top(n, Comparators.naturalOrder())} returns the elements in the order {@code N.top} produces for that
     * comparator, also for {@code n > 64} where {@code N.top} selects in place instead of using a heap.
     */
    @Test
    public void testTopComparatorsNaturalOrderKeepsNTopElementOrder() {
        final java.util.Random rand = new java.util.Random(20261124L);
        final double[] a = new double[1000];

        for (int i = 0; i < a.length; i++) {
            final int v = rand.nextInt(400) - 200;
            a[i] = v / 8d;
        }

        a[7] = Double.NaN;
        a[8] = -0.0d;
        a[9] = 0.0d;
        a[500] = Double.NaN;

        final java.util.Comparator<Double> natural = com.landawn.abacus.util.Comparators.naturalOrder();

        for (final int n : new int[] { 1, 64, 65, 100, 250, 979 }) {
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 0, a.length, n, natural), DoubleStream.of(a.clone()).top(n, natural).toArray(), "n=" + n);
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 13, 993, n, natural), DoubleStream.of(a.clone(), 13, 993).top(n, natural).toArray(),
                    "range n=" + n);
        }
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final java.util.concurrent.atomic.AtomicInteger arrayMapperCalls = new java.util.concurrent.atomic.AtomicInteger();
        try (DoubleStream s = DoubleStream.of(1d, 2d, 3d).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new double[] { v, v + 10d, v + 20d };
        })) {
            final DoubleIteratorEx it = s.iteratorEx();
            assertEquals(1d, it.nextDouble());
            s.close();
            org.junit.jupiter.api.Assertions.assertFalse(it.hasNext());
            assertThrows(java.util.NoSuchElementException.class, it::nextDouble);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<DoubleStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(DoubleStream.of(1d, 2d).flatmap(v -> new java.util.AbstractCollection<Double>() {
            @Override
            public java.util.Iterator<Double> iterator() {
                return new java.util.Iterator<Double>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Double next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final DoubleIteratorEx closingIt = ref.get().iteratorEx();
        org.junit.jupiter.api.Assertions.assertFalse(closingIt.hasNext());
        assertThrows(java.util.NoSuchElementException.class, closingIt::nextDouble);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(DoubleStream.of(1d, 2d).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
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
                    .assertTrue(DoubleStream.of(1d, 2d, 3d, 4d).flatmap(v -> java.util.Arrays.asList(v, v + 10d)).parallel(2).anyMatch(v -> v == 11d));
            org.junit.jupiter.api.Assertions.assertTrue(
                    DoubleStream.of(1d, 2d, 3d, 4d).flatmapToObj(v -> java.util.Arrays.asList("a" + v, "b" + v)).parallel(2).anyMatch("b1.0"::equals));
        }
    }

    @Test
    public void testSumAndAverageMatchIteratorBackedStreamsBitForBit() {
        // ArrayDoubleStream/ArrayFloatStream sum() and average() use KahanSummation, the same algorithm as the iterator-backed
        // streams, so both give bit-identical results, including the non-finite and overflow rules. They deliberately do NOT
        // delegate to N.sum(double[]), whose exact re-scan past 2^960 can differ (see the pinned case at the end).
        final double[] special = { 0.0, -0.0, 1, -1, 0.1, 1e16, -1e16, Double.MAX_VALUE, -Double.MAX_VALUE, Math.scalb(1.0, 969), -Math.scalb(1.0, 969),
                Math.scalb(1.0, 960), -Math.scalb(1.0, 960), Double.MIN_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN };
        final java.util.Random rnd = new java.util.Random(20261128);

        for (int t = 0; t < 20_000; t++) {
            final int len = rnd.nextInt(10);
            final double[] d = new double[len];

            for (int i = 0; i < len; i++) {
                d[i] = rnd.nextInt(3) == 0 ? special[rnd.nextInt(special.length)] : (rnd.nextDouble() - 0.5) * Math.pow(10, rnd.nextInt(40) - 20);
            }

            final float[] f = new float[len];

            for (int i = 0; i < len; i++) {
                f[i] = (float) d[i];
            }

            final String ctx = java.util.Arrays.toString(d);

            assertEquals(Double.doubleToLongBits(DoubleStream.of(com.landawn.abacus.util.DoubleIterator.of(d)).sum()),
                    Double.doubleToLongBits(DoubleStream.of(d).sum()), ctx);
            assertEquals(DoubleStream.of(com.landawn.abacus.util.DoubleIterator.of(d)).average(), DoubleStream.of(d).average(), ctx);
            assertEquals(Double.doubleToLongBits(FloatStream.of(com.landawn.abacus.util.FloatIterator.of(f)).sum()),
                    Double.doubleToLongBits(FloatStream.of(f).sum()), ctx);
            assertEquals(FloatStream.of(com.landawn.abacus.util.FloatIterator.of(f)).average(), FloatStream.of(f).average(), ctx);
        }

        // Exactly where N.sum(double[]) differs: it re-scans the array exactly once the 2^960 threshold is reached, while the
        // streams keep the streaming compensated sum (the same in both stream families).
        final double[] pastThreshold = { 1e16, 1.0, 1e-20, 0x1p960, -0x1p960, -1e16, -1.0 };
        assertEquals(1e-20, com.landawn.abacus.util.N.sum(pastThreshold, 0, pastThreshold.length));
        assertEquals(Double.doubleToLongBits(DoubleStream.of(com.landawn.abacus.util.DoubleIterator.of(pastThreshold)).sum()),
                Double.doubleToLongBits(DoubleStream.of(pastThreshold).sum()));

        // The owner-ruled overflow cases (KahanSummation rulings) hold through the array-backed stream.
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.NEGATIVE_INFINITY).sum());
        assertEquals(Double.MAX_VALUE, DoubleStream.of(Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE).sum());
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(Double.MAX_VALUE, Math.scalb(1.0, 969), Math.scalb(1.0, 969)).sum());
    }
}
