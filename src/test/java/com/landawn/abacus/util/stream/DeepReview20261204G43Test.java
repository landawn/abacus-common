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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G43: ParallelArrayCharStream / ParallelIteratorCharStream.
 *
 * <p>Under {@link SplitStrategy#ITERATOR}, filter of ParallelArrayCharStream claims runs of consecutive indices from the
 * shared cursor (iteratorSplitChunkSize), as the terminal operations do, instead of one index per element (G24-1, applied
 * to every ParallelArray*Stream). These tests pin that path on ranges long enough for runs of more than one index: every
 * element of the range, and only those, is tested exactly once and the matches are the sequential ones (both split
 * strategies, ranges that do not start at 0 or whose length is not a multiple of the run length, more workers than
 * elements); a failure in the middle of a run arrives and close() stops a worker in the middle of its run.
 */
public class DeepReview20261204G43Test extends TestBase {

    // The element values are their own indices, so a call can be attributed to its index (chars are unique below 65,536).
    private static char[] range(final int n) {
        final char[] a = new char[n];

        for (int i = 0; i < n; i++) {
            a[i] = (char) i;
        }

        return a;
    }

    private static char[] sorted(final CharStream s) {
        final char[] a = s.toArray();
        Arrays.sort(a);
        return a;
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
     * filter under both split strategies: every element of the range, and only those, is tested exactly once and the
     * matches are the sequential ones - for ranges that do not start at 0, whose length is not a multiple of the thread
     * count or of the run length, that are long (runs of up to 253 indices) or short (runs of one index), and with more
     * workers than elements.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final char[] a = range(65_000);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 257 * 4 + 3 }, { 3, 300 }, { 0, 2 }, { 5, 6 }, { 9, 9 } };
        final List<CharPredicate> predicates = List.of(c -> c % 7 == 0, c -> true, c -> false, c -> c == 299);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.size(); p++) {
                        final CharPredicate predicate = predicates.get(p);
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicIntegerArray calls = new AtomicIntegerArray(a.length);

                        final char[] actual = sorted(
                                new ParallelArrayCharStream(a, range[0], range[1], false, threads, strategy, null, false, null).filter(c -> {
                                    calls.incrementAndGet(c);
                                    return predicate.test(c);
                                }));

                        assertArrayEquals(CharStream.of(a, range[0], range[1]).filter(predicate).toArray(), actual, ctx);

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

    // The runs feed the downstream stages as before: a filter followed by a map and a terminal operation returns what the
    // sequential stream returns.
    @Test
    public void testIteratorSplitFilterFeedsTheDownstreamStages() {
        final char[] a = range(50_003);

        for (final int threads : new int[] { 3, 4 }) {
            final CharStream par = new ParallelArrayCharStream(a, 5, a.length, false, threads, SplitStrategy.ITERATOR, null, false, null);

            assertEquals(CharStream.of(a, 5, a.length).filter(c -> (c & 1023) == 5).map(c -> (char) (c + 1)).sum(),
                    par.filter(c -> (c & 1023) == 5).map(c -> (char) (c + 1)).sum(), "threads=" + threads);
        }
    }

    // A failure of the predicate in the middle of a run reaches the consumer, and the stream is closed once.
    @Test
    public void testIteratorSplitFilterFailureInTheMiddleOfARunArrives() throws InterruptedException {
        final int n = 60_000;
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger closed = new AtomicInteger();

        try {
            final CharStream s = new ParallelArrayCharStream(range(n), 0, n, false, 4, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .onClose(closed::incrementAndGet)
                    .filter(c -> {
                        if (c == 37_777) {
                            throw new IllegalStateException("boom");
                        }

                        return c % 1000 == 0;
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
    // worker is parked in the predicate; once the stream is closed and the workers are released, none tests another
    // element.
    @Test
    public void testIteratorSplitFilterStopsInTheMiddleOfARunAfterClose() throws InterruptedException {
        final int n = 60_000;
        final int threads = 4;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch parked = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try {
            final CharStream s = new ParallelArrayCharStream(range(n), 0, n, false, threads, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .filter(c -> {
                        if (c == 0) {
                            return true;
                        }

                        calls.incrementAndGet();
                        parked.countDown();
                        await(release);
                        return false;
                    });

            final CharIterator it = s.iterator();
            assertTrue(it.hasNext());
            assertEquals(0, it.nextChar());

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
