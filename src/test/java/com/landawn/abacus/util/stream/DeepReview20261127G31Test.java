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

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G31: ParallelArrayFloatStream / ParallelIteratorFloatStream.
 */
public class DeepReview20261127G31Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    private static float[] range(final int size) {
        final float[] a = new float[size];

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

    private static ParallelArrayFloatStream parallelArray(final float[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayFloatStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    private static ParallelArrayFloatStream parallelArray(final float[] a, final int fromIndex, final int toIndex, final int threads,
            final SplitStrategy strategy) {
        return new ParallelArrayFloatStream(a, fromIndex, toIndex, false, threads, strategy, null, false, null);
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
            if (s instanceof FloatStream) {
                final FloatIterator iter = ((FloatStream) s).iterator();
                return of(iter::hasNext, iter::nextFloat);
            } else if (s instanceof IntStream) {
                final IntIterator iter = ((IntStream) s).iterator();
                return of(iter::hasNext, iter::nextInt);
            } else if (s instanceof LongStream) {
                final LongIterator iter = ((LongStream) s).iterator();
                return of(iter::hasNext, iter::nextLong);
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
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<FloatStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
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
            }), 0f);

            // One parked element per worker; the base went on testing every remaining element after close().
            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == 0) {
                    return Arrays.asList(42f);
                }

