package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Multiset;

public class ArrayByteStreamTest extends TestBase {

    @Test
    public void testToMultisetWithSupplierOnLargeSlicePreservesNegativeBytesAndOrder() {
        // A large slice (above the 1024 elements where the no-argument toMultiset() switches to its counting table) with a
        // non-zero fromIndex; toMultiset(supplier) itself adds one occurrence per element at every size.
        final int offset = 7;
        final int sliceLen = 1500;
        final byte[] backing = new byte[offset + sliceLen + 5];
        for (int i = 0; i < offset; i++) {
            backing[i] = (byte) 42;
        }
        // Populate slice starting with negative values, zero, max, and min in a deterministic non-sorted order.
        final byte[] pattern = { (byte) -1, (byte) -128, (byte) 127, (byte) 0, (byte) -50, (byte) 50 };
        for (int i = 0; i < sliceLen; i++) {
            backing[offset + i] = pattern[i % pattern.length];
        }
        for (int i = offset + sliceLen; i < backing.length; i++) {
            backing[i] = (byte) 99;
        }

        final Multiset<Byte> expected = new Multiset<>(LinkedHashMap.class);
        for (int i = offset; i < offset + sliceLen; i++) {
            expected.add(backing[i]);
        }

        final Multiset<Byte> actual = ByteStream.of(backing, offset, offset + sliceLen).toMultiset(() -> new Multiset<>(LinkedHashMap.class));
        assertEquals(expected, actual);
        assertEquals(sliceLen, actual.size());
        assertEquals(new ArrayList<>(expected.elementSet()), new ArrayList<>(actual.elementSet()));
        assertEquals(250, actual.getCount((byte) -1));
        assertEquals(250, actual.getCount((byte) -128));
        assertEquals(250, actual.getCount((byte) 127));
        assertEquals(0, actual.getCount((byte) 42));
        assertEquals(0, actual.getCount((byte) 99));

        // Verify full 256-byte range above threshold also preserves first-occurrence order and exact counts.
        final byte[] all256 = new byte[1280];
        for (int i = 0; i < all256.length; i++) {
            all256[i] = (byte) (127 - (i % 256));
        }
        final Multiset<Byte> allActual = ByteStream.of(all256).toMultiset(() -> new Multiset<>(LinkedHashMap.class));
        assertEquals(1280, allActual.size());
        assertEquals(256, allActual.countOfDistinctElements());
        final List<Byte> order = new ArrayList<>(allActual.elementSet());
        for (int i = 0; i < 256; i++) {
            assertEquals((byte) (127 - i), order.get(i).byteValue());
            assertEquals(5, allActual.getCount((byte) (127 - i)));
        }
    }

    @Test
    public void testCycledAndCycledRoundsAdvanceCountAndOverflow() {
        // Infinite cycled(): O(1) large skip/advance across many rounds.
        assertArrayEquals(new byte[] { 2, 3, 1, 2 }, ByteStream.of((byte) 1, (byte) 2, (byte) 3).cycled().skip(1_000_000L).limit(4).toArray());
        assertEquals(0L, ByteStream.empty().cycled().count());

        // Finite cycled(rounds): O(1) skip/advance and count.
        assertArrayEquals(new byte[] { 20, 10, 20 }, ByteStream.of((byte) 10, (byte) 20).cycled(5).skip(7).toArray());
        assertEquals(6L, ByteStream.of((byte) 1, (byte) 2, (byte) 3).cycled(3).skip(3).count());
        assertEquals(0L, ByteStream.of((byte) 1, (byte) 2).cycled(2).skip(10).count());

        // Partial consumption + count() at round boundary (cursor == toIndex).
        final ByteIteratorEx iter = ByteStream.of((byte) 1, (byte) 2).cycled(4).iteratorEx();
        assertEquals((byte) 1, iter.nextByte());
        assertEquals((byte) 2, iter.nextByte());
        assertEquals(6L, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0L, iter.count());
        assertThrows(NoSuchElementException.class, iter::nextByte);

        // Single-element Long.MAX_VALUE rounds fits exactly in long without overflow.
        assertEquals(Long.MAX_VALUE, ByteStream.of((byte) 7).cycled(Long.MAX_VALUE).count());

        // Multi-element Long.MAX_VALUE rounds must fail fast in O(1) with ArithmeticException.
        assertThrows(ArithmeticException.class, () -> ByteStream.of((byte) 1, (byte) 2).cycled(Long.MAX_VALUE).count());
        final ByteStream overflowStream = ByteStream.of((byte) 1, (byte) 2, (byte) 3).cycled(Long.MAX_VALUE / 2);
        assertThrows(ArithmeticException.class, overflowStream::count);
        assertTrue(overflowStream.isClosed());
    }

