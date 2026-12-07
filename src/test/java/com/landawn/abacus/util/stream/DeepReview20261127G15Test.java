package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G15: {@link ParallelArrayStream}.
 */
public class DeepReview20261127G15Test extends TestBase {

    private static final int[] THREADS = { 2, 3, 7 };

    /** Counts the tasks submitted through it and runs them on its own daemon pool. */
    private static final class CountingExecutor implements Executor, AutoCloseable {
        final AtomicInteger tasks = new AtomicInteger();
        private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            final Thread t = new Thread(r, "g15-counting");
            t.setDaemon(true);
            return t;
        });

        @Override
        public void execute(final Runnable command) {
            tasks.incrementAndGet();
            pool.execute(command);
        }

        /** Waits until every task submitted so far has finished. */
        boolean awaitQuiescence() throws InterruptedException {
            pool.shutdown();
            return pool.awaitTermination(30, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            pool.shutdownNow();
        }
    }

    private static Integer[] data(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static <T> ParallelArrayStream<T> par(final T[] a, final int from, final int to, final int threads, final SplitStrategy split,
            final Executor executor) {
        return new ParallelArrayStream<>(a, from, to, false, null, threads, split, executor == null ? null : new AsyncExecutor(executor), false, null);
    }

    private static <T> ParallelArrayStream<T> par(final T[] a, final int threads, final SplitStrategy split) {
        return par(a, 0, a.length, threads, split, null);
    }

    private static <T> List<String> sortedStrings(final List<T> list) {
        final List<String> result = new ArrayList<>(list.size());

        for (final T e : list) {
            result.add(String.valueOf(e));
        }

        Collections.sort(result);
        return result;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // mapFirstOrElse: one stage over the array, no more workers than elements
    // ---------------------------------------------------------------------------------------------------------------

    /** mapFirstOrElse used to delegate to a ParallelIteratorStream, which started maxThreadNum workers for any slice length. */
    @Test
    public void testMapFirstOrElseStartsNoMoreWorkersThanElements() {
        for (final SplitStrategy split : SplitStrategy.values()) {
            try (CountingExecutor executor = new CountingExecutor()) {
                final List<Integer> result = new ArrayList<>(
                        par(new Integer[] { 1, 2 }, 0, 2, 16, split, executor).mapFirstOrElse(x -> x * 10, x -> -x).toList());
                Collections.sort(result);

                assertEquals(Arrays.asList(-2, 10), result, split.name());
                assertTrue(executor.tasks.get() <= 2, split + ": " + executor.tasks.get() + " workers for 2 elements");
            }
        }
    }

    @Test
    public void testMapFirstOrElseAndMapLastOrElseMatchSequential() {
        for (final int threads : THREADS) {
            for (final SplitStrategy split : SplitStrategy.values()) {
                for (int len = 0; len <= 23; len++) {
                    final Integer[] a = data(len + 3);
                    // A sub-range, so the first/last element is not at index 0 / a.length - 1.
                    final int from = 2;
                    final int to = from + len;
                    final Function<Integer, String> first = x -> "F" + x;
                    final Function<Integer, String> other = x -> "E" + x;

                    assertEquals(sortedStrings(Stream.of(a, from, to).mapFirstOrElse(first, other).toList()),
                            sortedStrings(par(a, from, to, threads, split, null).mapFirstOrElse(first, other).toList()), threads + "/" + split + "/" + len);
                    assertEquals(sortedStrings(Stream.of(a, from, to).mapLastOrElse(first, other).toList()),
                            sortedStrings(par(a, from, to, threads, split, null).mapLastOrElse(first, other).toList()), threads + "/" + split + "/" + len);
                }
            }
        }
    }

    @Test
    public void testMapFirstOrElseFailurePropagatesAndClosesSource() {
        for (final SplitStrategy split : SplitStrategy.values()) {
            final AtomicBoolean sourceClosed = new AtomicBoolean();
            final Stream<String> s = par(data(50), 4, split).onClose(() -> sourceClosed.set(true)).mapFirstOrElse(x -> {
                throw new IllegalStateException("first-" + x);
            }, String::valueOf);

            final IllegalStateException e = assertThrows(IllegalStateException.class, s::toList);
            assertEquals("first-0", e.getMessage());
            assertTrue(sourceClosed.get(), split.name());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // zipWith: no more zip workers than tuples
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipWithStartsNoMoreWorkersThanTuples() {
        final Integer[] two = { 1, 2 };
        final List<Integer> ten = Arrays.asList(data(10));

        try (CountingExecutor executor = new CountingExecutor()) {
            final List<Integer> result = new ArrayList<>(par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor).zipWith(ten, Integer::sum).toList());
            Collections.sort(result);
            assertEquals(Arrays.asList(1, 3), result);
            assertTrue(executor.tasks.get() <= 2, "zipWith(Collection): " + executor.tasks.get());
        }

        try (CountingExecutor executor = new CountingExecutor()) {
            assertEquals(2, par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor).zipWith(ten, ten, (x, y, z) -> x + y + z).count());
            assertTrue(executor.tasks.get() <= 2, "zipWith(Collection, Collection): " + executor.tasks.get());
        }

        try (CountingExecutor executor = new CountingExecutor()) {
            assertEquals(2, par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor).zipWith(Stream.of(ten), Integer::sum).count());
            assertTrue(executor.tasks.get() <= 2, "zipWith(Stream): " + executor.tasks.get());
        }

        try (CountingExecutor executor = new CountingExecutor()) {
            assertEquals(2, par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor).zipWith(Stream.of(ten), Stream.of(ten), (x, y, z) -> x + y + z).count());
            assertTrue(executor.tasks.get() <= 2, "zipWith(Stream, Stream): " + executor.tasks.get());
        }

        try (CountingExecutor executor = new CountingExecutor()) {
            // Padded: as many tuples as the longest input (3).
            assertEquals(3, par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor).zipWith(Arrays.asList(7, 8, 9), 0, 0, Integer::sum).count());
            assertTrue(executor.tasks.get() <= 3, "padded zipWith(Collection): " + executor.tasks.get());
        }

        try (CountingExecutor executor = new CountingExecutor()) {
            assertEquals(4,
                    par(two, 0, 2, 16, SplitStrategy.ITERATOR, executor)
                            .zipWith(Arrays.asList(7, 8, 9), Arrays.asList(1, 1, 1, 1), 0, 0, 0, (x, y, z) -> x + y + z)
                            .count());
            assertTrue(executor.tasks.get() <= 4, "padded zipWith(Collection, Collection): " + executor.tasks.get());
        }
    }

    @Test
    public void testZipWithResultsMatchSequential() {
        final List<Integer> b = Arrays.asList(10, 20, 30, 40, 50, 60, 70);
        final List<Integer> c = Arrays.asList(100, 200, 300);

        for (final int threads : THREADS) {
            for (int len = 0; len <= 9; len++) {
                final Integer[] a = data(len);
                final String msg = threads + "/" + len;

                assertEquals(sortedStrings(Stream.of(a).zipWith(b, Integer::sum).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(b, Integer::sum).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith(b, -1, -2, Integer::sum).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(b, -1, -2, Integer::sum).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith(b, c, (x, y, z) -> x + y + z).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(b, c, (x, y, z) -> x + y + z).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith(b, c, -1, -2, -3, (x, y, z) -> x + y + z).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(b, c, -1, -2, -3, (x, y, z) -> x + y + z).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith(Stream.of(b), Integer::sum).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(Stream.of(b), Integer::sum).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith(Stream.of(b), Stream.of(c), (x, y, z) -> x + y + z).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith(Stream.of(b), Stream.of(c), (x, y, z) -> x + y + z).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).zipWith((List<Integer>) null, Integer::sum).toList()),
                        sortedStrings(par(a, threads, SplitStrategy.ITERATOR).zipWith((List<Integer>) null, Integer::sum).toList()), msg);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // slidingMap / forEachPair / forEachTriple: lock-free window claiming
    // ---------------------------------------------------------------------------------------------------------------

    private static final int[] INCREMENTS = { 1, 2, 3, 4, 5, 7, 1_000_000_000, Integer.MAX_VALUE };

    @Test
    public void testSlidingMapMatchesSequential() {
        for (final int threads : THREADS) {
            for (final SplitStrategy split : SplitStrategy.values()) {
                for (int len = 0; len <= 13; len++) {
                    final Integer[] a = data(len + 3);
                    final int from = 1;
                    final int to = from + len;

                    for (final int increment : INCREMENTS) {
                        for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                            final String msg = threads + "/" + split + "/" + len + "/" + increment + "/" + ignoreNotPaired;

                            assertEquals(sortedStrings(Stream.of(a, from, to).slidingMap(increment, ignoreNotPaired, (x, y) -> x + ":" + y).toList()),
                                    sortedStrings(
                                            par(a, from, to, threads, split, null).slidingMap(increment, ignoreNotPaired, (x, y) -> x + ":" + y).toList()),
                                    msg);
                            assertEquals(
                                    sortedStrings(Stream.of(a, from, to).slidingMap(increment, ignoreNotPaired, (x, y, z) -> x + ":" + y + ":" + z).toList()),
                                    sortedStrings(
                                            par(a, from, to, threads, split, null).slidingMap(increment, ignoreNotPaired, (x, y, z) -> x + ":" + y + ":" + z)
                                                    .toList()),
                                    msg);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testForEachPairAndForEachTripleMatchSequential() {
        for (final int threads : THREADS) {
            for (int len = 0; len <= 13; len++) {
                final Integer[] a = data(len + 3);
                final int from = 2;
                final int to = from + len;

                for (final int increment : INCREMENTS) {
                    final String msg = threads + "/" + len + "/" + increment;

                    final List<String> seqPairs = new ArrayList<>();
                    Stream.of(a, from, to).forEachPair(increment, (x, y) -> seqPairs.add(x + ":" + y));
                    final List<String> parPairs = Collections.synchronizedList(new ArrayList<>());
                    par(a, from, to, threads, SplitStrategy.ITERATOR, null).forEachPair(increment, (x, y) -> parPairs.add(x + ":" + y));
                    assertEquals(sortedStrings(seqPairs), sortedStrings(parPairs), msg);

                    final List<String> seqTriples = new ArrayList<>();
                    Stream.of(a, from, to).forEachTriple(increment, (x, y, z) -> seqTriples.add(x + ":" + y + ":" + z));
                    final List<String> parTriples = Collections.synchronizedList(new ArrayList<>());
                    par(a, from, to, threads, SplitStrategy.ITERATOR, null).forEachTriple(increment, (x, y, z) -> parTriples.add(x + ":" + y + ":" + z));
                    assertEquals(sortedStrings(seqTriples), sortedStrings(parTriples), msg);
                }
            }
        }
    }

    @Test
    public void testSlidingWindowFailuresPropagateAndCloseSource() {
        final AtomicBoolean closed = new AtomicBoolean();

        final IllegalStateException e1 = assertThrows(IllegalStateException.class,
                () -> par(data(40), 4, SplitStrategy.ITERATOR).onClose(() -> closed.set(true)).forEachPair(1, (x, y) -> {
                    if (x == 17) {
                        throw new IllegalStateException("pair-17");
                    }
                }));
        assertEquals("pair-17", e1.getMessage());
        assertTrue(closed.getAndSet(false));

        final IllegalStateException e2 = assertThrows(IllegalStateException.class,
                () -> par(data(40), 4, SplitStrategy.ITERATOR).onClose(() -> closed.set(true)).forEachTriple(2, (x, y, z) -> {
                    if (x == 18) {
                        throw new IllegalStateException("triple-18");
                    }
                }));
        assertEquals("triple-18", e2.getMessage());
        assertTrue(closed.getAndSet(false));

        final Stream<Integer> s = par(data(40), 4, SplitStrategy.ARRAY).onClose(() -> closed.set(true)).slidingMap(3, false, (x, y) -> {
            if (x == 21) {
                throw new IllegalStateException("sliding-21");
            }

            return x;
        });
        assertEquals("sliding-21", assertThrows(IllegalStateException.class, s::toList).getMessage());
        assertTrue(closed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // filter / flatmap / flatMapArray: workers stop scanning after close() and after a sibling's callback failure
    // ---------------------------------------------------------------------------------------------------------------

    /** The callback of a stage: counts its calls, parks on {@code parkAt}, fails on {@code failAt}, matches {@code matches}. */
    private static final class Callback {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch parked;
        final CountDownLatch release = new CountDownLatch(1);
        private final List<Integer> parkAt;
        private final Integer failAt;
        private final List<Integer> matches;

        Callback(final List<Integer> matches, final List<Integer> parkAt, final Integer failAt) {
            this.matches = matches;
            this.parkAt = parkAt;
            this.failAt = failAt;
            this.parked = new CountDownLatch(parkAt.size());
        }

        boolean test(final Integer x) {
            calls.incrementAndGet();

            if (parkAt.contains(x)) {
                parked.countDown();
                await(release);
                return false;
            }

            if (x.equals(failAt)) {
                await(parked);
                throw new IllegalStateException("fail-" + x);
            }

            return matches.contains(x);
        }

        private static void await(final CountDownLatch latch) {
            try {
                latch.await(30, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private interface Stage {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> apply(Stream<Integer> source, Callback callback);
    }

    private static final String[] SCANNING_STAGE_NAMES = { "filter", "flatmap", "flatMapArray" };

    private static final Stage[] SCANNING_STAGES = { //
            (s, cb) -> s.filter(cb::test), //
            (s, cb) -> s.flatmap(x -> cb.test(x) ? Collections.singletonList(x) : Collections.<Integer> emptyList()), //
            (s, cb) -> s.flatMapArray(x -> cb.test(x) ? new Integer[] { x } : new Integer[0]) };

    private static final String[] FLAT_MAP_STAGE_NAMES = { "flatMap", "flatMapToChar", "flatMapToByte", "flatMapToShort", "flatMapToInt", "flatMapToLong",
            "flatMapToFloat", "flatMapToDouble" };

    // Non-matching elements map to empty streams, so a worker that is not stopped keeps calling the mapper.
    private static final Stage[] FLAT_MAP_STAGES = { //
            (s, cb) -> s.flatMap(x -> cb.test(x) ? Stream.of(x) : Stream.<Integer> empty()), //
            (s, cb) -> s.flatMapToChar(x -> cb.test(x) ? CharStream.of((char) ('a' + x % 26)) : CharStream.empty()), //
            (s, cb) -> s.flatMapToByte(x -> cb.test(x) ? ByteStream.of((byte) x.intValue()) : ByteStream.empty()), //
            (s, cb) -> s.flatMapToShort(x -> cb.test(x) ? ShortStream.of((short) x.intValue()) : ShortStream.empty()), //
            (s, cb) -> s.flatMapToInt(x -> cb.test(x) ? IntStream.of(x) : IntStream.empty()), //
            (s, cb) -> s.flatMapToLong(x -> cb.test(x) ? LongStream.of(x) : LongStream.empty()), //
            (s, cb) -> s.flatMapToFloat(x -> cb.test(x) ? FloatStream.of(x) : FloatStream.empty()), //
            (s, cb) -> s.flatMapToDouble(x -> cb.test(x) ? DoubleStream.of(x) : DoubleStream.empty()) };

    /**
     * The number of consecutive indices a worker of {@code stage} claims at a time from the ITERATOR cursor over the
     * 2000 elements and 2 threads of the scenarios below: {@code filter} claims runs of
     * {@code iteratorSplitChunkSize(2000, 2)} indices (deep review 2026-12-04 G24), the other stages one index.
     */
    private static int iteratorRun(final String stage) {
        return "filter".equals(stage) ? StreamBase.iteratorSplitChunkSize(2000, 2) : 1;
    }

    private static String expectedFourCalls(final String[] names) {
        final List<String> expected = new ArrayList<>();

        for (final SplitStrategy split : SplitStrategy.values()) {
            for (final String name : names) {
                expected.add(name + "/" + split + "=4");
            }
        }

        return expected.toString();
    }

    /**
     * Two workers over 2000 elements. Each first hands over one element (its first match), then parks inside the callback
     * of the next one (ARRAY: slices [0, 1000) and [1000, 2000); ITERATOR: elements 0..3 from the shared cursor, or for
     * a stage that claims runs of {@code run} indices, the first two elements of the runs [0, run) and [run, 2 * run)).
     * The stream is closed while both are parked; once released, neither may call the callback again. Returns
     * "stage/split=calls".
     */
    private static List<String> callCountsAfterClose(final String[] names, final Stage[] stages) throws Exception {
        final List<String> callCounts = new ArrayList<>();

        for (final SplitStrategy split : SplitStrategy.values()) {
            for (int stage = 0; stage < stages.length; stage++) {
                final String msg = names[stage] + "/" + split;
                final boolean array = split == SplitStrategy.ARRAY;
                final int run = iteratorRun(names[stage]);
                final Callback cb = array ? new Callback(Arrays.asList(0, 1000), Arrays.asList(1, 1001), null)
                        : run == 1 ? new Callback(Arrays.asList(0, 1), Arrays.asList(2, 3), null)
                                : new Callback(Arrays.asList(0, run), Arrays.asList(1, run + 1), null);

                try (CountingExecutor executor = new CountingExecutor()) {
                    final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stages[stage].apply(par(data(2000), 0, 2000, 2, split, executor), cb);
                    final Iterator<?> iter = (Iterator<?>) s.iterator();

                    // Both matches are handed over before their workers park.
                    iter.next();
                    iter.next();
                    assertTrue(cb.parked.await(30, TimeUnit.SECONDS), msg);

                    s.close();
                    cb.release.countDown();

                    assertTrue(executor.awaitQuiescence(), msg);
                    callCounts.add(msg + "=" + cb.calls.get());
                }
            }
        }

        return callCounts;
    }

    /**
     * As above, but one worker fails while the other is parked; the parked worker, once released, must not call the
     * callback again although the stream has not been closed yet. Returns "stage/split=calls".
     */
    private static List<String> callCountsAfterSiblingFailure(final String[] names, final Stage[] stages) throws Exception {
        final List<String> callCounts = new ArrayList<>();

        for (final SplitStrategy split : SplitStrategy.values()) {
            for (int stage = 0; stage < stages.length; stage++) {
                final String msg = names[stage] + "/" + split;
                final boolean array = split == SplitStrategy.ARRAY;
                final int run = iteratorRun(names[stage]);
                // ARRAY and ITERATOR runs: the worker of the first slice/run fails on element 1 while the other is parked.
                final Callback cb = array ? new Callback(Arrays.asList(0, 1000), Arrays.asList(1001), 1)
                        : run == 1 ? new Callback(Arrays.asList(0, 1), Arrays.asList(2), 3) : new Callback(Arrays.asList(0, run), Arrays.asList(run + 1), 1);

                try (CountingExecutor executor = new CountingExecutor()) {
                    final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stages[stage].apply(par(data(2000), 0, 2000, 2, split, executor), cb);
                    final Iterator<?> iter = (Iterator<?>) s.iterator();

                    final IllegalStateException e = assertThrows(IllegalStateException.class, () -> {
                        while (iter.hasNext()) {
                            iter.next();
                        }
                    }, msg);
                    assertEquals(array || run > 1 ? "fail-1" : "fail-3", e.getMessage(), msg);

                    cb.release.countDown();

                    assertTrue(executor.awaitQuiescence(), msg);
                    callCounts.add(msg + "=" + cb.calls.get());

                    s.close();
                }
            }
        }

        return callCounts;
    }

    /** filter/flatmap/flatMapArray used to keep calling the callback for the rest of the source after close(): 2000 calls instead of 4. */
    @Test
    public void testScanningStagesStopOnClose() throws Exception {
        assertEquals(expectedFourCalls(SCANNING_STAGE_NAMES), callCountsAfterClose(SCANNING_STAGE_NAMES, SCANNING_STAGES).toString());
    }

    @Test
    public void testScanningStagesStopAfterSiblingFailure() throws Exception {
        assertEquals(expectedFourCalls(SCANNING_STAGE_NAMES), callCountsAfterSiblingFailure(SCANNING_STAGE_NAMES, SCANNING_STAGES).toString());
    }

    /** flatMap/flatMapTo* used to keep calling the mapper after a sibling's failure until the stream was closed. */
    @Test
    public void testFlatMapStagesStopAfterSiblingFailure() throws Exception {
        assertEquals(expectedFourCalls(FLAT_MAP_STAGE_NAMES), callCountsAfterSiblingFailure(FLAT_MAP_STAGE_NAMES, FLAT_MAP_STAGES).toString());
    }

    /** Regression check: flatMap/flatMapTo* still stop on close() (through their MappedStreamHolder). */
    @Test
    public void testFlatMapStagesStillStopOnClose() throws Exception {
        assertEquals(expectedFourCalls(FLAT_MAP_STAGE_NAMES), callCountsAfterClose(FLAT_MAP_STAGE_NAMES, FLAT_MAP_STAGES).toString());
    }

    @Test
    public void testScanningStagesMatchSequential() {
        for (final int threads : THREADS) {
            for (final SplitStrategy split : SplitStrategy.values()) {
                final Integer[] a = data(200);
                final String msg = threads + "/" + split;

                assertEquals(sortedStrings(Stream.of(a).filter(x -> x % 3 == 0).toList()),
                        sortedStrings(par(a, threads, split).filter(x -> x % 3 == 0).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).flatmap(x -> x % 4 == 0 ? Arrays.asList(x, -x) : Collections.<Integer> emptyList()).toList()),
                        sortedStrings(par(a, threads, split).flatmap(x -> x % 4 == 0 ? Arrays.asList(x, -x) : Collections.<Integer> emptyList()).toList()),
                        msg);
                assertEquals(sortedStrings(Stream.of(a).flatMapArray(x -> x % 5 == 0 ? new Integer[] { x, -x } : null).toList()),
                        sortedStrings(par(a, threads, split).flatMapArray(x -> x % 5 == 0 ? new Integer[] { x, -x } : null).toList()), msg);
                // intersection/difference are built on filter.
                assertEquals(sortedStrings(Stream.of(a).intersection(Arrays.asList(5, 7, 7, 400)).toList()),
                        sortedStrings(par(a, threads, split).intersection(Arrays.asList(5, 7, 7, 400)).toList()), msg);
                assertEquals(sortedStrings(Stream.of(a).difference(x -> x % 10, Arrays.asList(1, 2, 3)).toList()).size(),
                        sortedStrings(par(a, threads, split).difference(x -> x % 10, Arrays.asList(1, 2, 3)).toList()).size(), msg);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap: a sub-stream that a worker still maps while the pipeline is closed is closed by that worker
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The worker that maps element 0 is held inside the mapper until the pipeline has been closed; the sub-stream it then
     * returns can no longer be adopted, so the worker closes it itself. Nothing is leaked; the counts only converge after
     * that straggler has finished (close() does not wait for the workers).
     */
    @Test
    public void testFlatMapSubStreamReturnedAfterCloseIsClosed() throws Exception {
        for (final SplitStrategy split : SplitStrategy.values()) {
            final CountDownLatch inMapper = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final CountDownLatch lateSubStreamClosed = new CountDownLatch(1);
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final List<Integer> head = new ArrayList<>();

            try (Stream<Integer> s = par(data(100), 2, split).flatMap(x -> {
                if (x == 0) {
                    inMapper.countDown();

                    try {
                        release.await(20, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                opened.incrementAndGet();

                return Stream.of(x, x).onClose(() -> {
                    closed.incrementAndGet();

                    if (x == 0) {
                        lateSubStreamClosed.countDown();
                    }
                });
            })) {
                final Iterator<Integer> iter = s.iterator();

                while (head.size() < 5) {
                    head.add(iter.next());
                }

                assertTrue(inMapper.await(20, TimeUnit.SECONDS), split.name());
            }

            assertFalse(head.contains(0), split.name());
            // close() returned without waiting for the worker held in mapper(0).
            assertEquals(1, release.getCount(), split.name());
            release.countDown();

            assertTrue(lateSubStreamClosed.await(20, TimeUnit.SECONDS), split + ": the sub-stream returned after close() was not closed");

            // Read opened before closed and compare that one snapshot: closed never exceeds opened, so a snapshot can only
            // differ while a worker is still between opening and closing a sub-stream.
            final long deadline = System.currentTimeMillis() + 20_000;
            int o;
            int c;

            do {
                o = opened.get();
                c = closed.get();
            } while (o != c && System.currentTimeMillis() < deadline && sleepQuietly(5));

            assertEquals(o, c, split.name());
        }
    }

    private static boolean sleepQuietly(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return true;
    }
}
