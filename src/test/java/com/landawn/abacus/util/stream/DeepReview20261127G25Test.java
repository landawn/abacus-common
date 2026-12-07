package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G25: ParallelArrayLongStream / ParallelIteratorLongStream.
 */
public class DeepReview20261127G25Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    private static long[] range(final int size) {
        final long[] a = new long[size];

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

    private static ParallelArrayLongStream parallelArray(final long[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayLongStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    private static ParallelArrayLongStream parallelArray(final long[] a, final SplitStrategy strategy, final int threads) {
        return new ParallelArrayLongStream(a, 0, a.length, false, threads, strategy, null, false, null);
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

    /** Minimal adapter so one helper drives primitive and object results. */
    private interface Iterator2 {
        boolean hasNext();

        Object next();

        static Iterator2 of(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
            if (s instanceof LongStream) {
                final LongIterator iter = ((LongStream) s).iterator();
                return of(iter::hasNext, iter::nextLong);
            } else if (s instanceof IntStream) {
                final IntIterator iter = ((IntStream) s).iterator();
                return of(iter::hasNext, iter::nextInt);
            } else if (s instanceof FloatStream) {
                final FloatIterator iter = ((FloatStream) s).iterator();
                return of(iter::hasNext, iter::nextFloat);
            } else if (s instanceof DoubleStream) {
                final DoubleIterator iter = ((DoubleStream) s).iterator();
                return of(iter::hasNext, iter::nextDouble);
            }

            final java.util.Iterator<?> iter = ((Stream<?>) s).iterator();
            return of(iter::hasNext, iter::next);
        }

        static Iterator2 of(final java.util.function.BooleanSupplier hasNext, final java.util.function.Supplier<Object> next) {
            return new Iterator2() {
                @Override
                public boolean hasNext() {
                    return hasNext.getAsBoolean();
                }

                @Override
                public Object next() {
                    return next.get();
                }
            };
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() stops the workers of filter / flatmap / flatMapArray / flatmapToObj / dropWhile (array-backed)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1: element 0 produces {@code expectedFirst}, every other callback parks in the
     * gate. The test takes the first output, waits until all workers are parked, closes the stream and only then
     * releases them. Returns the number of parked-kind callbacks once every worker has finished.
     */
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<LongStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
            final Object expectedFirst) throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        // The worker that produced element 0 comes back for another element, so all THREADS workers park.
        final Gate gate = new Gate(THREADS);

        try {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);
            final Iterator2 it = Iterator2.of(s);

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
            }), 0L);

            // One parked element per worker; r157 went on testing every remaining element after close() (19,999 calls).
            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == 0) {
                    return Arrays.asList(42L);
                }

