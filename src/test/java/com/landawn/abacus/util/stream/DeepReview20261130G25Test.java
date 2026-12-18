package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.u.OptionalInt;

/**
 * Deep review 2026-11-30, group G25: {@code ParallelIteratorIntStream}. The review changed Javadoc only; these tests pin
 * the behaviour that the added Javadoc states (laziness, single-thread paths, takeWhile/dropWhile boundaries,
 * findFirst position, zip pairing, mapped-stream closing, executor rejection, the sequential view).
 */
public class DeepReview20261130G25Test extends TestBase {

    private static final int THREADS = 4;

    /**
     * An iterator over 0..limit-1 that counts how many elements were taken from it.
     */
    private static final class CountingSource extends IntIterator {
        private final int limit;
        private final AtomicInteger pulls = new AtomicInteger();
        private int cursor = 0;

        CountingSource(final int limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return cursor < limit;
        }

        @Override
        public int nextInt() {
            pulls.incrementAndGet();
            return cursor++;
        }
    }

    private static int[] range(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static IntStream parallelOf(final int n, final int threads) {
        return IntStream.of(IntIterator.of(range(n))).parallel(threads);
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }

    @Test
    public void testSourceIsParallelIteratorIntStream() {
        try (IntStream s = parallelOf(3, THREADS)) {
            assertEquals(ParallelIteratorIntStream.class, s.getClass());
            assertTrue(s.isParallel());
        }
    }

    @Test
    @Timeout(30)
    public void testIntermediateOperationsAreLazy() {
        final Map<String, Function<IntStream, AutoCloseable>> ops = new LinkedHashMap<>();
        final AtomicInteger calls = new AtomicInteger();

        ops.put("filter", s -> s.filter(i -> calls.incrementAndGet() > 0));
        ops.put("takeWhile", s -> s.takeWhile(i -> calls.incrementAndGet() > 0));
        ops.put("dropWhile", s -> s.dropWhile(i -> calls.incrementAndGet() < 0));
        ops.put("map", s -> s.map(i -> calls.incrementAndGet()));
        ops.put("mapToChar", s -> s.mapToChar(i -> (char) calls.incrementAndGet()));
        ops.put("mapToByte", s -> s.mapToByte(i -> (byte) calls.incrementAndGet()));
        ops.put("mapToShort", s -> s.mapToShort(i -> (short) calls.incrementAndGet()));
        ops.put("mapToLong", s -> s.mapToLong(i -> calls.incrementAndGet()));
        ops.put("mapToFloat", s -> s.mapToFloat(i -> calls.incrementAndGet()));
        ops.put("mapToDouble", s -> s.mapToDouble(i -> calls.incrementAndGet()));
        ops.put("mapToObj", s -> s.mapToObj(i -> calls.incrementAndGet()));
        ops.put("flatMap", s -> s.flatMap(i -> IntStream.of(calls.incrementAndGet())));
        ops.put("flatmap", s -> s.flatmap(i -> Arrays.asList(calls.incrementAndGet())));
        ops.put("flatMapArray", s -> s.flatMapArray(i -> new int[] { calls.incrementAndGet() }));
        ops.put("flatMapToChar", s -> s.flatMapToChar(i -> CharStream.of((char) calls.incrementAndGet())));
        ops.put("flatMapToByte", s -> s.flatMapToByte(i -> ByteStream.of((byte) calls.incrementAndGet())));
        ops.put("flatMapToShort", s -> s.flatMapToShort(i -> ShortStream.of((short) calls.incrementAndGet())));
        ops.put("flatMapToLong", s -> s.flatMapToLong(i -> LongStream.of(calls.incrementAndGet())));
        ops.put("flatMapToFloat", s -> s.flatMapToFloat(i -> FloatStream.of(calls.incrementAndGet())));
        ops.put("flatMapToDouble", s -> s.flatMapToDouble(i -> DoubleStream.of(calls.incrementAndGet())));
        ops.put("flatMapToObj", s -> s.flatMapToObj(i -> Stream.of(calls.incrementAndGet())));
        ops.put("flatMapArrayToObj", s -> s.flatMapArrayToObj(i -> new Integer[] { calls.incrementAndGet() }));
        ops.put("flatmapToObj", s -> s.flatmapToObj(i -> Arrays.asList(calls.incrementAndGet())));
        ops.put("onEach", s -> s.onEach(i -> calls.incrementAndGet()));
        ops.put("zipWith", s -> s.zipWith(IntStream.of(range(10)), (a, b) -> calls.incrementAndGet()));
        ops.put("zipWithPadded", s -> s.zipWith(IntStream.of(range(10)), 0, 0, (a, b) -> calls.incrementAndGet()));

        for (final int threads : new int[] { 1, THREADS }) {
            for (final Map.Entry<String, Function<IntStream, AutoCloseable>> e : ops.entrySet()) {
                final CountingSource source = new CountingSource(100);
                final AtomicInteger closed = new AtomicInteger();
                final IntStream s = IntStream.of(source).onClose(closed::incrementAndGet).parallel(threads);

                try (AutoCloseable derived = e.getValue().apply(s)) {
                    assertTrue(((BaseStream<?, ?, ?, ?, ?, ?, ?, ?>) derived).isParallel(), e.getKey() + " threads=" + threads);
                    assertEquals(0, source.pulls.get(), e.getKey() + " threads=" + threads);
                    assertEquals(0, calls.get(), e.getKey() + " threads=" + threads);
                    assertEquals(0, closed.get(), e.getKey() + " threads=" + threads);
                } catch (final Exception ex) {
                    throw new AssertionError(e.getKey() + " threads=" + threads, ex);
                }

                // Closing a stage that was never traversed starts no worker and closes the source once.
                assertEquals(0, source.pulls.get(), e.getKey() + " threads=" + threads);
                assertEquals(0, calls.get(), e.getKey() + " threads=" + threads);
                assertEquals(1, closed.get(), e.getKey() + " threads=" + threads);
            }
        }
    }

    @Test
    @Timeout(30)
    public void testSingleThreadKeepsEncounterOrderAndStaysParallel() {
        final int n = 50;

        assertArrayEquals(new int[] { 0, 3, 6, 9 }, parallelOf(10, 1).filter(i -> i % 3 == 0).toArray());
        assertArrayEquals(new int[] { 0, 1, 2 }, parallelOf(10, 1).takeWhile(i -> i < 3).toArray());
        assertArrayEquals(new int[] { 7, 8, 9 }, parallelOf(10, 1).dropWhile(i -> i < 7).toArray());
        assertArrayEquals(new int[] { 0, 2, 4 }, parallelOf(3, 1).map(i -> i * 2).toArray());
        assertArrayEquals(new long[] { 0, 2, 4 }, parallelOf(3, 1).mapToLong(i -> i * 2L).toArray());
        assertEquals(Arrays.asList("0", "1", "2"), parallelOf(3, 1).mapToObj(String::valueOf).toList());
        assertArrayEquals(new int[] { 0, 0, 1, 1, 2, 2 }, parallelOf(3, 1).flatMap(i -> IntStream.of(i, i)).toArray());
        assertArrayEquals(new int[] { 0, 0, 1, 1, 2, 2 }, parallelOf(3, 1).flatmap(i -> Arrays.asList(i, i)).toArray());
        assertArrayEquals(new int[] { 0, 0, 1, 1, 2, 2 }, parallelOf(3, 1).flatMapArray(i -> new int[] { i, i }).toArray());
        assertEquals(Arrays.asList(0, 0, 1, 1, 2, 2), parallelOf(3, 1).flatMapToObj(i -> Stream.of(i, i)).toList());
        assertEquals(Arrays.asList(0, 0, 1, 1, 2, 2), parallelOf(3, 1).flatMapArrayToObj(i -> new Integer[] { i, i }).toList());
        assertEquals(Arrays.asList(0, 0, 1, 1, 2, 2), parallelOf(3, 1).flatmapToObj(i -> Arrays.asList(i, i)).toList());
        assertArrayEquals(new int[] { 0, 11, 22 }, parallelOf(3, 1).zipWith(IntStream.of(0, 10, 20, 30), (a, b) -> a + b).toArray());
        assertArrayEquals(new int[] { 0, 11, 22, 29 }, parallelOf(3, 1).zipWith(IntStream.of(0, 10, 20, 30), -1, -2, (a, b) -> a + b).toArray());

        final IntList seen = new IntList();
        assertArrayEquals(range(n), parallelOf(n, 1).onEach(seen::add).toArray());
        assertArrayEquals(range(n), seen.toArray());

        try (IntStream s = parallelOf(n, 1).filter(i -> true)) {
            assertEquals(ParallelIteratorIntStream.class, s.getClass());
        }

        try (IntStream s = parallelOf(n, 1).zipWith(IntStream.of(1, 2), (a, b) -> a)) {
            assertEquals(ParallelIteratorIntStream.class, s.getClass());
        }

        try (Stream<Integer> s = parallelOf(n, 1).flatMapArrayToObj(i -> new Integer[] { i })) {
            assertTrue(s.isParallel());
        }
    }

    @Test
    @Timeout(30)
    public void testInheritedOperationsReadInOrderAndReturnParallelStreams() {
        final int n = 1000;

        assertEquals(n * (n - 1) / 2, parallelOf(n, THREADS).sum());
        assertEquals(n, parallelOf(n, THREADS).count());
        assertEquals(0, parallelOf(n, THREADS).min().get());
        assertEquals(n - 1, parallelOf(n, THREADS).max().get());
        assertArrayEquals(range(n), parallelOf(n, THREADS).toArray());

        try (IntStream limited = parallelOf(n, THREADS).limit(5)) {
            assertTrue(limited.isParallel());
            assertArrayEquals(new int[] { 0, 1, 2, 3, 4 }, limited.toArray());
        }

        try (IntStream skipped = parallelOf(10, THREADS).skip(7)) {
            assertTrue(skipped.isParallel());
            assertArrayEquals(new int[] { 7, 8, 9 }, skipped.toArray());
        }

        try (IntStream distinct = IntStream.of(IntIterator.of(new int[] { 1, 1, 2, 2, 3 })).parallel(THREADS).distinct()) {
            assertTrue(distinct.isParallel());
            assertArrayEquals(new int[] { 1, 2, 3 }, distinct.toArray());
        }
    }

    @Test
    @Timeout(30)
    public void testParallelResultsMatchSequentialResults() {
        final int n = 2000;

        assertArrayEquals(IntStream.of(range(n)).filter(i -> i % 3 == 0).toArray(), sorted(parallelOf(n, THREADS).filter(i -> i % 3 == 0).toArray()));
        assertArrayEquals(range(n), sorted(parallelOf(n, THREADS).map(i -> n - 1 - i).toArray()));
        assertArrayEquals(IntStream.of(range(n)).flatMap(i -> IntStream.of(i, i)).toArray(),
                sorted(parallelOf(n, THREADS).flatMap(i -> i % 7 == 0 ? IntStream.of(i, i) : IntStream.of(i).append(i)).toArray()));
        assertArrayEquals(IntStream.of(range(n)).flatMapArray(i -> new int[] { i, i }).toArray(),
                sorted(parallelOf(n, THREADS).flatMapArray(i -> new int[] { i, i }).toArray()));

        final List<Integer> boxed = new ArrayList<>(parallelOf(n, THREADS).flatMapArrayToObj(i -> i % 5 == 0 ? null : new Integer[] { i }).toList());
        Collections.sort(boxed);
        assertEquals(IntStream.of(range(n)).filter(i -> i % 5 != 0).boxed().toList(), boxed);

        assertEquals(n * (n - 1) / 2, parallelOf(n, THREADS).reduce(0, Integer::sum));
        assertEquals(n * (n - 1) / 2, parallelOf(n, THREADS).reduce(Integer::sum).get());
        assertEquals(n, parallelOf(n, THREADS).collect(IntList::new, IntList::add, IntList::addAll).size());
        assertEquals(IntStream.of(range(n)).toMap(i -> i % 13, i -> i, Integer::sum), parallelOf(n, THREADS).toMap(i -> i % 13, i -> i, Integer::sum));
        assertEquals(IntStream.of(range(n)).groupTo(i -> i % 13, java.util.stream.Collectors.counting()),
                parallelOf(n, THREADS).groupTo(i -> i % 13, java.util.stream.Collectors.counting()));

        final AtomicInteger sum = new AtomicInteger();
        parallelOf(n, THREADS).forEach(sum::addAndGet);
        assertEquals(n * (n - 1) / 2, sum.get());
    }

    @Test
    @Timeout(30)
    public void testFlatmapSkipsNullCollectionsAndTreatsNullElementsAsZero() {
        for (final int threads : new int[] { 1, THREADS }) {
            final int[] result = sorted(parallelOf(6, threads).flatmap(i -> i % 2 == 0 ? null : Arrays.asList(i, null)).toArray());

            assertArrayEquals(new int[] { 0, 0, 0, 1, 3, 5 }, result, "threads=" + threads);
        }
    }

    @Test
    @Timeout(30)
    public void testFlatMapTreatsNullStreamAsEmpty() {
        for (final int threads : new int[] { 1, THREADS }) {
            assertArrayEquals(new int[] { 1, 3, 5 }, sorted(parallelOf(6, threads).flatMap(i -> i % 2 == 0 ? null : IntStream.of(i)).toArray()),
                    "threads=" + threads);
            assertEquals(3, parallelOf(6, threads).flatMapToObj(i -> i % 2 == 0 ? null : Stream.of(i)).count(), "threads=" + threads);
            assertEquals(3, parallelOf(6, threads).flatMapToLong(i -> i % 2 == 0 ? null : LongStream.of(i)).count(), "threads=" + threads);
        }
    }

    @Test
    @Timeout(30)
    public void testTakeWhileTakesNoElementAfterAMismatch() {
        final int n = 100_000;
        final int boundary = 100;
        final CountingSource source = new CountingSource(n);

        final int[] result = sorted(IntStream.of(source).parallel(THREADS).takeWhile(i -> i < boundary).toArray());

        assertArrayEquals(range(boundary), result);
        // Every element taken at or after the boundary fails the predicate and stops the stage, and a worker holds at
        // most one element at a time.
        assertTrue(source.pulls.get() <= boundary + THREADS, "pulls=" + source.pulls.get());
    }

    @Test
    @Timeout(30)
    public void testDropWhileDropsExactlyTheLeadingRun() {
        final int n = 1000;
        final AtomicInteger tests = new AtomicInteger();

        // 0..500 match (500 is even); 501 is the first element that does not; later even elements are kept.
        final int[] result = sorted(parallelOf(n, THREADS).dropWhile(i -> {
            tests.incrementAndGet();
            return i < 500 || i % 2 == 0;
        }).toArray());

        final int[] expected = new int[n - 501];

        for (int i = 0; i < expected.length; i++) {
            expected[i] = 501 + i;
        }

        assertArrayEquals(expected, result);
        // The predicate calls are serialized and stop with the first non-matching element.
        assertEquals(502, tests.get());
    }

    @Test
    @Timeout(30)
    public void testFindFirstReturnsTheMatchWithTheLowestPosition() throws Exception {
        final CountDownLatch laterMatchFound = new CountDownLatch(1);

        // Element 3 matches, but its test only finishes after a later element (>= 10) has been reported as a match.
        final OptionalInt first = parallelOf(1000, THREADS).findFirst(i -> {
            if (i == 3) {
                assertTrue(laterMatchFound.await(20, TimeUnit.SECONDS));
                return true;
            } else if (i >= 10) {
                laterMatchFound.countDown();
                return true;
            }

            return false;
        });

        assertEquals(3, first.get());
    }

    @Test
    @Timeout(30)
    public void testFindLastTestsEveryElement() throws Exception {
        final AtomicInteger tests = new AtomicInteger();

        final OptionalInt last = parallelOf(1000, THREADS).findLast(i -> {
            tests.incrementAndGet();
            return i % 10 == 7 || i < 50;
        });

        assertEquals(997, last.get());
        assertEquals(1000, tests.get());
        assertFalse(parallelOf(1000, THREADS).findLast(i -> i < 0).isPresent());
    }

    @Test
    @Timeout(30)
    public void testFindAnyReturnsAMatch() throws Exception {
        final OptionalInt any = parallelOf(1000, THREADS).findAny(i -> i % 100 == 99);

        assertTrue(any.isPresent());
        assertEquals(99, any.get() % 100);
        assertEquals(99, parallelOf(1000, 1).findAny(i -> i % 100 == 99).get());
        assertFalse(parallelOf(1000, THREADS).findAny(i -> i < 0).isPresent());
    }

    @Test
    @Timeout(30)
    public void testZipWithPairsElementsByPosition() {
        final int n = 5000;

        final int[] pairs = sorted(parallelOf(n, THREADS).zipWith(IntStream.of(range(n + 10)), (a, b) -> a == b ? a : -1).toArray());
        assertArrayEquals(range(n), pairs);

        final int[] triples = sorted(
                parallelOf(n, THREADS).zipWith(IntStream.of(range(n)), IntStream.of(range(n + 1)), (a, b, c) -> a == b && b == c ? a : -1).toArray());
        assertArrayEquals(range(n), triples);

        // Padded: the shorter source is continued with its valueForNone.
        assertArrayEquals(new int[] { -97, -96, 0, 2, 4 },
                sorted(parallelOf(3, THREADS).zipWith(IntStream.of(range(5)), -100, -200, (a, b) -> a + b).toArray()));
        assertArrayEquals(new int[] { -197, -196, 0, 2, 4 },
                sorted(parallelOf(5, THREADS).zipWith(IntStream.of(range(3)), -100, -200, (a, b) -> a + b).toArray()));
        assertArrayEquals(new int[] { -3997, -3996, 0, 3, 6 },
                sorted(parallelOf(3, THREADS).zipWith(IntStream.of(range(3)), IntStream.of(range(5)), -1000, -3000, -5000, (a, b, c) -> a + b + c).toArray()));
    }

    @Test
    @Timeout(30)
    public void testZipWithPartnerHandling() {
        for (final int threads : new int[] { 1, THREADS }) {
            final String msg = "threads=" + threads;

            // null partner: IllegalArgumentException, the receiver is closed
            final AtomicInteger closedA = new AtomicInteger();
            final IntStream a = IntStream.of(IntIterator.of(range(10))).onClose(closedA::incrementAndGet).parallel(threads);
            assertThrows(IllegalArgumentException.class, () -> a.zipWith((IntStream) null, (x, y) -> x), msg);
            assertEquals(1, closedA.get(), msg);

            // null function: only the receiver is closed, the partner stays usable
            final AtomicInteger closedA2 = new AtomicInteger();
            final AtomicInteger closedB2 = new AtomicInteger();
            final IntStream a2 = IntStream.of(IntIterator.of(range(10))).onClose(closedA2::incrementAndGet).parallel(threads);
            final IntStream b2 = IntStream.of(range(10)).onClose(closedB2::incrementAndGet);
            assertThrows(IllegalArgumentException.class, () -> a2.zipWith(b2, (java.util.function.IntBinaryOperator) null), msg);
            assertEquals(1, closedA2.get(), msg);
            assertEquals(0, closedB2.get(), msg);
            assertEquals(45, b2.sum(), msg);

            // closed partner: IllegalStateException, the receiver is closed too
            final AtomicInteger closedA3 = new AtomicInteger();
            final IntStream a3 = IntStream.of(IntIterator.of(range(10))).onClose(closedA3::incrementAndGet).parallel(threads);
            final IntStream b3 = IntStream.of(range(10));
            b3.close();
            assertThrows(IllegalStateException.class, () -> a3.zipWith(b3, (x, y) -> x), msg);
            assertEquals(1, closedA3.get(), msg);

            // closed third stream: the two streams opened before it are closed
            final AtomicInteger closedA4 = new AtomicInteger();
            final AtomicInteger closedB4 = new AtomicInteger();
            final IntStream a4 = IntStream.of(IntIterator.of(range(10))).onClose(closedA4::incrementAndGet).parallel(threads);
            final IntStream b4 = IntStream.of(range(10)).onClose(closedB4::incrementAndGet);
            final IntStream c4 = IntStream.of(range(10));
            c4.close();
            assertThrows(IllegalStateException.class, () -> a4.zipWith(b4, c4, (x, y, z) -> x), msg);
            assertEquals(1, closedA4.get(), msg);
            assertEquals(1, closedB4.get(), msg);

            // the zipped stream closes every source exactly once, traversed or not
            final AtomicInteger closedA5 = new AtomicInteger();
            final AtomicInteger closedB5 = new AtomicInteger();
            final AtomicInteger closedC5 = new AtomicInteger();
            IntStream.of(IntIterator.of(range(10)))
                    .onClose(closedA5::incrementAndGet)
                    .parallel(threads)
                    .zipWith(IntStream.of(range(10)).onClose(closedB5::incrementAndGet), IntStream.of(range(10)).onClose(closedC5::incrementAndGet), 0, 0, 0,
                            (x, y, z) -> x)
                    .close();
            assertEquals(1, closedA5.get(), msg);
            assertEquals(1, closedB5.get(), msg);
            assertEquals(1, closedC5.get(), msg);

            final AtomicInteger closedA6 = new AtomicInteger();
            final AtomicInteger closedB6 = new AtomicInteger();
            assertEquals(10,
                    IntStream.of(IntIterator.of(range(10)))
                            .onClose(closedA6::incrementAndGet)
                            .parallel(threads)
                            .zipWith(IntStream.of(range(20)).onClose(closedB6::incrementAndGet), (x, y) -> x)
                            .count(),
                    msg);
            assertEquals(1, closedA6.get(), msg);
            assertEquals(1, closedB6.get(), msg);
        }
    }

    @Test
    @Timeout(30)
    public void testFlatMapClosesEveryMappedStreamAfterAFullTraversal() {
        final int n = 500;

        for (final int threads : new int[] { 1, THREADS }) {
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final AtomicInteger sourceClosed = new AtomicInteger();

            final long count = IntStream.of(IntIterator.of(range(n))).onClose(sourceClosed::incrementAndGet).parallel(threads).flatMap(i -> {
                opened.incrementAndGet();
                return IntStream.of(i, i, i).onClose(closed::incrementAndGet);
            }).sum();

            assertEquals(3L * n * (n - 1) / 2, count, "threads=" + threads);
            assertEquals(n, opened.get(), "threads=" + threads);
            assertEquals(n, closed.get(), "threads=" + threads);
            assertEquals(1, sourceClosed.get(), "threads=" + threads);

            final AtomicInteger closedObj = new AtomicInteger();
            assertEquals(2L * n, parallelOf(n, threads).flatMapToObj(i -> Stream.of(i, i).onClose(closedObj::incrementAndGet)).count(), "threads=" + threads);
            assertEquals(n, closedObj.get(), "threads=" + threads);

            final AtomicInteger closedDouble = new AtomicInteger();
            assertEquals(n, parallelOf(n, threads).flatMapToDouble(i -> DoubleStream.of(i).onClose(closedDouble::incrementAndGet)).count(),
                    "threads=" + threads);
            assertEquals(n, closedDouble.get(), "threads=" + threads);
        }
    }

    @Test
    @Timeout(30)
    public void testRejectedWorkerSubmissionFailsTheOperationAndClosesTheStream() {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS, r -> {
            final Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });

        try {
            final Map<String, Function<IntStream, Object>> ops = new LinkedHashMap<>();
            ops.put("forEach", s -> {
                s.forEach(i -> {
                });
                return null;
            });
            ops.put("toMap", s -> s.toMap(i -> i, i -> i, Integer::sum));
            ops.put("groupTo", s -> s.groupTo(i -> i, java.util.stream.Collectors.counting()));
            ops.put("reduce", s -> s.reduce(0, Integer::sum));
            ops.put("reduceNoIdentity", s -> s.reduce(Integer::sum));
            ops.put("collect", s -> s.collect(IntList::new, IntList::add, IntList::addAll));
            ops.put("anyMatch", s -> s.anyMatch(i -> false));
            ops.put("allMatch", s -> s.allMatch(i -> true));
            ops.put("noneMatch", s -> s.noneMatch(i -> false));
            ops.put("findFirst", s -> s.findFirst(i -> false));
            ops.put("findAny", s -> s.findAny(i -> false));
            ops.put("findLast", s -> s.findLast(i -> false));
            ops.put("filter", s -> s.filter(i -> true).toArray());
            ops.put("map", s -> s.map(i -> i).toArray());
            ops.put("flatMap", s -> s.flatMap(i -> IntStream.of(i)).toArray());
            ops.put("mapToObj", s -> s.mapToObj(i -> i).toList());
            ops.put("zipWith", s -> s.zipWith(IntStream.of(range(100)), (a, b) -> a).toArray());

            for (final int rejectAt : new int[] { 0, 1, THREADS - 1 }) {
                for (final Map.Entry<String, Function<IntStream, Object>> e : ops.entrySet()) {
                    final AtomicInteger submissions = new AtomicInteger();
                    final CountDownLatch rejected = new CountDownLatch(1);
                    final Executor rejecting = r -> {
                        if (submissions.getAndIncrement() == rejectAt) {
                            rejected.countDown();
                            throw new RejectedExecutionException("rejected#" + rejectAt);
                        }

                        // Keep the source nonempty until the chosen submission fails. Otherwise an accepted
                        // worker can finish the input first and legitimately avoid the later submissions.
                        pool.execute(() -> {
                            try {
                                rejected.await(5, TimeUnit.SECONDS);
                            } catch (final InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                            r.run();
                        });
                    };
                    final AtomicInteger closed = new AtomicInteger();
                    final IntStream s = IntStream.of(IntIterator.of(range(100))).onClose(closed::incrementAndGet).parallel(THREADS, rejecting);
                    final String msg = e.getKey() + " rejectAt=" + rejectAt;

                    final RejectedExecutionException ex = assertThrows(RejectedExecutionException.class, () -> e.getValue().apply(s), msg);
                    assertEquals("rejected#" + rejectAt, ex.getMessage(), msg);
                    assertEquals(1, closed.get(), msg);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    public void testInlineExecutorRunsEveryOperation() {
        final Executor inline = Runnable::run;
        final int n = 300;

        assertArrayEquals(range(n), sorted(IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).map(i -> i).toArray()));
        assertArrayEquals(range(n), sorted(IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).flatMap(IntStream::of).toArray()));
        assertEquals(n * (n - 1) / 2, IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).reduce(0, Integer::sum));
        assertEquals(7, IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).findFirst(i -> i % 10 == 7).get());
        assertEquals(297, IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).findLast(i -> i % 10 == 7).get());
        assertArrayEquals(range(n),
                sorted(IntStream.of(IntIterator.of(range(n))).parallel(THREADS, inline).zipWith(IntStream.of(range(n)), (a, b) -> a == b ? a : -1).toArray()));
    }

