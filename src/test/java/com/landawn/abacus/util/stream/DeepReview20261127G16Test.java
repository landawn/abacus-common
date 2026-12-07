package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-27, group G16: ParallelIteratorStream.
 */
public class DeepReview20261127G16Test extends TestBase {

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(i);
        }
        return list;
    }

    private static <T> Stream<T> par(final List<T> data, final int threads) {
        final Stream<T> s = Stream.of(data.iterator()).parallel(threads);
        assertTrue(s instanceof ParallelIteratorStream, s.getClass().getName());
        return s;
    }

    private static <R> List<String> sortedStrings(final List<R> list) {
        final List<String> res = new ArrayList<>();
        for (final R r : list) {
            res.add(String.valueOf(r));
        }
        Collections.sort(res);
        return res;
    }

    /** The parallel result of {@code op} is a permutation of the sequential one, for sources of 0..9 elements. */
    private static void checkAgainstSequential(final String label, final Function<Stream<Integer>, List<?>> op) {
        for (int n = 0; n <= 9; n++) {
            final List<Integer> data = range(n);
            final List<String> seq = sortedStrings(op.apply(Stream.of(data.iterator())));
            final List<String> par = sortedStrings(op.apply(par(data, 4)));
            assertEquals(seq, par, label + " n=" + n);
        }
    }

    // Waits until opened == closed and asserts it on one snapshot (opened is read before closed, and closed never exceeds
    // opened): a worker that passed its check just before close() may still open - and then close - one more sub-stream
    // after the terminal returned, so re-reading both counters after the loop saw them equal can race.
    private static void assertAllClosed(final AtomicInteger opened, final AtomicInteger closed, final String message) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + 20_000;
        int o = opened.get();
        int c = closed.get();

        while (o != c && System.currentTimeMillis() < deadline) {
            Thread.sleep(2);
            o = opened.get();
            c = closed.get();
        }

        assertEquals(o, c, message);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Window operations (slidingMap / forEachPair / forEachTriple) give the windows of the sequential implementation.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testWindowOperationsMatchSequential() {
        for (int inc = 1; inc <= 5; inc++) {
            final int increment = inc;

            for (final boolean ignore : new boolean[] { false, true }) {
                checkAgainstSequential("slidingMap2 inc=" + increment + " ignore=" + ignore,
                        s -> s.slidingMap(increment, ignore, (a, b) -> a + ":" + b).toList());
                checkAgainstSequential("slidingMap3 inc=" + increment + " ignore=" + ignore,
                        s -> s.slidingMap(increment, ignore, (a, b, c) -> a + ":" + b + ":" + c).toList());
            }

            checkAgainstSequential("forEachPair inc=" + increment, s -> {
                final List<String> out = Collections.synchronizedList(new ArrayList<>());
                s.forEachPair(increment, (a, b) -> out.add(a + ":" + b));
                return out;
            });

            checkAgainstSequential("forEachTriple inc=" + increment, s -> {
                final List<String> out = Collections.synchronizedList(new ArrayList<>());
                s.forEachTriple(increment, (a, b, c) -> out.add(a + ":" + b + ":" + c));
                return out;
            });
        }
    }

    @Test
    public void testOtherOperationsMatchSequential() {
        checkAgainstSequential("mapFirstOrElse", s -> s.mapFirstOrElse(x -> "F" + x, x -> "E" + x).toList());
        checkAgainstSequential("mapLastOrElse", s -> s.mapLastOrElse(x -> "L" + x, x -> "E" + x).toList());
        checkAgainstSequential("dropWhile", s -> s.dropWhile(x -> x < 4).toList());
        checkAgainstSequential("filter", s -> s.filter(x -> x % 2 == 0).toList());
        checkAgainstSequential("flatMapArray", s -> s.flatMapArray(x -> new Integer[] { x, x }).toList());
        checkAgainstSequential("flatmap", s -> s.flatmap(x -> Arrays.asList(x, -x)).toList());
        checkAgainstSequential("flatMap", s -> s.flatMap(x -> Stream.of(x, -x)).toList());
        checkAgainstSequential("intersection", s -> s.intersection(x -> x % 3, Arrays.asList(0, 1, 1)).map(x -> x % 3).toList());
        checkAgainstSequential("difference", s -> s.difference(x -> x % 3, Arrays.asList(0, 1, 1)).map(x -> x % 3).toList());
        checkAgainstSequential("collect", s -> s.collect(java.util.stream.Collectors.toList()));
        checkAgainstSequential("min", s -> Arrays.asList(s.min(Integer::compare).orElse(-1)));
        checkAgainstSequential("max", s -> Arrays.asList(s.max(Integer::compare).orElse(-1)));
        checkAgainstSequential("reduce", s -> Arrays.asList(s.reduce(Integer::sum).orElse(-1)));
        checkAgainstSequential("reduce3", s -> Arrays.asList(s.reduce(0, Integer::sum, Integer::sum)));
        checkAgainstSequential("findFirst", s -> Arrays.asList(s.findFirst(x -> x > 3).orElse(-1)));
        checkAgainstSequential("findLast", s -> Arrays.asList(s.findLast(x -> x < 6).orElse(-1)));
        checkAgainstSequential("hasMatchCountBetween", s -> Arrays.asList(s.hasMatchCountBetween(2, 3, x -> x % 2 == 0)));
        checkAgainstSequential("mapToInt", s -> s.mapToInt(x -> x * 2).boxed().toList());
        checkAgainstSequential("flatMapToInt", s -> s.flatMapToInt(x -> IntStream.of(x, x)).boxed().toList());
        checkAgainstSequential("toMap", s -> new ArrayList<>(s.toMap(x -> x % 3, x -> x, Integer::sum).entrySet()));
        checkAgainstSequential("groupTo", s -> new ArrayList<>(s.groupTo(x -> x % 3, java.util.stream.Collectors.summingInt(x -> x)).entrySet()));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // filter: the worker keeps only an accepted element (G16 memory fix) - correctness of the touched path.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFilterWithNullsAndRejectionsKeepsExactlyTheMatches() {
        final List<String> data = new ArrayList<>();

        for (int i = 0; i < 500; i++) {
            data.add(i % 7 == 0 ? null : "v" + i);
        }

        final List<String> expected = new ArrayList<>();

        for (final String s : data) {
            if (s == null || s.endsWith("3")) {
                expected.add(s);
            }
        }

        for (final int threads : new int[] { 2, 4, 8 }) {
            final List<String> actual = par(data, threads).filter(s -> s == null || s.endsWith("3")).toList();
            assertEquals(sortedStrings(expected), sortedStrings(actual), "threads=" + threads);
        }
    }

    @Test
    public void testFilterPredicateFailureStillPropagates() {
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> par(range(1000), 4).filter(x -> {
            if (x == 300) {
                throw new IllegalStateException("boom-G16");
            }

            return x % 2 == 0;
        }).toList());

        assertEquals("boom-G16", e.getMessage());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // collect(Collector) on a one-thread parallel stream runs the inherited sequential collect (G16 design fix).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCollectWithOneThreadRunsSequentialCollectAndClosesOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(range(10).iterator()).parallel(1).onClose(closed::incrementAndGet);
        assertTrue(s instanceof ParallelIteratorStream);

        final List<Integer> result = s.collect(java.util.stream.Collectors.toList());

        assertEquals(range(10), result); // one thread: encounter order is kept
        assertEquals(1, closed.get());
        assertTrue(((ParallelIteratorStream<Integer>) s).isClosed());
        assertThrows(IllegalStateException.class, s::count);
        assertEquals(1, closed.get());
    }

    @Test
    public void testCollectWithOneThreadAfterSequentialViewClosesViewToo() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(range(5).iterator()).parallel(1).onClose(closed::incrementAndGet);
        final Stream<Integer> view = s.sequential();

        assertEquals(Integer.valueOf(15), s.collect(java.util.stream.Collectors.summingInt(x -> x)));
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, view::count);
        assertEquals(1, closed.get());
    }

    @Test
    public void testMinMaxWithOneThread() {
        assertEquals(Integer.valueOf(1), Stream.of(Arrays.asList(3, 1, 2).iterator()).parallel(1).min(Integer::compare).get());
        assertEquals(Integer.valueOf(3), Stream.of(Arrays.asList(3, 1, 2).iterator()).parallel(1).max(Integer::compare).get());
        assertTrue(Stream.of(new ArrayList<Integer>().iterator()).parallel(1).min(Integer::compare).isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap: a sub-stream opened by a worker that is inside the mapper while the pipeline closes is still closed
    // (by that worker, once its adoption is refused) - the window the 2026-11-27 intermittent array-side failure hit.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFlatMapClosesSubStreamOpenedByWorkerBlockedInMapperDuringClose() throws Exception {
        for (int rep = 0; rep < 5; rep++) {
            final CountDownLatch inMapper = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();

            final Stream<Integer> s = par(range(1000), 2).flatMap(x -> {
                calls.incrementAndGet();

                if (x == 2) {
                    inMapper.countDown();

                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                opened.incrementAndGet();
                return Stream.of(x, x).onClose(closed::incrementAndGet);
            });

            final Iterator<Integer> iter = s.iterator();
            assertTrue(iter.hasNext());
            iter.next();
            assertTrue(inMapper.await(10, TimeUnit.SECONDS));

            s.close();
            final int callsAtClose = calls.get();
            release.countDown();

            assertAllClosed(opened, closed, "rep=" + rep);
            // At most one element pulled by the other worker just before close() can still reach the mapper.
            assertTrue(calls.get() <= callsAtClose + 1, calls.get() + " > " + callsAtClose + " + 1");
        }
    }

    @Test
    public void testFlatMapToIntClosesSubStreamOpenedByWorkerBlockedInMapperDuringClose() throws Exception {
        final CountDownLatch inMapper = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();

        final IntStream s = par(range(1000), 2).flatMapToInt(x -> {
            if (x == 2) {
                inMapper.countDown();

                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            opened.incrementAndGet();
            return IntStream.of(x, x).onClose(closed::incrementAndGet);
        });

        final com.landawn.abacus.util.IntIterator iter = s.iterator();
        assertTrue(iter.hasNext());
        iter.nextInt();
        assertTrue(inMapper.await(10, TimeUnit.SECONDS));

        s.close();
        release.countDown();

        assertAllClosed(opened, closed, "opened/closed");
    }

    @Test
    public void testFlatMapEarlyCloseByLimitClosesEverySubStream() throws Exception {
        for (final int threads : new int[] { 2, 3, 8 }) {
            for (int rep = 0; rep < 20; rep++) {
                final AtomicInteger opened = new AtomicInteger();
                final AtomicInteger closed = new AtomicInteger();

                final List<Integer> head = par(range(2000), threads).flatMap(x -> {
                    opened.incrementAndGet();
                    return Stream.of(x, x).onClose(closed::incrementAndGet);
                }).limit(5).toList();

                assertEquals(5, head.size());
                assertAllClosed(opened, closed, "threads=" + threads + " rep=" + rep);
                assertTrue(opened.get() < 2000, "mapper kept running over the whole source: " + opened.get());
            }
        }
    }
}
