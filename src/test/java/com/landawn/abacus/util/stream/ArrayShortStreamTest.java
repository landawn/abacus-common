package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.NoSuchElementException;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ArrayShortStreamTest extends TestBase {

    @Test
    public void testCycledAndCycledRoundsAdvanceCountAndOverflow() {
        // Infinite cycled(): O(1) large skip/advance across many rounds.
        assertArrayEquals(new short[] { 2, 3, 1, 2 }, ShortStream.of((short) 1, (short) 2, (short) 3).cycled().skip(1_000_000L).limit(4).toArray());
        assertEquals(0L, ShortStream.empty().cycled().count());

        // Finite cycled(rounds): O(1) skip/advance and count.
        assertArrayEquals(new short[] { 20, 10, 20 }, ShortStream.of((short) 10, (short) 20).cycled(5).skip(7).toArray());
        assertEquals(6L, ShortStream.of((short) 1, (short) 2, (short) 3).cycled(3).skip(3).count());
        assertEquals(0L, ShortStream.of((short) 1, (short) 2).cycled(2).skip(10).count());

        // Partial consumption + count() at round boundary (cursor == toIndex).
        final ShortIteratorEx iter = ShortStream.of((short) 1, (short) 2).cycled(4).iteratorEx();
        assertEquals((short) 1, iter.nextShort());
        assertEquals((short) 2, iter.nextShort());
        assertEquals(6L, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0L, iter.count());
        assertThrows(NoSuchElementException.class, iter::nextShort);

        // Single-element Long.MAX_VALUE rounds fits exactly in long without overflow.
        assertEquals(Long.MAX_VALUE, ShortStream.of((short) 7).cycled(Long.MAX_VALUE).count());

        // Multi-element Long.MAX_VALUE rounds must fail fast in O(1) with ArithmeticException.
        assertThrows(ArithmeticException.class, () -> ShortStream.of((short) 1, (short) 2).cycled(Long.MAX_VALUE).count());
        final ShortStream overflowStream = ShortStream.of((short) 1, (short) 2, (short) 3).cycled(Long.MAX_VALUE / 2);
        assertThrows(ArithmeticException.class, overflowStream::count);
        assertTrue(overflowStream.isClosed());
    }

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Short, List<Short>, List<Short>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Short>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Short>, Short> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Short>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Short>, List<Short>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Short>> grouped = ShortStream.of((short) 1, (short) 2, (short) 3).groupTo(e -> e == (short) 2, identityFinish);

        assertEquals(java.util.Arrays.asList((Short) (short) 1, (Short) (short) 3), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Short) (short) 2), grouped.get(true));
    }

    /**
     * The range constructor treats a {@code null} array as an empty array, so every operation sees an empty stream.
     */
    @Test
    public void testNullArrayRangeConstructorBehavesAsEmpty() {
        assertEquals(0, new ArrayShortStream(null, 0, 0).toArray().length);
        assertEquals(0, new ArrayShortStream(null, 0, 0, null).sorted().toArray().length);
        assertEquals(0L, new ArrayShortStream(null, 0, 0, true, null).count());
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayShortStream(null, 0, 1));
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

        assertThrows(NullPointerException.class, () -> new ArrayShortStream((short[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(ShortStream.of((short) 5).distinct());
        assertReportsSorted(new ArrayShortStream(new short[] { (short) 3, (short) 1 }, 1, 1).distinct());
        assertReportsSorted(ShortStream.of((short) 3, (short) 1).limit(0));
        assertReportsSorted(ShortStream.of((short) 3, (short) 1).skip(2));
        assertReportsSorted(ShortStream.of((short) 3, (short) 1).skip(5));
        assertReportsSorted(ShortStream.of((short) 3, (short) 1).top(0));
        assertReportsSorted(new ArrayShortStream(new short[] { (short) 3, (short) 1 }, 1, 1).top(2));
        assertReportsSorted(new ArrayShortStream(new short[] { (short) 3, (short) 1 }, 1, 1).top(2, java.util.Comparator.reverseOrder()));

        assertArrayEquals(new short[] { (short) 5 }, ShortStream.of((short) 5).distinct().sorted().toArray());
        assertEquals(0, ShortStream.of((short) 3, (short) 1).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final ShortStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final ShortStream cycled = ShortStream.of((short) 5).cycled();
        final ShortStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new short[] { (short) 5, (short) 5, (short) 5 }, sorted.limit(3).toArray());
    }

    /**
     * {@code top(n, Comparators.naturalOrder())} returns the elements in the order {@code N.top} produces for that
     * comparator, also for {@code n > 64} where {@code N.top} selects in place instead of using a heap.
     */
    @Test
    public void testTopComparatorsNaturalOrderKeepsNTopElementOrder() {
        final java.util.Random rand = new java.util.Random(20261124L);
        final short[] a = new short[1000];

        for (int i = 0; i < a.length; i++) {
            final int v = rand.nextInt(400) - 200;
            a[i] = (short) v;
        }

        final java.util.Comparator<Short> natural = com.landawn.abacus.util.Comparators.naturalOrder();

        for (final int n : new int[] { 1, 64, 65, 100, 250, 979 }) {
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 0, a.length, n, natural), ShortStream.of(a.clone()).top(n, natural).toArray(), "n=" + n);
            assertArrayEquals(com.landawn.abacus.util.N.top(a, 13, 993, n, natural), ShortStream.of(a.clone(), 13, 993).top(n, natural).toArray(),
                    "range n=" + n);
        }
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final java.util.concurrent.atomic.AtomicInteger arrayMapperCalls = new java.util.concurrent.atomic.AtomicInteger();
        try (ShortStream s = ShortStream.of((short) 1, (short) 2, (short) 3).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new short[] { v, (short) (v + 10), (short) (v + 20) };
        })) {
            final ShortIteratorEx it = s.iteratorEx();
            assertEquals((short) 1, it.nextShort());
            s.close();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextShort);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<ShortStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(ShortStream.of((short) 1, (short) 2).flatmap(v -> new java.util.AbstractCollection<Short>() {
            @Override
            public java.util.Iterator<Short> iterator() {
                return new java.util.Iterator<Short>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Short next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final ShortIteratorEx closingIt = ref.get().iteratorEx();
        assertFalse(closingIt.hasNext());
        assertThrows(NoSuchElementException.class, closingIt::nextShort);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(ShortStream.of((short) 1, (short) 2).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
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
        assertThrows(NoSuchElementException.class, closingObjIt::next);

        for (int i = 0; i < 5; i++) {
            assertTrue(ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
                    .flatmap(v -> java.util.Arrays.asList(v, (short) (v + 10)))
                    .parallel(2)
                    .anyMatch(v -> v == (short) 11));
            assertTrue(ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
                    .flatmapToObj(v -> java.util.Arrays.asList("a" + v, "b" + v))
                    .parallel(2)
                    .anyMatch("b1"::equals));
        }
    }
}
