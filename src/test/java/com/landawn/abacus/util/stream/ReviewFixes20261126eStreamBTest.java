package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Regression tests for the 2026-11-26 external-review fixes B4 and I4d (array/parallel stream part):
 * <ul>
 * <li>B4: the parallel {@code flatMap}/{@code flatMapTo*} variants stop their workers before the upstream close
 * handlers run, instead of letting them keep pulling and mapping during the whole upstream teardown.</li>
 * <li>I4d: the unsorted {@code distinct()} of the byte/char/short array streams and the sequential
 * {@code flatMapArray} of the seven primitive array streams stop an iterator that was obtained before
 * {@code close()}.</li>
 * </ul>
 */
public class ReviewFixes20261126eStreamBTest extends TestBase {

    private static final int THREADS = 4;

    // ---------------------------------------------------------------- B4

    /**
     * Builds and runs one pipeline: {@code mapperCalls} must be incremented by every mapper call and
     * {@code upstreamOnClose} registered on the source stream (before {@code parallel}).
     */
    private interface Pipeline extends BiFunction<AtomicLong, Runnable, Object> {
    }

    private static void spin() {
        final long start = System.nanoTime();

        while (System.nanoTime() - start < 1_000) {
            // busy wait ~1 microsecond so a finite array source still has work left when the stream is closed
        }
    }

