package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G29: ParallelArrayLongStream / ParallelIteratorLongStream.
 *
 * <p>Under {@link SplitStrategy#ITERATOR}, filter of ParallelArrayLongStream claims runs of consecutive indices from the
 * shared cursor (applied, as in ParallelArrayIntStream, G24), as the terminal operations do since 2026-11-30; the review
 * proposes (OPEN, not applied) the same for the other intermediate operations, which still claim one index per element.
 * These tests pin the behaviour of those paths on ranges long enough for runs of more than one index: every operation
 * returns what the sequential stream returns (also for a range that does not start at 0), every element is tested once,
 * a failure in the middle of a run arrives and close() stops a worker in the middle of its run.
 */
public class DeepReview20261204G29Test extends TestBase {

    private static long[] range(final int n) {
        final long[] a = new long[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static long[] sortedLongs(final LongStream s) {
        final long[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    private static List<String> sortedStrings(final Stream<String> s) {
        return s.sorted().toList();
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

    // 50,003 elements give 3 or 4 workers runs of 97 to 130 indices (iteratorSplitChunkSize), with a short last run.
    @Test
    public void testIteratorSplitIntermediateOperationsOverLongRangesMatchTheSequentialStream() {
        final int n = 50_003;
        final long[] a = range(n + 7);

        for (final int threads : new int[] { 3, 4 }) {
            for (final int from : new int[] { 0, 5 }) {
                final String tag = "threads=" + threads + ", from=" + from + ": ";
                final Function<Integer, LongStream> par = t -> new ParallelArrayLongStream(a, from, from + n, false, t, SplitStrategy.ITERATOR, null, false,
                        null);
                final java.util.function.Supplier<LongStream> seq = () -> LongStream.of(a, from, from + n);

                assertArrayEquals(seq.get().filter(x -> (x & 1023) == 5).toArray(), sortedLongs(par.apply(threads).filter(x -> (x & 1023) == 5)),
                        tag + "filter");
                assertArrayEquals(new long[0], par.apply(threads).filter(x -> false).toArray(), tag + "filter none");
                assertArrayEquals(seq.get().toArray(), sortedLongs(par.apply(threads).filter(x -> true)), tag + "filter all");
                assertArrayEquals(seq.get().map(x -> x * 3).toArray(), sortedLongs(par.apply(threads).map(x -> x * 3)), tag + "map");
                assertArrayEquals(seq.get().mapToInt(x -> (int) x).toArray(), sortedInts(par.apply(threads).mapToInt(x -> (int) x)), tag + "mapToInt");
                assertArrayEquals(seq.get().mapToFloat(x -> x).toArray(), sortedFloats(par.apply(threads).mapToFloat(x -> x)), tag + "mapToFloat");
                assertArrayEquals(seq.get().mapToDouble(x -> x).toArray(), sortedDoubles(par.apply(threads).mapToDouble(x -> x)), tag + "mapToDouble");
                assertEquals(sortedStrings(seq.get().mapToObj(x -> "s" + x)), sortedStrings(par.apply(threads).mapToObj(x -> "s" + x)), tag + "mapToObj");

                assertArrayEquals(seq.get().flatMap(x -> x % 3 == 0 ? null : LongStream.of(x, -x)).sorted().toArray(),
                        sortedLongs(par.apply(threads).flatMap(x -> x % 3 == 0 ? null : LongStream.of(x, -x))), tag + "flatMap");
                assertArrayEquals(seq.get().flatmap(x -> x % 3 == 0 ? Collections.<Long> emptyList() : Arrays.asList(x, null)).sorted().toArray(),
                        sortedLongs(par.apply(threads).flatmap(x -> x % 3 == 0 ? Collections.<Long> emptyList() : Arrays.asList(x, null))), tag + "flatmap");
                assertArrayEquals(seq.get().flatMapArray(x -> x % 3 == 0 ? null : new long[] { x, -x }).sorted().toArray(),
                        sortedLongs(par.apply(threads).flatMapArray(x -> x % 3 == 0 ? null : new long[] { x, -x })), tag + "flatMapArray");
                assertArrayEquals(seq.get().flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of((int) x)).toArray(),
                        sortedInts(par.apply(threads).flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of((int) x))), tag + "flatMapToInt");
                assertArrayEquals(seq.get().flatMapToFloat(x -> x % 3 == 0 ? null : FloatStream.of(x)).toArray(),
                        sortedFloats(par.apply(threads).flatMapToFloat(x -> x % 3 == 0 ? null : FloatStream.of(x))), tag + "flatMapToFloat");
                assertArrayEquals(seq.get().flatMapToDouble(x -> x % 3 == 0 ? null : DoubleStream.of(x)).toArray(),
                        sortedDoubles(par.apply(threads).flatMapToDouble(x -> x % 3 == 0 ? null : DoubleStream.of(x))), tag + "flatMapToDouble");
                assertEquals(sortedStrings(seq.get().flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))),
                        sortedStrings(par.apply(threads).flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))), tag + "flatMapToObj");
                assertEquals(sortedStrings(seq.get().flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })),
                        sortedStrings(par.apply(threads).flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })), tag + "flatMapArrayToObj");
                assertEquals(sortedStrings(seq.get().flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))),
                        sortedStrings(par.apply(threads).flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))), tag + "flatmapToObj");
            }
        }
    }

    private static int[] sortedInts(final IntStream s) {
        final int[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    private static float[] sortedFloats(final FloatStream s) {
        final float[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    private static double[] sortedDoubles(final DoubleStream s) {
        final double[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    // Every element is tested exactly once, also when the runs do not divide the range evenly.
    @Test
    public void testIteratorSplitFilterTestsEveryElementOnce() {
        final int n = 77_777;
        final long[] a = range(n);
        final AtomicInteger[] calls = new AtomicInteger[n];

        for (int i = 0; i < n; i++) {
            calls[i] = new AtomicInteger();
        }

        final long count = new ParallelArrayLongStream(a, 0, n, false, 4, SplitStrategy.ITERATOR, null, false, null).filter(x -> {
            calls[(int) x].incrementAndGet();
            return x % 3 == 0;
        }).count();

        assertEquals((n + 2) / 3, count);

        for (int i = 0; i < n; i++) {
            assertEquals(1, calls[i].get(), "element " + i);
        }
    }

    /**
     * filter under both split strategies (ITERATOR claims runs of consecutive indices since deep review 2026-12-04):
     * every element of the range, and only those, is tested exactly once and the matches are the sequential ones - for
     * ranges that do not start at 0, whose length is not a multiple of the thread count or of the run length, that are
     * long (thousands of elements per worker) or short, and with more workers than elements.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final long[] a = range(100_003);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 257 * 4 + 3 }, { 3, 300 }, { 0, 2 }, { 5, 6 } };
        final List<java.util.function.LongPredicate> predicates = List.of(v -> v % 7 == 0, v -> true, v -> false, v -> v == 299);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.size(); p++) {
                        final java.util.function.LongPredicate predicate = predicates.get(p);
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicIntegerArray calls = new AtomicIntegerArray(a.length);

                        final long[] actual = sortedLongs(
                                new ParallelArrayLongStream(a, range[0], range[1], false, threads, strategy, null, false, null).filter(v -> {
                                    calls.incrementAndGet((int) v);
                                    return predicate.test(v);
                                }));

                        assertArrayEquals(Arrays.stream(a, range[0], range[1]).filter(predicate).toArray(), actual, ctx);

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

    // A failure of the predicate in the middle of a run reaches the consumer, and the stream is closed.
    @Test
    public void testIteratorSplitFilterFailureInTheMiddleOfARunArrives() throws InterruptedException {
        final int n = 200_000;
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger closed = new AtomicInteger();

        try {
            final LongStream s = new ParallelArrayLongStream(range(n), 0, n, false, 4, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .onClose(closed::incrementAndGet)
                    .filter(x -> {
                        if (x == 77_777) {
                            throw new IllegalStateException("boom");
                        }

                        return x % 1000 == 0;
                    });

            final IllegalStateException e = assertThrows(IllegalStateException.class, s::count);
            assertEquals("boom", e.getMessage());
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        assertEquals(1, closed.get());
    }

    // close() stops a worker in the middle of its run of claimed indices: after the first element has been consumed,
    // every worker is parked in the predicate; once the stream is closed and the workers are released, none tests another
    // element.
    @Test
    public void testIteratorSplitFilterStopsInTheMiddleOfARunAfterClose() throws InterruptedException {
        final int n = 100_000;
        final int threads = 4;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch parked = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try {
            final LongStream s = new ParallelArrayLongStream(range(n), 0, n, false, threads, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .filter(x -> {
                        if (x == 0) {
                            return true;
                        }

                        calls.incrementAndGet();
                        parked.countDown();
                        await(release);
                        return false;
                    });

            final LongIterator it = s.iterator();
            assertTrue(it.hasNext());
            assertEquals(0L, it.nextLong());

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
