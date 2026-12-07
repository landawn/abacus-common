package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G37: ParallelArrayFloatStream / ParallelIteratorFloatStream.
 *
 * <p>Under {@link SplitStrategy#ITERATOR}, filter of ParallelArrayFloatStream claims runs of consecutive indices from the
 * shared cursor (iteratorSplitChunkSize), as the terminal operations do (applied from G24). These tests pin that every
 * element of the range is tested exactly once and the matches are the sequential ones, that a failure in the middle of a
 * run arrives and that close() stops a worker in the middle of its run.
 */
public class DeepReview20261204G37Test extends TestBase {

    // Element i holds the value i (exact as a float below 2^24), so a predicate can count its calls per element.
    private static float[] range(final int n) {
        final float[] a = new float[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static float[] sortedFloats(final FloatStream s) {
        final float[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    private static float[] sequentialFilter(final float[] a, final int from, final int to, final FloatPredicate predicate) {
        return FloatStream.of(a, from, to).filter(predicate).toArray();
    }

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * filter under both split strategies (ITERATOR claims runs of consecutive indices since deep review 2026-12-04): every
     * element of the range, and only those, is tested exactly once and the matches are the sequential ones - for ranges
     * that do not start at 0, whose length is not a multiple of the thread count or of the run length, that are long
     * (runs of more than one index) or short, and with more workers than elements.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final float[] a = range(30_011);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 257 * 4 + 3 }, { 3, 300 }, { 0, 2 }, { 5, 6 }, { 9, 12 } };
        final List<FloatPredicate> predicates = List.of(v -> ((int) v) % 7 == 0, v -> true, v -> false, v -> v == 299f);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.size(); p++) {
                        final FloatPredicate predicate = predicates.get(p);
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicIntegerArray calls = new AtomicIntegerArray(a.length);

                        final float[] actual = sortedFloats(
                                new ParallelArrayFloatStream(a, range[0], range[1], false, threads, strategy, null, false, null).filter(v -> {
                                    calls.incrementAndGet((int) v);
                                    return predicate.test(v);
                                }));

                        assertArrayEquals(sequentialFilter(a, range[0], range[1], predicate), actual, ctx);

                        for (int i = 0; i < a.length; i++) {
                            final int expected = i >= range[0] && i < range[1] ? 1 : 0;

                            if (calls.get(i) != expected) {
                                assertEquals(expected, calls.get(i), ctx + ", element " + i);
                            }
                        }
                    }
                }
            }
        }
    }

    // -0.0f and a NaN payload pass through the run-claiming filter unchanged (raw bits), as through the sequential one.
    @Test
    public void testIteratorSplitFilterKeepsRawBits() {
        final float[] a = range(4_099);
        a[17] = -0.0f;
        a[2_048] = Float.intBitsToFloat(0x7fc0_1234);

        final float[] actual = new ParallelArrayFloatStream(a, 0, a.length, false, 4, SplitStrategy.ITERATOR, null, false, null)
                .filter(v -> v == 0f || Float.isNaN(v))
                .toArray();

        assertEquals(3, actual.length);
        final int[] bits = new int[actual.length];

        for (int i = 0; i < actual.length; i++) {
            bits[i] = Float.floatToRawIntBits(actual[i]);
        }

        Arrays.sort(bits);
        final int[] expected = { Float.floatToRawIntBits(0.0f), 0x7fc0_1234, Float.floatToRawIntBits(-0.0f) };
        Arrays.sort(expected);
        assertArrayEquals(expected, bits);
    }

    // A failure of the predicate in the middle of a run reaches the consumer, and the stream is closed once.
    @Test
    public void testIteratorSplitFilterFailureInTheMiddleOfARunArrives() throws InterruptedException {
        final int n = 100_000;
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger closed = new AtomicInteger();

        try {
            final FloatStream s = new ParallelArrayFloatStream(range(n), 0, n, false, 4, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .onClose(closed::incrementAndGet)
                    .filter(x -> {
                        if (x == 77_777f) {
                            throw new IllegalStateException("boom");
                        }

                        return ((int) x) % 1000 == 0;
                    });

            final IllegalStateException e = assertThrows(IllegalStateException.class, s::count);
            assertEquals("boom", e.getMessage());
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        assertEquals(1, closed.get());
    }

    // close() stops a worker in the middle of its run of claimed indices: after the first element has been consumed, every
    // worker is parked in the predicate; once the stream is closed and the workers are released, none tests another element.
    @SuppressWarnings("deprecation")
    @Test
    public void testIteratorSplitFilterStopsInTheMiddleOfARunAfterClose() throws InterruptedException {
        final int n = 100_000;
        final int threads = 4;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch parked = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try {
            final FloatStream s = new ParallelArrayFloatStream(range(n), 0, n, false, threads, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .filter(x -> {
                        if (x == 0f) {
                            return true;
                        }

                        calls.incrementAndGet();
                        parked.countDown();
                        await(release);
                        return false;
                    });

            final FloatIterator it = s.iterator();
            assertTrue(it.hasNext());
            assertEquals(0f, it.nextFloat());

            await(parked);
            s.close();
        } finally {
            release.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        assertEquals(threads, calls.get());
    }
}