    @Test
    @Timeout(30)
    public void testSequentialViewIsCachedAndSharesTheLifecycle() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger viewClosed = new AtomicInteger();
        final IntStream parallel = IntStream.of(IntIterator.of(range(10))).onClose(closed::incrementAndGet).parallel(THREADS);
        final IntStream view = parallel.sequential();

        assertFalse(view.isParallel());
        assertSame(view, parallel.sequential());
        view.onClose(viewClosed::incrementAndGet);

        // Terminating the parallel stream closes the view and runs the view's own close handlers.
        assertEquals(45, parallel.reduce(0, Integer::sum));
        assertEquals(1, closed.get());
        assertEquals(1, viewClosed.get());
        assertThrows(IllegalStateException.class, view::count);
        assertThrows(IllegalStateException.class, parallel::sequential);

        // Terminating the view closes the parallel stream.
        final AtomicInteger closed2 = new AtomicInteger();
        final IntStream parallel2 = IntStream.of(IntIterator.of(range(10))).onClose(closed2::incrementAndGet).parallel(THREADS);
        assertArrayEquals(range(10), parallel2.sequential().toArray());
        assertEquals(1, closed2.get());
        assertThrows(IllegalStateException.class, parallel2::count);
    }

    @Test
    @Timeout(30)
    public void testFirstFailureIsRethrownAndStopsTheWorkers() {
        final Map<String, Function<IntStream, Object>> ops = new LinkedHashMap<>();
        final IllegalStateException failure = new IllegalStateException("boom");

        ops.put("filter", s -> s.filter(i -> {
            if (i == 500) {
                throw failure;
            }
            return true;
        }).sum());
        ops.put("takeWhile", s -> s.takeWhile(i -> {
            if (i == 500) {
                throw failure;
            }
            return true;
        }).sum());
        ops.put("dropWhile", s -> s.dropWhile(i -> {
            if (i == 500) {
                throw failure;
            }
            return true;
        }).sum());
        ops.put("map", s -> s.map(i -> {
            if (i == 500) {
                throw failure;
            }
            return i;
        }).sum());
        ops.put("flatMap", s -> s.flatMap(i -> {
            if (i == 500) {
                throw failure;
            }
            return IntStream.of(i);
        }).sum());
        ops.put("flatMapArray", s -> s.flatMapArray(i -> {
            if (i == 500) {
                throw failure;
            }
            return new int[] { i };
        }).sum());
        ops.put("forEach", s -> {
            s.forEach(i -> {
                if (i == 500) {
                    throw failure;
                }
            });
            return null;
        });
        ops.put("reduce", s -> s.reduce(0, (a, i) -> {
            if (i == 500) {
                throw failure;
            }
            return a;
        }));
        ops.put("findLast", s -> s.findLast(i -> {
            if (i == 500) {
                throw failure;
            }
            return false;
        }));

        for (final Map.Entry<String, Function<IntStream, Object>> e : ops.entrySet()) {
            // Practically endless: an operation whose workers did not stop after the failure would not return in time.
            final CountingSource source = new CountingSource(Integer.MAX_VALUE);
            final AtomicInteger closed = new AtomicInteger();
            final IntStream s = IntStream.of(source).onClose(closed::incrementAndGet).parallel(THREADS);

            assertSame(failure, assertThrows(IllegalStateException.class, () -> e.getValue().apply(s), e.getKey()), e.getKey());
            assertEquals(1, closed.get(), e.getKey());
        }
    }
}