                gate.park();
                return Collections.<Float> emptyList();
            }), 42f);

            assertEquals(THREADS, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == 0) {
                    return new float[] { 42f };
                }

                gate.park();
                return new float[0];
            }), 42f);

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

    /** Already stopped on close() before this review (through the mapped-stream holder); kept as a regression check. */
    @Test
    public void testArrayFlatMapStreamVariantsStopWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == 0) {
                    return FloatStream.of(42f);
                }

                gate.park();
                return FloatStream.empty();
            }), 42f), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToInt(v -> {
                if (v == 0) {
                    return IntStream.of(42);
                }

                gate.park();
                return IntStream.empty();
            }), 42), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToLong(v -> {
                if (v == 0) {
                    return LongStream.of(42L);
                }

                gate.park();
                return LongStream.empty();
            }), 42L), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToDouble(v -> {
                if (v == 0) {
                    return DoubleStream.of(42d);
                }

                gate.park();
                return DoubleStream.empty();
            }), 42d), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == 0) {
                    return Stream.of("x");
                }

                gate.park();
                return Stream.<String> empty();
            }), "x"), strategy.toString());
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
                final FloatStream s = parallelArray(range(SIZE), strategy, pool).dropWhile(v -> {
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

            // Elements 0 and 1; the base kept dropping (calling the predicate on) all SIZE elements after close().
            assertEquals(2, calls.get(), strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers (array-backed)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1 with a callback that throws for the failing element once the other THREADS - 1
     * workers are parked in the gate. The siblings are released, and allowed to finish, before the stream is closed, so
     * only the stage's own stop flag can stop them. Returns the number of parked-kind callbacks.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<FloatStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
            throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final Gate gate = new Gate(THREADS - 1);
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);

        try {
            final Iterator2 it = Iterator2.of(s);
            final IllegalStateException e = assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals("boom", e.getMessage());

            gate.release.countDown();
            shutdownAndWait(pool);
        } finally {
            gate.release.countDown();
            s.close();
            shutdownAndWait(pool);
        }

        return gate.calls.get();
    }

    /** The first element of the last slice with ARRAY (its worker is submitted last); the first claimed with ITERATOR. */
    private static float failingElement(final SplitStrategy strategy) {
        return strategy == SplitStrategy.ARRAY ? SIZE / THREADS * (THREADS - 1) : 0;
    }

    private static void failAfterSiblingsParked(final Gate gate) {
        await(gate.parked);
        throw new IllegalStateException("boom");
    }

    @Test
    public void testArrayFilterFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            }));

            // The element each sibling had in flight; the base tested all their remaining elements after the failure.
            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<Float> emptyList();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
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
            final float failing = failingElement(strategy);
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

    @Test
    public void testArrayFlatMapFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return FloatStream.empty();
            }));

            // The base stopped the flatMap workers only on close(), so the siblings mapped all their remaining elements.
            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    @Test
    public void testArrayFlatMapToPrimitiveFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);

            assertEquals(THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToInt(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return null;
            })), "flatMapToInt " + strategy);

            assertEquals(THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToLong(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return LongStream.empty();
            })), "flatMapToLong " + strategy);

            assertEquals(THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToDouble(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return DoubleStream.empty();
            })), "flatMapToDouble " + strategy);
        }
    }

    @Test
    public void testArrayFlatMapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Stream.<String> empty();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    /** A failing mapped stream (not the mapper) stops the sibling workers of flatMap as well. */
    @Test
    public void testArrayFlatMapMappedStreamFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final AtomicInteger mappedClosed = new AtomicInteger();
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    return FloatStream.of(1f).map(x -> {
                        failAfterSiblingsParked(gate);
                        return x;
                    }).onClose(mappedClosed::incrementAndGet);
                }

                gate.park();
                return FloatStream.empty();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
            // The failing mapped stream is closed as soon as its iteration fails.
            assertEquals(1, mappedClosed.get(), strategy.toString());
        }
    }

    /** A failing close of an exhausted mapped stream stops the sibling workers of flatMapToObj as well. */
    @Test
    public void testArrayFlatMapToObjMappedStreamCloseFailureStopsSiblingWorkers() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == failing) {
                    return Stream.<String> empty().onClose(() -> failAfterSiblingsParked(gate));
                }

                gate.park();
                return Stream.<String> empty();
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    private static float[] sorted(final float[] a) {
        Arrays.sort(a);
        return a;
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }

    private static long[] sorted(final long[] a) {
        Arrays.sort(a);
        return a;
    }

    private static double[] sorted(final double[] a) {
        Arrays.sort(a);
        return a;
    }

    private static <T extends Comparable<? super T>> List<T> sorted(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final float[] a = range(1000);
        // A sub-range too, so that the slices do not start at index 0.
        final int[][] ranges = { { 0, a.length }, { 3, a.length - 2 }, { 10, 11 }, { 10, 12 } };

        for (final int[] r : ranges) {
            final float[] expectedSource = Arrays.copyOfRange(a, r[0], r[1]);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                    final String ctx = Arrays.toString(r) + "/" + strategy + "/" + threads;

                    assertArrayEquals(FloatStream.of(expectedSource).filter(v -> v % 3 == 0).toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).filter(v -> v % 3 == 0).toArray()), ctx);

                    assertArrayEquals(FloatStream.of(expectedSource).dropWhile(v -> v < r[0] + 600).toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).dropWhile(v -> v < r[0] + 600).toArray()), ctx);

                    assertArrayEquals(
                            FloatStream.of(expectedSource)
                                    .flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Float> emptyList())
                                    .sorted()
                                    .toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy)
                                    .flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Float> emptyList())
                                    .toArray()),
                            ctx);

                    assertArrayEquals(FloatStream.of(expectedSource).flatMapArray(v -> v % 5 == 0 ? new float[] { v, -v } : null).sorted().toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).flatMapArray(v -> v % 5 == 0 ? new float[] { v, -v } : null).toArray()),
                            ctx);

                    assertEquals(sorted(FloatStream.of(expectedSource).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList()), sorted(
                            parallelArray(a, r[0], r[1], threads, strategy).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList()),
                            ctx);

                    assertArrayEquals(FloatStream.of(expectedSource).flatMap(v -> v % 4 == 0 ? FloatStream.of(v, v + 0.5f) : null).sorted().toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).flatMap(v -> v % 4 == 0 ? FloatStream.of(v, v + 0.5f) : null).toArray()),
                            ctx);

                    assertArrayEquals(
                            FloatStream.of(expectedSource)
                                    .flatMapToInt(v -> v % 4 == 0 ? IntStream.of((int) v, -(int) v) : IntStream.empty())
                                    .sorted()
                                    .toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy)
                                    .flatMapToInt(v -> v % 4 == 0 ? IntStream.of((int) v, -(int) v) : IntStream.empty())
                                    .toArray()),
                            ctx);

                    assertArrayEquals(FloatStream.of(expectedSource).flatMapToLong(v -> v % 3 == 0 ? LongStream.of((long) v) : null).sorted().toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).flatMapToLong(v -> v % 3 == 0 ? LongStream.of((long) v) : null).toArray()),
                            ctx);

                    assertArrayEquals(FloatStream.of(expectedSource).flatMapToDouble(v -> DoubleStream.of(v, v / 2)).sorted().toArray(),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).flatMapToDouble(v -> DoubleStream.of(v, v / 2)).toArray()), ctx);

                    assertEquals(sorted(FloatStream.of(expectedSource).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v) : null).toList()),
                            sorted(parallelArray(a, r[0], r[1], threads, strategy).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v) : null).toList()), ctx);
                }
            }
        }
    }

    @Test
    public void testArrayFilterKeepsNaNAndSignedZeroBits() {
        final float[] a = { Float.NaN, -0.0f, 0.0f, Float.MIN_VALUE, -Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.intBitsToFloat(0x7fc00001) };

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float[] result = parallelArray(a, 0, a.length, THREADS, strategy).filter(v -> true).toArray();
            final int[] expectedBits = new int[a.length];
            final int[] actualBits = new int[result.length];

            for (int i = 0; i < a.length; i++) {
                expectedBits[i] = Float.floatToRawIntBits(a[i]);
            }

            for (int i = 0; i < result.length; i++) {
                actualBits[i] = Float.floatToRawIntBits(result[i]);
            }

            assertArrayEquals(sorted(expectedBits), sorted(actualBits), strategy.toString());
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final float[] a = range(100);
            final AtomicInteger closed = new AtomicInteger();

            // dropWhile first: on the array source it drops exactly the leading run 0..19 (a parallel dropWhile after an
            // unordered stage would not).
            try (FloatStream s = parallelArray(a, 0, a.length, THREADS, strategy).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new float[] { v })) {
                assertEquals(69, s.count());
            }

            assertEquals(1, closed.get(), strategy.toString());

            final AtomicInteger closed2 = new AtomicInteger();

            assertEquals(90,
                    parallelArray(a, 0, a.length, THREADS, strategy).onClose(closed2::incrementAndGet)
                            .flatmap(v -> v < 10 ? null : Arrays.asList(v))
                            .flatmapToObj(v -> Arrays.asList(v))
                            .count());

            assertEquals(1, closed2.get(), strategy.toString());

            final AtomicInteger closed3 = new AtomicInteger();
            final AtomicInteger mappedClosed = new AtomicInteger();

            assertEquals(100,
                    parallelArray(a, 0, a.length, THREADS, strategy).onClose(closed3::incrementAndGet)
                            .flatMap(v -> FloatStream.of(v).onClose(mappedClosed::incrementAndGet))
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
                () -> new ParallelArrayFloatStream(new float[] { 1, 2 }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }
}
