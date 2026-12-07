package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Deep review 2026-11-27, group G19: {@code ParallelPrimitiveBuffer} and the seven primitive {@code *IteratorEx} classes.
 *
 * <p>The review changed no behaviour in these classes (Javadoc only). A consumer-side batch for
 * {@code PrimitiveRing.hasNext()} was measured and rejected (no gain: the producers' lock dominates). These tests add
 * coverage of paths the existing ring tests reach only by chance: a take that follows a wrap-around of the ring's backing
 * array, many concurrent producers, the typed adapters of all seven element types on pool workers (sign extension,
 * chars above 0x7FFF, float/double raw bits), and the padded parallel zip on pool workers.
 */
public class DeepReview20261127G19Test extends TestBase {

    private static final Class<?> RING_CLASS;

    static {
        try {
            RING_CLASS = Class.forName(ParallelPrimitiveBuffer.class.getName() + "$PrimitiveRing");
        } catch (final ClassNotFoundException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static LongIteratorEx ring(final List<LongIterator> sources, final AsyncExecutor executor) throws Exception {
        final Constructor<?> constructor = RING_CLASS.getDeclaredConstructor(List.class, boolean.class, AsyncExecutor.class);
        constructor.setAccessible(true);
        return (LongIteratorEx) constructor.newInstance(new ArrayList<>(sources), false, executor);
    }

    private static Object field(final Object ring, final String name) throws Exception {
        final Field field = RING_CLASS.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(ring);
    }

    private static void awaitProducerBlockedOnFullRing(final LongIteratorEx ring) throws Exception {
        final ReentrantLock queueLock = (ReentrantLock) field(ring, "queueLock");
        final Condition notFull = (Condition) field(ring, "notFull");
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);

        while (true) {
            queueLock.lock();

            try {
                if (queueLock.hasWaiters(notFull)) {
                    return;
                }
            } finally {
                queueLock.unlock();
            }

            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for the producer to wait for free space");
            }

            Thread.sleep(1);
        }
    }

    private static LongIterator range(final long from, final long to) {
        return new LongIterator() {
            private long cursor = from;

            @Override
            public boolean hasNext() {
                return cursor < to;
            }

            @Override
            public long nextLong() {
                return cursor++;
            }
        };
    }

    /**
     * The consumer takes value 0 alone (the ring's head moves to slot 1); the producer then fills all 64 slots, the last
     * one at slot 0, and waits for space. The values that follow come out of the wrapped ring in publication order, and
     * exhaustion releases the backing array.
     */
    @Test
    @Timeout(30)
    public void testRingThatWrapsAroundTheArrayEndKeepsPublicationOrder() throws Exception {
        final int total = 300;
        final CountDownLatch firstTaken = new CountDownLatch(1);
        final LongIterator source = new LongIterator() {
            private long cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < total;
            }

            @Override
            public long nextLong() {
                if (cursor == 1) {
                    try {
                        assertTrue(firstTaken.await(10, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                }

                return cursor++;
            }
        };

        final ExecutorService pool = Executors.newSingleThreadExecutor();
        final LongIteratorEx ring = ring(List.of(source), new AsyncExecutor(pool));

        try {
            assertTrue(ring.hasNext());
            assertEquals(0L, ring.nextLong());
            assertEquals(64, ((long[]) field(ring, "values")).length, "one worker gets a ring of 64 slots");
            assertEquals(1, field(ring, "head"));

            firstTaken.countDown();
            awaitProducerBlockedOnFullRing(ring);
            assertEquals(64, field(ring, "size"));

            final long[] drained = new long[total];
            int count = 1;

            while (ring.hasNext()) {
                drained[count++] = ring.nextLong();
            }

            assertEquals(total, count);

            for (int i = 0; i < total; i++) {
                assertEquals(i, drained[i], "value at position " + i);
            }

            assertEquals(0, ((long[]) field(ring, "values")).length);
        } finally {
            ring.closeResource();
            pool.shutdownNow();
        }
    }

    /** Many producers racing for the ring: every value is delivered exactly once. */
    @Test
    @Timeout(60)
    public void testConcurrentProducersDeliverEveryValueExactlyOnce() throws Exception {
        final int producers = 6;
        final int perProducer = 40_000;
        final ExecutorService pool = Executors.newFixedThreadPool(producers);

        try {
            for (int round = 0; round < 3; round++) {
                final List<LongIterator> sources = new ArrayList<>();

                for (int i = 0; i < producers; i++) {
                    sources.add(range((long) i * perProducer, (long) (i + 1) * perProducer));
                }

                final BitSet seen = new BitSet(producers * perProducer);
                long count = 0;

                try (LongStream stream = ParallelPrimitiveBuffer.concatLong(sources, false, new AsyncExecutor(pool))) {
                    final LongIteratorEx iter = stream.iteratorEx();

                    while (iter.hasNext()) {
                        final int value = (int) iter.nextLong();
                        assertFalse(seen.get(value), "duplicate value " + value);
                        seen.set(value);
                        count++;
                    }
                }

                assertEquals((long) producers * perProducer, count);
                assertEquals(producers * perProducer, seen.cardinality());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The typed adapters around the ring for all seven element types, with pool workers: sign-extended
     * bytes and shorts, chars above 0x7FFF, and float/double raw bits (NaN payloads, -0.0) survive the handoff.
     */
    @Test
    @Timeout(60)
    public void testAllElementTypesRoundTripThroughTheRingOnPoolWorkers() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(3);
        final AsyncExecutor executor = new AsyncExecutor(pool);
        final int n = 3000;

        try {
            final byte[] bytes = new byte[n];
            final short[] shorts = new short[n];
            final char[] chars = new char[n];
            final int[] ints = new int[n];
            final float[] floats = new float[n];
            final double[] doubles = new double[n];

            for (int i = 0; i < n; i++) {
                bytes[i] = (byte) (i * 7 - 128);
                shorts[i] = (short) (i * 31 - 32768);
                chars[i] = (char) (0xFFFF - i * 13);
                ints[i] = Integer.MIN_VALUE + i * 997;
                floats[i] = i % 3 == 0 ? Float.intBitsToFloat(0x7fc00000 + i) : i % 3 == 1 ? -0.0f : -i / 3.0f;
                doubles[i] = i % 3 == 0 ? Double.longBitsToDouble(0x7ff8000000000000L + i) : i % 3 == 1 ? -0.0 : -i / 7.0;
            }

            final int third = n / 3;

            final byte[] b = ParallelPrimitiveBuffer
                    .concatByte(List.of(ByteIterator.of(bytes, 0, third), ByteIterator.of(bytes, third, 2 * third), ByteIterator.of(bytes, 2 * third, n)),
                            false, executor)
                    .sorted()
                    .toArray();
            final byte[] bExpected = bytes.clone();
            Arrays.sort(bExpected);
            assertArrayEquals(bExpected, b);

            final short[] s = ParallelPrimitiveBuffer
                    .concatShort(
                            List.of(ShortIterator.of(shorts, 0, third), ShortIterator.of(shorts, third, 2 * third), ShortIterator.of(shorts, 2 * third, n)),
                            false, executor)
                    .sorted()
                    .toArray();
            final short[] sExpected = shorts.clone();
            Arrays.sort(sExpected);
            assertArrayEquals(sExpected, s);

            final char[] c = ParallelPrimitiveBuffer
                    .concatChar(List.of(CharIterator.of(chars, 0, third), CharIterator.of(chars, third, 2 * third), CharIterator.of(chars, 2 * third, n)),
                            false, executor)
                    .sorted()
                    .toArray();
            final char[] cExpected = chars.clone();
            Arrays.sort(cExpected);
            assertArrayEquals(cExpected, c);

            final int[] in = ParallelPrimitiveBuffer
                    .concatInt(List.of(IntIterator.of(ints, 0, third), IntIterator.of(ints, third, 2 * third), IntIterator.of(ints, 2 * third, n)), false,
                            executor)
                    .sorted()
                    .toArray();
            final int[] iExpected = ints.clone();
            Arrays.sort(iExpected);
            assertArrayEquals(iExpected, in);

            final int[] fBits = ParallelPrimitiveBuffer
                    .concatFloat(
                            List.of(FloatIterator.of(floats, 0, third), FloatIterator.of(floats, third, 2 * third), FloatIterator.of(floats, 2 * third, n)),
                            false, executor)
                    .mapToInt(Float::floatToRawIntBits)
                    .sorted()
                    .toArray();
            final int[] fExpected = new int[n];

            for (int i = 0; i < n; i++) {
                fExpected[i] = Float.floatToRawIntBits(floats[i]);
            }

            Arrays.sort(fExpected);
            assertArrayEquals(fExpected, fBits);

            final long[] dBits = ParallelPrimitiveBuffer.concatDouble(
                    List.of(DoubleIterator.of(doubles, 0, third), DoubleIterator.of(doubles, third, 2 * third), DoubleIterator.of(doubles, 2 * third, n)),
                    false, executor).mapToLong(Double::doubleToRawLongBits).sorted().toArray();
            final long[] dExpected = new long[n];

            for (int i = 0; i < n; i++) {
                dExpected[i] = Double.doubleToRawLongBits(doubles[i]);
            }

            Arrays.sort(dExpected);
            assertArrayEquals(dExpected, dBits);

            final long sum = ParallelPrimitiveBuffer.concatLong(List.of(LongIterator.of(Long.MIN_VALUE, -1L), range(0, n)), false, executor)
                    .boxed()
                    .toList()
                    .stream()
                    .filter(x -> x >= 0)
                    .mapToLong(Long::longValue)
                    .sum();
            assertEquals((long) n * (n - 1) / 2, sum);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Parallel zip workers feed the ring as producers; every tuple is zipped and delivered once. */
    @Test
    @Timeout(60)
    public void testParallelZipThroughTheRingOnPoolWorkers() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AsyncExecutor executor = new AsyncExecutor(pool);
        final int n = 20_000;
        final int[] a = new int[n];
        final int[] b = new int[n + 5];

        for (int i = 0; i < b.length; i++) {
            if (i < n) {
                a[i] = i;
            }

            b[i] = i * 3;
        }

        try {
            final int[] zipped = ParallelPrimitiveBuffer.parallelZip(IntIterator.of(a), IntIterator.of(b), (x, y) -> x + y, 4, false, executor)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped.length);

            for (int i = 0; i < n; i++) {
                assertEquals(4 * i, zipped[i]);
            }

            final long[] padded = ParallelPrimitiveBuffer
                    .parallelZip(LongIterator.of(1, 2), LongIterator.of(10, 20, 30, 40), LongIterator.of(100), -1L, -2L, -3L, (x, y, z) -> x + y + z, 4, false,
                            executor)
                    .sorted()
                    .toArray();
            // (1, 10, 100), (2, 20, -3), (-1, 30, -3), (-1, 40, -3)
            assertArrayEquals(new long[] { 19, 26, 36, 111 }, padded);
        } finally {
            pool.shutdownNow();
        }
    }
}
