package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.IntPredicate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G22: ParallelArrayIntStream / ParallelIteratorIntStream.
 */
public class DeepReview20261127G22Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    private static int[] range(final int size) {
        final int[] a = new int[size];

        for (int i = 0; i < size; i++) {
            a[i] = i;
        }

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

    private static void shutdownAndWait(final ExecutorService pool) throws InterruptedException {
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "workers did not finish");
    }

    private static ParallelArrayIntStream parallelArray(final int[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayIntStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    /**
     * Counts the callbacks of the "other" elements and parks each of them until {@link #release} opens, after
     * signalling {@link #parked}: the test closes the stream (or lets a failure happen) only once every worker is parked
     * in a callback, so what the workers do afterwards does not depend on thread scheduling.
     */
    private static final class Gate {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch parked;
        final CountDownLatch release = new CountDownLatch(1);

        Gate(final int parties) {
            parked = new CountDownLatch(parties);
        }

        void park() {
            calls.incrementAndGet();
            parked.countDown();
            await(release);
        }
    }

    /** The iterator of any stream as a boxed {@code java.util.Iterator} (the primitive iterators implement it). */
    private static Iterator<?> iteratorOf(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        return (Iterator<?>) s.iterator();
    }

    /** A stream-returning flatMap stage whose mapper returns one value when {@code produceOne} accepts the element, else empty. */
    private interface FlatMapStage {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> apply(IntStream s, IntPredicate produceOne);
    }

    /** The 8 stream-returning flatMap stages (name, stage, the one value it produces). */
    private static final Object[][] FLAT_MAP_STAGES = { //
            { "flatMap", (FlatMapStage) (s, p) -> s.flatMap(v -> p.test(v) ? IntStream.of(42) : IntStream.empty()), 42 },
            { "flatMapToChar", (FlatMapStage) (s, p) -> s.flatMapToChar(v -> p.test(v) ? CharStream.of('x') : CharStream.empty()), 'x' },
            { "flatMapToByte", (FlatMapStage) (s, p) -> s.flatMapToByte(v -> p.test(v) ? ByteStream.of((byte) 7) : ByteStream.empty()), (byte) 7 },
            { "flatMapToShort", (FlatMapStage) (s, p) -> s.flatMapToShort(v -> p.test(v) ? ShortStream.of((short) 7) : ShortStream.empty()), (short) 7 },
            { "flatMapToLong", (FlatMapStage) (s, p) -> s.flatMapToLong(v -> p.test(v) ? LongStream.of(7L) : LongStream.empty()), 7L },
            { "flatMapToFloat", (FlatMapStage) (s, p) -> s.flatMapToFloat(v -> p.test(v) ? FloatStream.of(7f) : FloatStream.empty()), 7f },
            { "flatMapToDouble", (FlatMapStage) (s, p) -> s.flatMapToDouble(v -> p.test(v) ? DoubleStream.of(7d) : DoubleStream.empty()), 7d },
            { "flatMapToObj", (FlatMapStage) (s, p) -> s.flatMapToObj(v -> p.test(v) ? Stream.of("x") : Stream.<String> empty()), "x" } };

    // ---------------------------------------------------------------------------------------------------------------
    // close() stops the workers of filter / flatmap / flatMapArray / flatmapToObj / dropWhile (array-backed)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1: element 0 produces {@code expectedFirst}, every other callback parks in the
     * gate. The test takes the first output, waits until all workers are parked, closes the stream and only then
     * releases them. Returns the number of parked-kind callbacks once every worker has finished.
     */
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<IntStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
            final Object expectedFirst) throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        // The worker that produced element 0 comes back for another element, so all THREADS workers park.
        final Gate gate = new Gate(THREADS);

        try {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);
            final Iterator<?> it = iteratorOf(s);

            assertTrue(it.hasNext());
            assertEquals(expectedFirst, it.next());

            await(gate.parked);
            s.close();
        } finally {
            gate.release.countDown();
            shutdownAndWait(pool);
        }

        return gate.calls.get();
    }

    @Test
    public void testArrayFilterStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.filter(v -> {
                if (v == 0) {
                    return true;
                }

                gate.park();
                return false;
            }), 0);

            // One parked element per worker; r156 went on testing every remaining element after close().
            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == 0) {
                    return Arrays.asList(42);
                }

                gate.park();
                return Collections.<Integer> emptyList();
            }), 42);

            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == 0) {
                    return new int[] { 42 };
                }

                gate.park();
                return new int[0];
            }), 42);

            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapToObjStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == 0) {
                    return Arrays.asList("x");
                }

                gate.park();
                return Collections.<String> emptyList();
            }), "x");

            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayDropWhileStopsDroppingOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger calls = new AtomicInteger();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicReference<Boolean> hasNext = new AtomicReference<>();
            final ExecutorService pool = Executors.newFixedThreadPool(THREADS);

            try {
                // Every element matches, so the whole array is a prefix to drop; the worker dropping it holds the cursor
                // monitor, the other workers wait for it.
                final IntStream s = parallelArray(range(SIZE), strategy, pool).dropWhile(v -> {
                    calls.incrementAndGet();

                    if (v == 1) {
                        entered.countDown();
                        await(release);
                    }

                    return true;
                });

                final Thread consumer = new Thread(() -> hasNext.set(s.iterator().hasNext()));
                consumer.start();

                await(entered);
                s.close();
                release.countDown();

                consumer.join(10_000);
                assertFalse(consumer.isAlive());
                assertEquals(Boolean.FALSE, hasNext.get());
            } finally {
                release.countDown();
                shutdownAndWait(pool);
            }

            // Elements 0 and 1; r156 kept dropping (calling the predicate on) all SIZE elements after close().
            assertEquals(2, calls.get(), strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers of filter / flatmap / flatMapArray / flatmapToObj (array-backed)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1 with a callback that throws for {@code failing} once the other THREADS - 1
     * workers are parked in the gate. Returns the number of parked-kind callbacks once every worker has finished.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<IntStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
            throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final Gate gate = new Gate(THREADS - 1);
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = null;

        try {
            s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);
            final Iterator<?> it = iteratorOf(s);
            final IllegalStateException e = assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals("boom", e.getMessage());
            // Release the siblings only now, and let them finish BEFORE the stream is closed: they must stop because of the
            // failure (close() alone already stops the workers of the stream-returning flatMap family).
            gate.release.countDown();
            shutdownAndWait(pool);
        } finally {
            gate.release.countDown();

            if (s != null) {
                s.close();
            }

            shutdownAndWait(pool);
        }

        return gate.calls.get();
    }

    /** The first element of the last slice with ARRAY (its worker is submitted last); the first claimed with ITERATOR. */
    private static int failingElement(final SplitStrategy strategy) {
        return strategy == SplitStrategy.ARRAY ? SIZE / THREADS * (THREADS - 1) : 0;
    }

    private static void failAfterSiblingsParked(final Gate gate) {
        await(gate.parked);
        throw new IllegalStateException("boom");
    }

    @Test
    public void testArrayFilterFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            }));

            // The element each sibling had in flight; r156 tested all their remaining elements after the failure.
            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<Integer> emptyList();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return null;
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<String> emptyList();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // the stream-returning flatMap family (flatMap, flatMapTo<Primitive>, flatMapToObj; array-backed): a failure stops the
    // sibling workers (follow-up, as G25), and close() still stops them
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testArrayFlatMapFamilyMapperFailureStopsSiblingWorkers() throws InterruptedException {
        for (final Object[] stage : FLAT_MAP_STAGES) {
            for (final SplitStrategy strategy : SplitStrategy.values()) {
                final int failing = failingElement(strategy);
                final int calls = callbacksAfterFailure(strategy, (s, gate) -> ((FlatMapStage) stage[1]).apply(s, v -> {
                    if (v == failing) {
                        failAfterSiblingsParked(gate);
                    }

                    gate.park();
                    return false;
                }));

                // The element each sibling had in flight; r156 mapped all their remaining elements after the failure.
                assertEquals(THREADS - 1, calls, stage[0] + "/" + strategy);
            }
        }
    }

    @Test
    public void testArrayFlatMapMappedStreamFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);

            // The mapped stream fails while its element is read (nextInt() of the worker), not in the mapper.
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    return IntStream.of(v).map(x -> {
                        failAfterSiblingsParked(gate);
                        return x;
                    });
                }

                gate.park();
                return IntStream.empty();
            }));

            assertEquals(THREADS - 1, calls, "flatMap/" + strategy);

            final int objCalls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == failing) {
                    return Stream.of(v).map(x -> {
                        failAfterSiblingsParked(gate);
                        return "x";
                    });
                }

                gate.park();
                return Stream.<String> empty();
            }));

            assertEquals(THREADS - 1, objCalls, "flatMapToObj/" + strategy);
        }
    }

    @Test
    public void testArrayFlatMapFamilyStillStopsWorkersOnClose() throws InterruptedException {
        for (final Object[] stage : FLAT_MAP_STAGES) {
            for (final SplitStrategy strategy : SplitStrategy.values()) {
                final int calls = callbacksAfterClose(strategy, (s, gate) -> ((FlatMapStage) stage[1]).apply(s, v -> {
                    if (v == 0) {
                        return true;
                    }

                    gate.park();
                    return false;
                }), stage[2]);

                assertEquals(THREADS, calls, stage[0] + "/" + strategy);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final int[] a = range(1000);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                final String ctx = strategy + "/" + threads;

                assertArrayEquals(IntStream.of(a).filter(v -> v % 3 == 0).toArray(),
                        sorted(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null).filter(v -> v % 3 == 0).toArray()), ctx);

                assertArrayEquals(IntStream.of(a).dropWhile(v -> v < 600).toArray(),
                        sorted(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null).dropWhile(v -> v < 600).toArray()), ctx);

                assertArrayEquals(IntStream.of(a).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Integer> emptyList()).sorted().toArray(),
                        sorted(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null)
                                .flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Integer> emptyList())
                                .toArray()),
                        ctx);

                assertArrayEquals(IntStream.of(a).flatMapArray(v -> v % 5 == 0 ? new int[] { v, -v } : null).sorted().toArray(),
                        sorted(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null)
                                .flatMapArray(v -> v % 5 == 0 ? new int[] { v, -v } : null)
                                .toArray()),
                        ctx);

                assertArrayEquals(IntStream.of(a).flatMap(v -> v % 4 == 0 ? IntStream.of(v, v + 1) : null).sorted().toArray(),
                        sorted(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null)
                                .flatMap(v -> v % 4 == 0 ? IntStream.of(v, v + 1) : null)
                                .toArray()),
                        ctx);

                final long[] expectedLongs = IntStream.of(a).flatMapToLong(v -> v % 6 == 0 ? LongStream.of(v, -v) : LongStream.empty()).sorted().toArray();
                final long[] actualLongs = new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null)
                        .flatMapToLong(v -> v % 6 == 0 ? LongStream.of(v, -v) : LongStream.empty())
                        .toArray();
                Arrays.sort(actualLongs);
                assertArrayEquals(expectedLongs, actualLongs, ctx);

                final List<String> expected = IntStream.of(a).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).sorted().toList();
                final List<String> actual = new ArrayList<>(new ParallelArrayIntStream(a, 0, a.length, false, threads, strategy, null, false, null)
                        .flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null)
                        .toList());
                Collections.sort(actual);
                assertEquals(expected, actual, ctx);
            }
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger closed = new AtomicInteger();
            final int[] a = range(100);

            // dropWhile first: on the array source it drops exactly the leading run 0..19 (a parallel dropWhile after an
            // unordered stage would not).
            try (IntStream s = new ParallelArrayIntStream(a, 0, a.length, false, THREADS, strategy, null, false, null).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new int[] { v })) {
                assertEquals(69, s.count());
            }

            assertEquals(1, closed.get(), strategy.toString());

            final AtomicInteger closed2 = new AtomicInteger();

            assertEquals(90,
                    new ParallelArrayIntStream(a, 0, a.length, false, THREADS, strategy, null, false, null).onClose(closed2::incrementAndGet)
                            .flatmap(v -> v < 10 ? null : Arrays.asList(v))
                            .flatmapToObj(v -> Arrays.asList(v))
                            .count());

            assertEquals(1, closed2.get(), strategy.toString());
        }
    }

    @Test
    public void testNegativeThreadCountClosesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();
        final Runnable onClose = closed::incrementAndGet;
        handlers.add(StreamBase.LocalRunnable.wrap(onClose));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelArrayIntStream(new int[] { 1, 2 }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }
}
