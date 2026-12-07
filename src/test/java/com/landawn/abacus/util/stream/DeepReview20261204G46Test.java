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
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G46: ParallelArrayByteStream / ParallelIteratorByteStream.
 *
 * <p>Under {@link SplitStrategy#ITERATOR}, filter of ParallelArrayByteStream claims runs of consecutive indices from the
 * shared cursor (from G24, as in the Int/Long/Short siblings), as the terminal operations do since 2026-11-30. These
 * tests pin that path - every element of the range, and only those, is tested exactly once, a failure in the middle of a
 * run arrives, close() stops a worker in the middle of its run - and check that the parallel intermediate operations of
 * both classes return what the sequential stream returns on ranges long enough for runs of more than one index.
 */
public class DeepReview20261204G46Test extends TestBase {

    // a[i] == (byte) i: a byte value occurs once in every 256 consecutive elements.
    private static byte[] range(final int n) {
        final byte[] a = new byte[n];

        for (int i = 0; i < n; i++) {
            a[i] = (byte) i;
        }

        return a;
    }

    private static byte[] sortedBytes(final ByteStream s) {
        final byte[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    private static int[] sortedInts(final IntStream s) {
        final int[] a = s.toArray();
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

    /**
     * filter under both split strategies (ITERATOR claims runs of consecutive indices since deep review 2026-12-04):
     * every element of the range is tested exactly once (counted per byte value: each value is tested as many times as it
     * occurs in the range, and adjacent indices hold different values) and the matches are the sequential ones - for
     * ranges that do not start at 0, whose length is not a multiple of the thread count or of the run length, that are
     * long (thousands of elements per worker) or short, and with more workers than elements.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final byte[] a = range(60_003);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 117 * 4 + 3 }, { 3, 300 }, { 0, 2 }, { 5, 6 }, { 9, 12 } };
        final List<BytePredicate> predicates = List.of(v -> v % 7 == 0, v -> true, v -> false, v -> v == 43);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.size(); p++) {
                        final BytePredicate predicate = predicates.get(p);
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicIntegerArray calls = new AtomicIntegerArray(256);

                        final byte[] actual = sortedBytes(
                                new ParallelArrayByteStream(a, range[0], range[1], false, threads, strategy, null, false, null).filter(v -> {
                                    calls.incrementAndGet(v & 0xFF);
                                    return predicate.test(v);
                                }));

                        assertArrayEquals(sortedBytes(ByteStream.of(a, range[0], range[1]).filter(predicate)), actual, ctx);

                        final int[] expectedCalls = new int[256];

                        for (int i = range[0]; i < range[1]; i++) {
                            expectedCalls[a[i] & 0xFF]++;
                        }

                        for (int v = 0; v < 256; v++) {
                            if (calls.get(v) != expectedCalls[v]) {
                                assertEquals(expectedCalls[v], calls.get(v), ctx + ", value " + (byte) v);
                            }
                        }
                    }
                }
            }
        }
    }

    // A failure of the predicate in the middle of a run reaches the consumer, and the stream is closed once.
    @Test
    public void testIteratorSplitFilterFailureInTheMiddleOfARunArrives() throws InterruptedException {
        final int n = 200_000; // runs of 390 indices for 4 threads: value 77 (index 77, ...) lies inside the first run
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger closed = new AtomicInteger();

        try {
            final ByteStream s = new ParallelArrayByteStream(range(n), 0, n, false, 4, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .onClose(closed::incrementAndGet)
                    .filter(x -> {
                        if (x == 77) {
                            throw new IllegalStateException("boom");
                        }

                        return x == 5;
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
    // every worker is parked in the predicate (on the first element of its run that is not 0); once the stream is closed
    // and the workers are released, none tests another element.
    @Test
    public void testIteratorSplitFilterStopsInTheMiddleOfARunAfterClose() throws InterruptedException {
        final int n = 100_000; // runs of 195 indices for 4 threads
        final int threads = 4;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch parked = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try {
            final ByteStream s = new ParallelArrayByteStream(range(n), 0, n, false, threads, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .filter(x -> {
                        if (x == 0) {
                            return true;
                        }

                        calls.incrementAndGet();
                        parked.countDown();
                        await(release);
                        return false;
                    });

            final ByteIterator it = s.iterator();
            assertTrue(it.hasNext());
            assertEquals((byte) 0, it.nextByte());

            await(parked);
            s.close();
        } finally {
            release.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        assertEquals(threads, calls.get());
    }

    /**
     * The parallel intermediate operations of both classes return what the sequential stream returns, on ranges long
     * enough for the ITERATOR runs of filter to hold more than one index (also for a range that does not start at 0).
     */
    @Test
    public void testParallelIntermediateOperationsMatchTheSequentialStream() {
        final int n = 50_003;
        final byte[] a = range(n + 7);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 3, 4 }) {
                for (final int from : new int[] { 0, 5 }) {
                    final String tag = strategy + ", threads=" + threads + ", from=" + from + ": ";
                    final Supplier<ByteStream> seq = () -> ByteStream.of(a, from, from + n);
                    final IntFunction<ByteStream> parArray = t -> new ParallelArrayByteStream(a, from, from + n, false, t, strategy, null, false, null);
                    final IntFunction<ByteStream> parIterator = t -> new ParallelIteratorByteStream(ByteIterator.of(a, from, from + n), false, t, strategy,
                            null, false, null);

                    for (final IntFunction<ByteStream> par : List.of(parArray, parIterator)) {
                        final String ctx = tag + (par == parArray ? "array " : "iterator ");

                        assertArrayEquals(sortedBytes(seq.get().filter(x -> (x & 63) == 5)), sortedBytes(par.apply(threads).filter(x -> (x & 63) == 5)),
                                ctx + "filter");
                        assertArrayEquals(new byte[0], par.apply(threads).filter(x -> false).toArray(), ctx + "filter none");
                        assertArrayEquals(sortedBytes(seq.get()), sortedBytes(par.apply(threads).filter(x -> true)), ctx + "filter all");
                        assertArrayEquals(sortedBytes(seq.get().map(x -> (byte) (x * 3))), sortedBytes(par.apply(threads).map(x -> (byte) (x * 3))),
                                ctx + "map");
                        assertArrayEquals(sortedInts(seq.get().mapToInt(x -> x * 1000)), sortedInts(par.apply(threads).mapToInt(x -> x * 1000)),
                                ctx + "mapToInt");
                        assertEquals(sortedStrings(seq.get().mapToObj(x -> "s" + x)), sortedStrings(par.apply(threads).mapToObj(x -> "s" + x)),
                                ctx + "mapToObj");
                        assertArrayEquals(sortedBytes(seq.get().flatMap(x -> x % 3 == 0 ? null : ByteStream.of(x, (byte) -x))),
                                sortedBytes(par.apply(threads).flatMap(x -> x % 3 == 0 ? null : ByteStream.of(x, (byte) -x))), ctx + "flatMap");
                        assertArrayEquals(sortedBytes(seq.get().flatmap(x -> x % 3 == 0 ? Collections.<Byte> emptyList() : Arrays.asList(x, null))),
                                sortedBytes(par.apply(threads).flatmap(x -> x % 3 == 0 ? Collections.<Byte> emptyList() : Arrays.asList(x, null))),
                                ctx + "flatmap");
                        assertArrayEquals(sortedBytes(seq.get().flatMapArray(x -> x % 3 == 0 ? null : new byte[] { x, (byte) -x })),
                                sortedBytes(par.apply(threads).flatMapArray(x -> x % 3 == 0 ? null : new byte[] { x, (byte) -x })), ctx + "flatMapArray");
                        assertArrayEquals(sortedInts(seq.get().flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of(x, x * 1000))),
                                sortedInts(par.apply(threads).flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of(x, x * 1000))), ctx + "flatMapToInt");
                        assertEquals(sortedStrings(seq.get().flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))),
                                sortedStrings(par.apply(threads).flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))), ctx + "flatMapToObj");
                        assertEquals(sortedStrings(seq.get().flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })),
                                sortedStrings(par.apply(threads).flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })),
                                ctx + "flatMapArrayToObj");
                        assertEquals(sortedStrings(seq.get().flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))),
                                sortedStrings(par.apply(threads).flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))), ctx + "flatmapToObj");
                        assertArrayEquals(sortedBytes(seq.get().dropWhile(x -> x != 17)), sortedBytes(par.apply(threads).dropWhile(x -> x != 17)),
                                ctx + "dropWhile");
                    }
                }
            }
        }
    }
}
