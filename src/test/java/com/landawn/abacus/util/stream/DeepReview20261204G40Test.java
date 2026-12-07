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
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G40: ParallelArrayShortStream / ParallelIteratorShortStream.
 *
 * <p>Under {@link SplitStrategy#ITERATOR}, filter of ParallelArrayShortStream claims runs of consecutive indices from
 * the shared cursor (from G24, as in the Int/Long/Double siblings), as the terminal operations do since 2026-11-30. These
 * tests pin that path - every element of the range, and only those, is tested exactly once, a failure in the middle of
 * a run arrives, close() stops a worker in the middle of its run - and check that the parallel intermediate operations
 * of both classes return what the sequential stream returns on ranges long enough for runs of more than one index.
 */
public class DeepReview20261204G40Test extends TestBase {

    // a[i] == (short) i: the index of a value v is v & 0xFFFF (n <= 65,536).
    private static short[] range(final int n) {
        final short[] a = new short[n];

        for (int i = 0; i < n; i++) {
            a[i] = (short) i;
        }

        return a;
    }

    private static short[] sortedShorts(final ShortStream s) {
        final short[] a = s.toArray();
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
     * every element of the range, and only those, is tested exactly once and the matches are the sequential ones - for
     * ranges that do not start at 0, whose length is not a multiple of the thread count or of the run length, that are
     * long (thousands of elements per worker) or short, and with more workers than elements.
     */
    @Test
    public void testFilterTestsEveryElementOfTheRangeOnce() {
        final short[] a = range(60_003);
        final int[][] ranges = { { 0, a.length }, { 7, a.length - 5 }, { 1_000, 1_000 + 117 * 4 + 3 }, { 3, 300 }, { 0, 2 }, { 5, 6 }, { 9, 12 } };
        final List<ShortPredicate> predicates = List.of(v -> v % 7 == 0, v -> true, v -> false, v -> v == 299);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 2, 3, 4, 8 }) {
                for (final int[] range : ranges) {
                    for (int p = 0; p < predicates.size(); p++) {
                        final ShortPredicate predicate = predicates.get(p);
                        final String ctx = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range) + ", predicate#" + p;
                        final AtomicIntegerArray calls = new AtomicIntegerArray(a.length);

                        final short[] actual = sortedShorts(
                                new ParallelArrayShortStream(a, range[0], range[1], false, threads, strategy, null, false, null).filter(v -> {
                                    calls.incrementAndGet(v & 0xFFFF);
                                    return predicate.test(v);
                                }));

                        assertArrayEquals(sortedShorts(ShortStream.of(a, range[0], range[1]).filter(predicate)), actual, ctx);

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
        final int n = 60_000;
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger closed = new AtomicInteger();

        try {
            final ShortStream s = new ParallelArrayShortStream(range(n), 0, n, false, 4, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .onClose(closed::incrementAndGet)
                    .filter(x -> {
                        if ((x & 0xFFFF) == 37_777) {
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
        final int n = 30_000;
        final int threads = 4;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch parked = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try {
            final ShortStream s = new ParallelArrayShortStream(range(n), 0, n, false, threads, SplitStrategy.ITERATOR, new AsyncExecutor(pool), false, null)
                    .filter(x -> {
                        if (x == 0) {
                            return true;
                        }

                        calls.incrementAndGet();
                        parked.countDown();
                        await(release);
                        return false;
                    });

            final ShortIterator it = s.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals((short) 0, it.nextShort());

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
     * The parallel intermediate operations of both classes (array under both split strategies, iterator) return the
     * elements the sequential stream returns, also for a range that does not start at 0 and is long enough for runs of
     * more than one index; collection elements that are {@code null} become {@code 0} as in the sequential flatmap.
     */
    @Test
    public void testParallelIntermediateOperationsMatchTheSequentialStream() {
        final int n = 20_003;
        final short[] a = range(n + 7);

        for (final int threads : new int[] { 3, 4 }) {
            for (final int from : new int[] { 0, 5 }) {
                final Supplier<ShortStream> seq = () -> ShortStream.of(a, from, from + n);
                final List<IntFunction<ShortStream>> parallels = List.of(
                        t -> new ParallelArrayShortStream(a, from, from + n, false, t, SplitStrategy.ITERATOR, null, false, null),
                        t -> new ParallelArrayShortStream(a, from, from + n, false, t, SplitStrategy.ARRAY, null, false, null),
                        t -> new ParallelIteratorShortStream(ShortIterator.of(a, from, from + n), false, t, SplitStrategy.ITERATOR, null, false, null));

                for (int k = 0; k < parallels.size(); k++) {
                    final IntFunction<ShortStream> par = parallels.get(k);
                    final String tag = "kind=" + k + ", threads=" + threads + ", from=" + from + ": ";

                    assertArrayEquals(sortedShorts(seq.get().filter(x -> (x & 1023) == 5)), sortedShorts(par.apply(threads).filter(x -> (x & 1023) == 5)),
                            tag + "filter");
                    assertArrayEquals(sortedShorts(seq.get().map(x -> (short) (x * 3))), sortedShorts(par.apply(threads).map(x -> (short) (x * 3))),
                            tag + "map");
                    assertArrayEquals(sortedInts(seq.get().mapToInt(x -> x * 3)), sortedInts(par.apply(threads).mapToInt(x -> x * 3)), tag + "mapToInt");
                    assertEquals(sortedStrings(seq.get().mapToObj(x -> "s" + x)), sortedStrings(par.apply(threads).mapToObj(x -> "s" + x)), tag + "mapToObj");
                    assertArrayEquals(sortedShorts(seq.get().flatMap(x -> x % 3 == 0 ? null : ShortStream.of(x, (short) -x))),
                            sortedShorts(par.apply(threads).flatMap(x -> x % 3 == 0 ? null : ShortStream.of(x, (short) -x))), tag + "flatMap");
                    assertArrayEquals(sortedShorts(seq.get().flatmap(x -> x % 3 == 0 ? Collections.<Short> emptyList() : Arrays.asList(x, null))),
                            sortedShorts(par.apply(threads).flatmap(x -> x % 3 == 0 ? Collections.<Short> emptyList() : Arrays.asList(x, null))),
                            tag + "flatmap");
                    assertArrayEquals(sortedShorts(seq.get().flatMapArray(x -> x % 3 == 0 ? null : new short[] { x, (short) -x })),
                            sortedShorts(par.apply(threads).flatMapArray(x -> x % 3 == 0 ? null : new short[] { x, (short) -x })), tag + "flatMapArray");
                    assertArrayEquals(sortedInts(seq.get().flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of(x))),
                            sortedInts(par.apply(threads).flatMapToInt(x -> x % 3 == 0 ? null : IntStream.of(x))), tag + "flatMapToInt");
                    assertEquals(sortedStrings(seq.get().flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))),
                            sortedStrings(par.apply(threads).flatMapToObj(x -> x % 3 == 0 ? null : Stream.of("a" + x))), tag + "flatMapToObj");
                    assertEquals(sortedStrings(seq.get().flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })),
                            sortedStrings(par.apply(threads).flatMapArrayToObj(x -> x % 3 == 0 ? null : new String[] { "a" + x })), tag + "flatMapArrayToObj");
                    assertEquals(sortedStrings(seq.get().flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))),
                            sortedStrings(par.apply(threads).flatmapToObj(x -> x % 3 == 0 ? null : List.of("a" + x))), tag + "flatmapToObj");
                    assertArrayEquals(sortedShorts(seq.get().takeWhile(x -> x < 9_000)), sortedShorts(par.apply(threads).takeWhile(x -> x < 9_000)),
                            tag + "takeWhile");
                    assertArrayEquals(sortedShorts(seq.get().dropWhile(x -> x < 9_000)), sortedShorts(par.apply(threads).dropWhile(x -> x < 9_000)),
                            tag + "dropWhile");
                }
            }
        }
    }
}