    private static void assertWorkersStoppedBeforeUpstreamClose(final String name, final Pipeline pipeline) {
        for (int k = 0; k < 3; k++) {
            final AtomicLong mapperCalls = new AtomicLong();
            final AtomicLong callsDuringUpstreamClose = new AtomicLong(-1);

            final Runnable upstreamOnClose = () -> {
                final long before = mapperCalls.get();

                try {
                    Thread.sleep(50);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                callsDuringUpstreamClose.set(mapperCalls.get() - before);
            };

            final Object result = pipeline.apply(mapperCalls, upstreamOnClose);

            assertNotNull(result, name);
            assertTrue(callsDuringUpstreamClose.get() >= 0, name + ": upstream onClose did not run");
            // At most the mapper call each worker was already inside when the stream was closed may still complete.
            assertTrue(callsDuringUpstreamClose.get() <= THREADS,
                    name + ": mapper calls during the upstream onClose = " + callsDuringUpstreamClose.get() + " (run " + k + ")");
        }
    }

    private static boolean hit(final AtomicLong mapperCalls) {
        return mapperCalls.incrementAndGet() % 20_000 == 0;
    }

    private static Iterator<Integer> infiniteObj() {
        return new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return ++i;
            }
        };
    }

    private static IntIterator infiniteInt() {
        return new IntIterator() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                return ++i;
            }
        };
    }

    private static ByteIterator infiniteByte() {
        return new ByteIterator() {
            private byte i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() {
                return ++i;
            }
        };
    }

    private static final int ARRAY_SIZE = 1_000_000;

    private static Integer[] boxedArray() {
        final Integer[] a = new Integer[ARRAY_SIZE];

        for (int i = 0; i < ARRAY_SIZE; i++) {
            a[i] = i;
        }

        return a;
    }

    private static int[] intArray() {
        final int[] a = new int[ARRAY_SIZE];

        for (int i = 0; i < ARRAY_SIZE; i++) {
            a[i] = i;
        }

        return a;
    }

    private static ParallelSettings settings(final SplitStrategy splitStrategy) {
        return new ParallelSettings(THREADS, splitStrategy, null);
    }

    @Test
    public void b4_parallelIteratorStream_flatMap_stopsWorkersBeforeUpstreamClose() {
        assertWorkersStoppedBeforeUpstreamClose("ParallelIteratorStream.flatMap",
                (calls, onClose) -> Stream.of(infiniteObj())
                        .onClose(onClose)
                        .parallel(THREADS)
                        .flatMap(x -> hit(calls) ? Stream.of(x) : Stream.<Integer> empty())
                        .findAny(x -> true)
                        .orElseNull());
    }

    @Test
    public void b4_parallelIteratorStream_flatMapToInt_stopsWorkersBeforeUpstreamClose() {
        assertWorkersStoppedBeforeUpstreamClose("ParallelIteratorStream.flatMapToInt",
                (calls, onClose) -> Stream.of(infiniteObj())
                        .onClose(onClose)
                        .parallel(THREADS)
                        .flatMapToInt(x -> hit(calls) ? IntStream.of(x) : IntStream.empty())
                        .boxed()
                        .findAny(x -> true)
                        .orElseNull());
    }

    @Test
    public void b4_parallelIteratorIntStream_flatMapAndFlatMapToObj_stopWorkersBeforeUpstreamClose() {
        assertWorkersStoppedBeforeUpstreamClose("ParallelIteratorIntStream.flatMap",
                (calls, onClose) -> IntStream.of(infiniteInt())
                        .onClose(onClose)
                        .parallel(THREADS)
                        .flatMap(x -> hit(calls) ? IntStream.of(x) : IntStream.empty())
                        .boxed()
                        .findAny(x -> true)
                        .orElseNull());

        assertWorkersStoppedBeforeUpstreamClose("ParallelIteratorIntStream.flatMapToObj",
                (calls, onClose) -> IntStream.of(infiniteInt())
                        .onClose(onClose)
                        .parallel(THREADS)
                        .flatMapToObj(x -> hit(calls) ? Stream.of(x) : Stream.<Integer> empty())
                        .findAny(x -> true)
                        .orElseNull());
    }

    @Test
    public void b4_parallelIteratorByteStream_flatMapToInt_stopsWorkersBeforeUpstreamClose() {
        assertWorkersStoppedBeforeUpstreamClose("ParallelIteratorByteStream.flatMapToInt",
                (calls, onClose) -> ByteStream.of(infiniteByte())
                        .onClose(onClose)
                        .parallel(THREADS)
                        .flatMapToInt(x -> hit(calls) ? IntStream.of(x) : IntStream.empty())
                        .boxed()
                        .findAny(x -> true)
                        .orElseNull());
    }

    @Test
    public void b4_parallelArrayStream_flatMap_stopsWorkersBeforeUpstreamClose() {
        final Integer[] a = boxedArray();

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            assertWorkersStoppedBeforeUpstreamClose("ParallelArrayStream.flatMap " + splitStrategy,
                    (calls, onClose) -> Stream.of(a).onClose(onClose).parallel(settings(splitStrategy)).flatMap(x -> {
                        spin();
                        return hit(calls) ? Stream.of(x) : Stream.<Integer> empty();
                    }).findAny(x -> true).orElseNull());

            assertWorkersStoppedBeforeUpstreamClose("ParallelArrayStream.flatMapToInt " + splitStrategy,
                    (calls, onClose) -> Stream.of(a).onClose(onClose).parallel(settings(splitStrategy)).flatMapToInt(x -> {
                        spin();
                        return hit(calls) ? IntStream.of(x) : IntStream.empty();
                    }).boxed().findAny(x -> true).orElseNull());
        }
    }

    @Test
    public void b4_parallelArrayIntStream_flatMapAndFlatMapToObj_stopWorkersBeforeUpstreamClose() {
        final int[] a = intArray();

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            assertWorkersStoppedBeforeUpstreamClose("ParallelArrayIntStream.flatMap " + splitStrategy,
                    (calls, onClose) -> IntStream.of(a).onClose(onClose).parallel(settings(splitStrategy)).flatMap(x -> {
                        spin();
                        return hit(calls) ? IntStream.of(x) : IntStream.empty();
                    }).boxed().findAny(x -> true).orElseNull());

            assertWorkersStoppedBeforeUpstreamClose("ParallelArrayIntStream.flatMapToObj " + splitStrategy,
                    (calls, onClose) -> IntStream.of(a).onClose(onClose).parallel(settings(splitStrategy)).flatMapToObj(x -> {
                        spin();
                        return hit(calls) ? Stream.of(x) : Stream.<Integer> empty();
                    }).findAny(x -> true).orElseNull());
        }
    }

    // ---------------------------------------------------------------- I4d: distinct

    @Test
    public void i4d_arrayByteStream_unsortedDistinct_iteratorStopsAfterClose() {
        final ByteStream s = ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 1, (byte) 2, (byte) 4, (byte) 5).distinct();
        final ByteIterator it = s.iterator();

        assertEquals(1, it.nextByte());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextByte);
    }

    @Test
    public void i4d_arrayByteStream_unsortedDistinct_cachedHasNextIsDroppedOnClose() {
        final ByteStream s = ByteStream.of((byte) 1, (byte) 2, (byte) 1).distinct();
        final ByteIterator it = s.iterator();

        assertEquals(1, it.nextByte());
        assertTrue(it.hasNext());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextByte);
    }

    @Test
    public void i4d_arrayByteStream_unsortedDistinct_unchangedWithoutClose() {
        assertArrayEquals(new byte[] { 1, 2, 3, 4, 5 },
                ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 1, (byte) 2, (byte) 4, (byte) 5).distinct().toArray());
    }

    @Test
    public void i4d_arrayCharStream_unsortedDistinct_iteratorStopsAfterClose() {
        final CharStream s = CharStream.of('b', 'a', 'b', 'c', 'a', 'd').distinct();
        final CharIterator it = s.iterator();

        assertEquals('b', it.nextChar());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextChar);
        assertArrayEquals(new char[] { 'b', 'a', 'c', 'd' }, CharStream.of('b', 'a', 'b', 'c', 'a', 'd').distinct().toArray());
    }

    @Test
    public void i4d_arrayShortStream_unsortedDistinct_smallInput_iteratorStopsAfterClose() {
        final ShortStream s = ShortStream.of((short) 5, (short) 3, (short) 5, (short) 7, (short) 3).distinct();
        final ShortIterator it = s.iterator();

        assertEquals(5, it.nextShort());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextShort);
        assertArrayEquals(new short[] { 5, 3, 7 }, ShortStream.of((short) 5, (short) 3, (short) 5, (short) 7, (short) 3).distinct().toArray());
    }

    @Test
    public void i4d_arrayShortStream_unsortedDistinct_largeInput_iteratorStopsAfterClose() {
        // >= 256 elements: the presence-bitset branch.
        final short[] a = new short[600];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (299 - i % 300);
        }

        final ShortStream s = ShortStream.of(a).distinct();
        final ShortIterator it = s.iterator();

        assertEquals(299, it.nextShort());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextShort);
        assertEquals(300, ShortStream.of(a).distinct().count());
    }

    // ---------------------------------------------------------------- I4d: flatMapArray

    @Test
    public void i4d_arrayByteStream_flatMapArray_iteratorStopsAfterClose() {
        final ByteStream s = ByteStream.of((byte) 1, (byte) 2, (byte) 3).flatMapArray(x -> new byte[] { x, x });
        final ByteIterator it = s.iterator();

        assertEquals(1, it.nextByte());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextByte);
        assertArrayEquals(new byte[] { 1, 1, 2, 2 }, ByteStream.of((byte) 1, (byte) 2).flatMapArray(x -> new byte[] { x, x }).toArray());
    }

    @Test
    public void i4d_arrayCharStream_flatMapArray_iteratorStopsAfterClose() {
        final CharStream s = CharStream.of('a', 'b', 'c').flatMapArray(x -> new char[] { x, x });
        final CharIterator it = s.iterator();

        assertEquals('a', it.nextChar());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextChar);
    }

    @Test
    public void i4d_arrayShortStream_flatMapArray_iteratorStopsAfterClose() {
        final ShortStream s = ShortStream.of((short) 1, (short) 2, (short) 3).flatMapArray(x -> new short[] { x, x });
        final ShortIterator it = s.iterator();

        assertEquals(1, it.nextShort());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextShort);
    }

    @Test
    public void i4d_arrayIntStream_flatMapArray_iteratorStopsAfterClose() {
        final IntStream s = IntStream.of(1, 2, 3).flatMapArray(x -> new int[] { x, x });
        final IntIterator it = s.iterator();

        assertEquals(1, it.nextInt());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextInt);
        assertArrayEquals(new int[] { 1, 1, 2, 2, 3, 3 }, IntStream.of(1, 2, 3).flatMapArray(x -> new int[] { x, x }).toArray());
    }

    @Test
    public void i4d_arrayIntStream_flatMapArray_closedByMapper_stopsAfterThatMapping() {
        final IntStream[] holder = new IntStream[1];
        holder[0] = IntStream.of(1, 2, 3).flatMapArray(x -> {
            if (x == 2) {
                holder[0].close();
            }

            return new int[] { x, x };
        });

        final IntIterator it = holder[0].iterator();
        final List<Integer> emitted = new ArrayList<>();

        while (it.hasNext()) {
            emitted.add(it.nextInt());
        }

        assertEquals(List.of(1, 1), emitted);
    }

    @Test
    public void i4d_arrayLongStream_flatMapArray_iteratorStopsAfterClose() {
        final LongStream s = LongStream.of(1, 2, 3).flatMapArray(x -> new long[] { x, x });
        final LongIterator it = s.iterator();

        assertEquals(1L, it.nextLong());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextLong);
    }

    @Test
    public void i4d_arrayFloatStream_flatMapArray_iteratorStopsAfterClose() {
        final FloatStream s = FloatStream.of(1f, 2f, 3f).flatMapArray(x -> new float[] { x, x });
        final FloatIterator it = s.iterator();

        assertEquals(1f, it.nextFloat());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextFloat);
    }

    @Test
    public void i4d_arrayDoubleStream_flatMapArray_iteratorStopsAfterClose() {
        final DoubleStream s = DoubleStream.of(1d, 2d, 3d).flatMapArray(x -> new double[] { x, x });
        final DoubleIterator it = s.iterator();

        assertEquals(1d, it.nextDouble());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextDouble);
    }
}