                gate.park();
                return Collections.<Long> emptyList();
            }), 42L);

            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == 0) {
                    return new long[] { 42L };
                }

                gate.park();
                return new long[0];
            }), 42L);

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

    /** Regression: the stream-returning flatMap already stopped on close() (its MappedStreamHolder); the new stop flag keeps that. */
    @Test
    public void testArrayFlatMapStillStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == 0) {
                    return LongStream.of(42L);
                }

                gate.park();
                return LongStream.empty();
            }), 42L);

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
                final LongStream s = parallelArray(range(SIZE), strategy, pool).dropWhile(v -> {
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

            // Elements 0 and 1; r157 kept dropping (calling the predicate on) all SIZE elements after close().
            assertEquals(2, calls.get(), strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers (array-backed): filter / flatmap / flatMapArray / flatmapToObj and the
    // stream-returning flatMap / flatMapToInt / flatMapToFloat / flatMapToDouble / flatMapToObj
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1 with a callback that throws for {@code failing} once the other THREADS - 1
     * workers are parked in the gate. The siblings are released only after the failure reached the consumer, and the
     * stream is closed only after every worker has finished on its own, so the count does not depend on how fast a
     * close() follows the release. Returns the number of parked-kind callbacks.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<LongStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
            throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final Gate gate = new Gate(THREADS - 1);
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = null;

        try {
            s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);
            final Iterator2 it = Iterator2.of(s);
            final IllegalStateException e = assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals("boom", e.getMessage());
        } finally {
            // Release the siblings only now: they must find the stop flag, not a running stream.
            gate.release.countDown();
            shutdownAndWait(pool);

            if (s != null) {
                s.close();
            }
        }

        return gate.calls.get();
    }

    /** The first element of the last slice with ARRAY (its worker is submitted last); the first claimed with ITERATOR. */
    private static long failingElement(final SplitStrategy strategy) {
        return strategy == SplitStrategy.ARRAY ? SIZE / THREADS * (THREADS - 1) : 0;
    }

    private static void failAfterSiblingsParked(final Gate gate) {
        await(gate.parked);
        throw new IllegalStateException("boom");
    }

    @Test
    public void testArrayFilterFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final long failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            }));

            // The element each sibling had in flight; r157 tested all their remaining elements after the failure.
            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final long failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<Long> emptyList();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final long failing = failingElement(strategy);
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
            final long failing = failingElement(strategy);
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

    /** {@code empty} is the mapped stream of every non-failing element (an empty stream, so the worker never publishes). */
    private static void assertFlatMapFailureStopsSiblings(final BiFunction<LongStream, Function<Long, Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> flatMap,
            final java.util.function.Supplier<Object> empty) throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final long failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> flatMap.apply(s, v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return empty.get();
            }));

            // The element each sibling had in flight; r157 went on mapping all their remaining elements to empty streams.
            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMap(v -> (LongStream) m.apply(v)), LongStream::empty);
    }

    @Test
    public void testArrayFlatMapToIntFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMapToInt(v -> (IntStream) m.apply(v)), IntStream::empty);
    }

    @Test
    public void testArrayFlatMapToFloatFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMapToFloat(v -> (FloatStream) m.apply(v)), FloatStream::empty);
    }

    @Test
    public void testArrayFlatMapToDoubleFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMapToDouble(v -> (DoubleStream) m.apply(v)), DoubleStream::empty);
    }

    @Test
    public void testArrayFlatMapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.<String> flatMapToObj(v -> (Stream<String>) m.apply(v)), Stream::empty);
    }

    /** A failure while iterating a mapped stream (not in the mapper) also stops the siblings. */
    @Test
    public void testArrayFlatMapMappedStreamFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final long failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    return LongStream.of(1L).map(x -> {
                        failAfterSiblingsParked(gate);
                        return x;
                    });
                }

                gate.park();
                return LongStream.empty();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    private static long[] sorted(final long[] a) {
        Arrays.sort(a);
        return a;
    }

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final long[] a = range(1000);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                final String ctx = strategy + "/" + threads;

                assertArrayEquals(LongStream.of(a).filter(v -> v % 3 == 0).toArray(),
                        sorted(parallelArray(a, strategy, threads).filter(v -> v % 3 == 0).toArray()), ctx);

                assertArrayEquals(LongStream.of(a).dropWhile(v -> v < 600).toArray(),
                        sorted(parallelArray(a, strategy, threads).dropWhile(v -> v < 600).toArray()), ctx);

                assertArrayEquals(LongStream.of(a).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Long> emptyList()).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Long> emptyList())
                                .toArray()),
                        ctx);

                assertArrayEquals(LongStream.of(a).flatMapArray(v -> v % 5 == 0 ? new long[] { v, -v } : null).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatMapArray(v -> v % 5 == 0 ? new long[] { v, -v } : null).toArray()), ctx);

                final List<String> expected = LongStream.of(a).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).sorted().toList();
                final List<String> actual = new ArrayList<>(
                        parallelArray(a, strategy, threads).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList());
                Collections.sort(actual);
                assertEquals(expected, actual, ctx);

                assertArrayEquals(
                        LongStream.of(a).flatMap(v -> v % 4 == 0 ? LongStream.of(v, v + 1) : v % 4 == 1 ? null : LongStream.empty()).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatMap(v -> v % 4 == 0 ? LongStream.of(v, v + 1) : v % 4 == 1 ? null : LongStream.empty())
                                .toArray()),
                        ctx);

                final int[] ints = parallelArray(a, strategy, threads).flatMapToInt(v -> v % 3 == 0 ? IntStream.of((int) v, (int) -v) : IntStream.empty())
                        .toArray();
                Arrays.sort(ints);
                assertArrayEquals(LongStream.of(a).flatMapToInt(v -> v % 3 == 0 ? IntStream.of((int) v, (int) -v) : IntStream.empty()).sorted().toArray(), ints,
                        ctx);

                final float[] floats = parallelArray(a, strategy, threads).flatMapToFloat(v -> v % 3 == 0 ? FloatStream.of(v, v + 0.5f) : null).toArray();
                Arrays.sort(floats);
                assertArrayEquals(LongStream.of(a).flatMapToFloat(v -> v % 3 == 0 ? FloatStream.of(v, v + 0.5f) : null).sorted().toArray(), floats, ctx);

                final double[] doubles = parallelArray(a, strategy, threads).flatMapToDouble(v -> v % 3 == 0 ? DoubleStream.of(v, v + 0.5) : null).toArray();
                Arrays.sort(doubles);
                assertArrayEquals(LongStream.of(a).flatMapToDouble(v -> v % 3 == 0 ? DoubleStream.of(v, v + 0.5) : null).sorted().toArray(), doubles, ctx);

                final List<String> objs = new ArrayList<>(
                        parallelArray(a, strategy, threads).flatMapToObj(v -> v % 9 == 0 ? Stream.of("p" + v, "q" + v) : Stream.<String> empty()).toList());
                Collections.sort(objs);
                assertEquals(LongStream.of(a).flatMapToObj(v -> v % 9 == 0 ? Stream.of("p" + v, "q" + v) : Stream.<String> empty()).sorted().toList(), objs,
                        ctx);
            }
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger closed = new AtomicInteger();
            final long[] a = range(100);

            // dropWhile first: on the array source it drops exactly the leading run 0..19 (a parallel dropWhile after an
            // unordered stage would not).
            try (LongStream s = parallelArray(a, strategy, THREADS).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new long[] { v })) {
                assertEquals(69, s.count());
            }

            assertEquals(1, closed.get(), strategy.toString());

            final AtomicInteger closed2 = new AtomicInteger();

            assertEquals(90,
                    parallelArray(a, strategy, THREADS).onClose(closed2::incrementAndGet)
                            .flatmap(v -> v < 10 ? null : Arrays.asList(v))
                            .flatmapToObj(v -> Arrays.asList(v))
                            .count());

            assertEquals(1, closed2.get(), strategy.toString());

            final AtomicInteger closed3 = new AtomicInteger();
            final AtomicInteger mappedClosed = new AtomicInteger();

            assertEquals(100,
                    parallelArray(a, strategy, THREADS).onClose(closed3::incrementAndGet)
                            .flatMap(v -> LongStream.of(v).onClose(mappedClosed::incrementAndGet))
                            .count());

            assertEquals(1, closed3.get(), strategy.toString());
            assertEquals(100, mappedClosed.get(), strategy.toString());
        }
    }

    @Test
    public void testNegativeThreadCountClosesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();
        final Runnable onClose = closed::incrementAndGet;
        handlers.add(StreamBase.LocalRunnable.wrap(onClose));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelArrayLongStream(new long[] { 1, 2 }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }
}