    /**
     * Sequential {@code groupTo} must not call {@code finisher()} of a downstream collector that declares
     * {@code IDENTITY_FINISH}; the accumulated containers are the result values.
     */
    @Test
    public void testGroupToSkipsFinisherOfIdentityFinishCollector() {
        final java.util.stream.Collector<Byte, List<Byte>, List<Byte>> identityFinish = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<Byte>> supplier() {
                return java.util.ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Byte>, Byte> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Byte>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Byte>, List<Byte>> finisher() {
                throw new AssertionError("finisher() must not be called for an IDENTITY_FINISH collector");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final java.util.Map<Boolean, List<Byte>> grouped = ByteStream.of((byte) 1, (byte) 2, (byte) 3).groupTo(e -> e == (byte) 2, identityFinish);

        assertEquals(java.util.Arrays.asList((Byte) (byte) 1, (Byte) (byte) 3), grouped.get(false));
        assertEquals(java.util.Arrays.asList((Byte) (byte) 2), grouped.get(true));
    }

    /**
     * The range constructor treats a {@code null} array as an empty array, so every operation sees an empty stream.
     */
    @Test
    public void testNullArrayRangeConstructorBehavesAsEmpty() {
        assertEquals(0, new ArrayByteStream(null, 0, 0).toArray().length);
        assertEquals(0, new ArrayByteStream(null, 0, 0, null).sorted().toArray().length);
        assertEquals(0L, new ArrayByteStream(null, 0, 0, true, null).count());
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayByteStream(null, 0, 1));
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

        assertThrows(NullPointerException.class, () -> new ArrayByteStream((byte[]) null, handlers));
        assertEquals(1, closed.get());
    }

    /**
     * Results that hold at most one element are trivially sorted, so they report sorted: {@code sorted()} returns the
     * same stream instead of sorting again.
     */
    @Test
    public void testEmptyAndSingleElementResultsReportSorted() {
        assertReportsSorted(ByteStream.of((byte) 5).distinct());
        assertReportsSorted(new ArrayByteStream(new byte[] { (byte) 3, (byte) 1 }, 1, 1).distinct());
        assertReportsSorted(ByteStream.of((byte) 3, (byte) 1).limit(0));
        assertReportsSorted(ByteStream.of((byte) 3, (byte) 1).skip(2));
        assertReportsSorted(ByteStream.of((byte) 3, (byte) 1).skip(5));

        assertArrayEquals(new byte[] { (byte) 5 }, ByteStream.of((byte) 5).distinct().sorted().toArray());
        assertEquals(0, ByteStream.of((byte) 3, (byte) 1).skip(5).sorted().toArray().length);
    }

    private static void assertReportsSorted(final ByteStream stream) {
        assertSame(stream, stream.sorted());
        stream.close();
    }

    /**
     * {@code cycled()} over a single element repeats one value forever, which is sorted: {@code sorted()} returns it
     * unchanged instead of trying to buffer the infinite stream.
     */
    @Test
    public void testCycledSingleElementReportsSorted() {
        final ByteStream cycled = ByteStream.of((byte) 5).cycled();
        final ByteStream sorted = cycled.sorted();

        assertSame(cycled, sorted);
        assertArrayEquals(new byte[] { (byte) 5, (byte) 5, (byte) 5 }, sorted.limit(3).toArray());
    }

    @Test
    public void testFlatmapFlatmapToObjAndFlatMapArrayCloseAndShortCircuit() {
        final java.util.concurrent.atomic.AtomicInteger arrayMapperCalls = new java.util.concurrent.atomic.AtomicInteger();
        try (ByteStream s = ByteStream.of((byte) 1, (byte) 2, (byte) 3).flatMapArray(v -> {
            arrayMapperCalls.incrementAndGet();
            return new byte[] { v, (byte) (v + 10), (byte) (v + 20) };
        })) {
            final ByteIteratorEx it = s.iteratorEx();
            assertEquals((byte) 1, it.nextByte());
            s.close();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextByte);
            assertEquals(1, arrayMapperCalls.get());
        }

        final java.util.concurrent.atomic.AtomicReference<ByteStream> ref = new java.util.concurrent.atomic.AtomicReference<>();
        ref.set(ByteStream.of((byte) 1, (byte) 2).flatmap(v -> new java.util.AbstractCollection<Byte>() {
            @Override
            public java.util.Iterator<Byte> iterator() {
                return new java.util.Iterator<Byte>() {
                    @Override
                    public boolean hasNext() {
                        ref.get().close();
                        return true;
                    }

                    @Override
                    public Byte next() {
                        return v;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        }));
        final ByteIteratorEx closingIt = ref.get().iteratorEx();
        assertFalse(closingIt.hasNext());
        assertThrows(NoSuchElementException.class, closingIt::nextByte);

        final java.util.concurrent.atomic.AtomicReference<Stream<String>> objRef = new java.util.concurrent.atomic.AtomicReference<>();
        objRef.set(ByteStream.of((byte) 1, (byte) 2).flatmapToObj(v -> new java.util.AbstractCollection<String>() {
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
            assertTrue(ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
                    .flatmap(v -> java.util.Arrays.asList(v, (byte) (v + 10)))
                    .parallel(2)
                    .anyMatch(v -> v == (byte) 11));
            assertTrue(ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
                    .flatmapToObj(v -> java.util.Arrays.asList("a" + v, "b" + v))
                    .parallel(2)
                    .anyMatch("b1"::equals));
        }
    }
}
