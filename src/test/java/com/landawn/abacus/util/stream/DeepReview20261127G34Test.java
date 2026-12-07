package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G34: ParallelArrayShortStream / ParallelIteratorShortStream.
 */
public class DeepReview20261127G34Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    private static short[] range(final int size) {
        final short[] a = new short[size];

        for (int i = 0; i < size; i++) {
            a[i] = (short) i;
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

    private static ParallelArrayShortStream parallelArray(final short[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayShortStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    private static ParallelArrayShortStream parallelArray(final short[] a, final int threads, final SplitStrategy strategy) {
        return new ParallelArrayShortStream(a, 0, a.length, false, threads, strategy, null, false, null);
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

    /** Collects one count per split strategy and checks them together, so a failure reports every strategy. */
    private static final class Results {
        private final StringBuilder expected = new StringBuilder();
        private final StringBuilder actual = new StringBuilder();

        void add(final SplitStrategy strategy, final int expectedCount, final int actualCount) {
            expected.append(strategy).append('=').append(expectedCount).append(' ');
            actual.append(strategy).append('=').append(actualCount).append(' ');
        }

        void verify() {
            assertEquals(expected.toString(), actual.toString());
        }
    }

    /** Minimal adapter so one helper drives short, int and object results. */
    private interface Iterator2 {
        boolean hasNext();

        Object next();

        static Iterator2 of(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
            if (s instanceof ShortStream) {
                final ShortIterator iter = ((ShortStream) s).iterator();
                return new Iterator2() {
                    @Override
                    public boolean hasNext() {
                        return iter.hasNext();
                    }

                    @Override
                    public Object next() {
                        return iter.nextShort();
                    }
                };
            }

            if (s instanceof IntStream) {
                final IntIterator iter = ((IntStream) s).iterator();
                return new Iterator2() {
                    @Override
                    public boolean hasNext() {
                        return iter.hasNext();
                    }

                    @Override
                    public Object next() {
                        return iter.nextInt();
                    }
                };
            }

            final Iterator<?> iter = ((Stream<?>) s).iterator();
            return new Iterator2() {
                @Override
                public boolean hasNext() {
                    return iter.hasNext();
                }

                @Override
                public Object next() {
                    return iter.next();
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
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<ShortStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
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
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.filter(v -> {
                if (v == 0) {
                    return true;
                }

                gate.park();
                return false;
            }), (short) 0);

            // One parked element per worker; the base went on testing every remaining element after close().
            results.add(strategy, THREADS, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == 0) {
                    return Arrays.asList((short) 42);
                }

                gate.park();
                return Collections.<Short> emptyList();
            }), (short) 42);

            results.add(strategy, THREADS, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == 0) {
                    return new short[] { 42 };
                }

                gate.park();
                return new short[0];
            }), (short) 42);

            results.add(strategy, THREADS, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatmapToObjStopsWorkersOnClose() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == 0) {
                    return Arrays.asList("x");
                }

                gate.park();
                return Collections.<String> emptyList();
            }), "x");

            results.add(strategy, THREADS, calls);
        }

        results.verify();
    }

    /** Regression check: the stream-mapping flatMap variants already stopped on close(); they still do. */
    @Test
    public void testArrayFlatMapStreamVariantsStopWorkersOnClose() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            results.add(strategy, THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == 0) {
                    return ShortStream.of((short) 42);
                }

                gate.park();
                return ShortStream.empty();
            }), (short) 42));

            results.add(strategy, THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToInt(v -> {
                if (v == 0) {
                    return IntStream.of(42);
                }

                gate.park();
                return IntStream.empty();
            }), 42));

            results.add(strategy, THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == 0) {
                    return Stream.of("x");
                }

                gate.park();
                return Stream.<String> empty();
            }), "x"));
        }

        results.verify();
    }

    @Test
    public void testArrayDropWhileStopsDroppingOnClose() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger calls = new AtomicInteger();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicReference<Boolean> hasNext = new AtomicReference<>();
            final ExecutorService pool = Executors.newFixedThreadPool(THREADS);

            try {
                // Every element matches, so the whole array is a prefix to drop; the worker dropping it holds the cursor
                // monitor, the other workers wait for it.
                final ShortStream s = parallelArray(range(SIZE), strategy, pool).dropWhile(v -> {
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
            results.add(strategy, 2, calls.get());
        }

        results.verify();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers (array-backed): filter / flatmap / flatMapArray / flatmapToObj and
    // the stream-mapping flatMap / flatMapToInt / flatMapToObj
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1 with a callback that throws for {@link #failingElement} once the other
     * THREADS - 1 workers are parked in the gate. After the failure has reached the consumer the siblings are released
     * and every worker is waited for BEFORE the stream is closed, so only the failure itself can stop them. Returns the
     * number of parked-kind callbacks.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<ShortStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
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
            gate.release.countDown();
            shutdownAndWait(pool);

            if (s != null) {
                s.close();
            }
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
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            }));

            // The element each sibling had in flight; the base tested all their remaining elements after the failure.
            results.add(strategy, THREADS - 1, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<Short> emptyList();
            }));

            results.add(strategy, THREADS - 1, calls);
        }

        results.verify();
    }

    /** A collection whose iterator fails in next() once the siblings are parked. */
    private static <T> Collection<T> failingOnNext(final Gate gate) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public T next() {
                        failAfterSiblingsParked(gate);
                        return null;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }

    @Test
    public void testArrayFlatmapCollectionIteratorFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);

            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    return failingOnNext(gate);
                }

                gate.park();
                return Collections.<Short> emptyList();
            }));

            results.add(strategy, THREADS - 1, calls);

            final int objCalls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == failing) {
                    return failingOnNext(gate);
                }

                gate.park();
                return Collections.<String> emptyList();
            }));

            results.add(strategy, THREADS - 1, objCalls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return null;
            }));

            results.add(strategy, THREADS - 1, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatmapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<String> emptyList();
            }));

            results.add(strategy, THREADS - 1, calls);
        }

        results.verify();
    }

    @Test
    public void testArrayFlatMapMapperFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);

            // Before the fix the siblings stopped only on close(): released before the close, they mapped the rest of
            // their elements.
            results.add(strategy, THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return ShortStream.empty();
            })));

            results.add(strategy, THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToInt(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return IntStream.empty();
            })));

            results.add(strategy, THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Stream.<String> empty();
            })));
        }

        results.verify();
    }

    @Test
    public void testArrayFlatMapMappedStreamFailureStopsSiblingWorkers() throws InterruptedException {
        final Results results = new Results();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);

            // The mapped stream of the failing element fails while it is iterated (not the mapper itself).
            results.add(strategy, THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    return ShortStream.of((short) 1).map(x -> {
                        failAfterSiblingsParked(gate);
                        return x;
                    });
                }

                gate.park();
                return ShortStream.empty();
            })));

            // The exhausted mapped stream of the failing element fails in its close handler.
            results.add(strategy, THREADS - 1, callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == failing) {
                    return Stream.<String> empty().onClose(() -> failAfterSiblingsParked(gate));
                }

                gate.park();
                return Stream.<String> empty();
            })));
        }

        results.verify();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final short[] a = range(1000);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                final String ctx = strategy + "/" + threads;

                assertArrayEquals(ShortStream.of(a).filter(v -> v % 3 == 0).toArray(),
                        sorted(parallelArray(a, threads, strategy).filter(v -> v % 3 == 0).toArray()), ctx);

                assertArrayEquals(ShortStream.of(a).dropWhile(v -> v < 600).toArray(),
                        sorted(parallelArray(a, threads, strategy).dropWhile(v -> v < 600).toArray()), ctx);

                assertArrayEquals(ShortStream.of(a).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Short> emptyList()).sorted().toArray(),
                        sorted(parallelArray(a, threads, strategy).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Short> emptyList())
                                .toArray()),
                        ctx);

                assertArrayEquals(ShortStream.of(a).flatMapArray(v -> v % 5 == 0 ? new short[] { v, (short) -v } : null).sorted().toArray(),
                        sorted(parallelArray(a, threads, strategy).flatMapArray(v -> v % 5 == 0 ? new short[] { v, (short) -v } : null).toArray()), ctx);

                assertArrayEquals(ShortStream.of(a).flatMap(v -> v % 4 == 0 ? ShortStream.of(v, (short) (v + 1)) : null).sorted().toArray(),
                        sorted(parallelArray(a, threads, strategy).flatMap(v -> v % 4 == 0 ? ShortStream.of(v, (short) (v + 1)) : null).toArray()), ctx);

                final int[] expectedInts = ShortStream.of(a).flatMapToInt(v -> v % 6 == 0 ? IntStream.of(v, -v) : IntStream.empty()).sorted().toArray();
                final int[] actualInts = parallelArray(a, threads, strategy).flatMapToInt(v -> v % 6 == 0 ? IntStream.of(v, -v) : IntStream.empty()).toArray();
                Arrays.sort(actualInts);
                assertArrayEquals(expectedInts, actualInts, ctx);

                final List<String> expected = ShortStream.of(a).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).sorted().toList();
                final List<String> actual = new ArrayList<>(
                        parallelArray(a, threads, strategy).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList());
                Collections.sort(actual);
                assertEquals(expected, actual, ctx);

                final List<String> expectedObj = ShortStream.of(a).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v, "d" + v) : null).sorted().toList();
                final List<String> actualObj = new ArrayList<>(
                        parallelArray(a, threads, strategy).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v, "d" + v) : null).toList());
                Collections.sort(actualObj);
                assertEquals(expectedObj, actualObj, ctx);
            }
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger closed = new AtomicInteger();
            final short[] a = range(100);

            // dropWhile first: on the array source it drops exactly the leading run 0..19 (a parallel dropWhile after an
            // unordered stage would not).
            try (ShortStream s = parallelArray(a, THREADS, strategy).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new short[] { v })) {
                assertEquals(69, s.count());
            }

            assertEquals(1, closed.get(), strategy.toString());

            final AtomicInteger closed2 = new AtomicInteger();

            assertEquals(90,
                    parallelArray(a, THREADS, strategy).onClose(closed2::incrementAndGet)
                            .flatmap(v -> v < 10 ? null : Arrays.asList(v))
                            .flatmapToObj(v -> Arrays.asList(v))
                            .count());

            assertEquals(1, closed2.get(), strategy.toString());

            final AtomicInteger closed3 = new AtomicInteger();
            final AtomicInteger mappedClosed = new AtomicInteger();

            assertEquals(90,
                    parallelArray(a, THREADS, strategy).onClose(closed3::incrementAndGet)
                            .flatMap(v -> v < 10 ? null : ShortStream.of(v).onClose(mappedClosed::incrementAndGet))
                            .flatMapToInt(v -> IntStream.of(v))
                            .count());

            assertEquals(1, closed3.get(), strategy.toString());
            assertEquals(90, mappedClosed.get(), strategy.toString());
        }
    }

    @Test
    public void testNegativeThreadCountClosesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();
        final Runnable onClose = closed::incrementAndGet;
        handlers.add(StreamBase.LocalRunnable.wrap(onClose));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelArrayShortStream(new short[] { 1, 2 }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }

    private static short[] sorted(final short[] a) {
        Arrays.sort(a);
        return a;
    }
}
