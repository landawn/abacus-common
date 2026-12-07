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
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G37: ParallelArrayCharStream / ParallelIteratorCharStream.
 */
public class DeepReview20261127G37Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    private static char[] range(final int size) {
        final char[] a = new char[size];

        for (int i = 0; i < size; i++) {
            a[i] = (char) i;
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

    private static ParallelArrayCharStream parallelArray(final char[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayCharStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    private static ParallelArrayCharStream parallelArray(final char[] a, final SplitStrategy strategy, final int threads) {
        return new ParallelArrayCharStream(a, 0, a.length, false, threads, strategy, null, false, null);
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

    /** Collects the expected and actual counts of every split strategy, so a failure reports all of them at once. */
    private static final class PerStrategy {
        private final StringBuilder expected = new StringBuilder();
        private final StringBuilder actual = new StringBuilder();

        void add(final SplitStrategy strategy, final int expectedCalls, final int actualCalls) {
            expected.append(strategy).append('=').append(expectedCalls).append(' ');
            actual.append(strategy).append('=').append(actualCalls).append(' ');
        }

        void verify() {
            assertEquals(expected.toString(), actual.toString());
        }
    }

    /** Minimal adapter so one helper drives primitive and object results. */
    private interface Iterator2 {
        boolean hasNext();

        Object next();

        static Iterator2 of(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
            if (s instanceof CharStream) {
                final CharIterator iter = ((CharStream) s).iterator();
                return of(iter::hasNext, iter::nextChar);
            } else if (s instanceof IntStream) {
                final IntIterator iter = ((IntStream) s).iterator();
                return of(iter::hasNext, iter::nextInt);
            }

            final java.util.Iterator<?> iter = ((Stream<?>) s).iterator();
            return of(iter::hasNext, iter::next);
        }

        static Iterator2 of(final BooleanSupplier hasNext, final Supplier<Object> next) {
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
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<CharStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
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
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.filter(v -> {
                if (v == 0) {
                    return true;
                }

                gate.park();
                return false;
            }), (char) 0);

            // One parked element per worker; r157 went on testing every remaining element after close().
            counts.add(strategy, THREADS, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == 0) {
                    return Arrays.asList('*');
                }

                gate.park();
                return Collections.<Character> emptyList();
            }), '*');

            counts.add(strategy, THREADS, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == 0) {
                    return new char[] { '*' };
                }

                gate.park();
                return new char[0];
            }), '*');

            counts.add(strategy, THREADS, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatmapToObjStopsWorkersOnClose() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == 0) {
                    return Arrays.asList("x");
                }

                gate.park();
                return Collections.<String> emptyList();
            }), "x");

            counts.add(strategy, THREADS, calls);
        }

        counts.verify();
    }

    /** Regression: the stream-returning flatMap already stopped on close() (its MappedStreamHolder); the new stop flag keeps that. */
    @Test
    public void testArrayFlatMapStillStopsWorkersOnClose() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int calls = callbacksAfterClose(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == 0) {
                    return CharStream.of('*');
                }

                gate.park();
                return CharStream.empty();
            }), '*');

            counts.add(strategy, THREADS, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayDropWhileStopsDroppingOnClose() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger calls = new AtomicInteger();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicReference<Boolean> hasNext = new AtomicReference<>();
            final ExecutorService pool = Executors.newFixedThreadPool(THREADS);

            try {
                // Every element matches, so the whole array is a prefix to drop; the worker dropping it holds the cursor
                // monitor, the other workers wait for it.
                final CharStream s = parallelArray(range(SIZE), strategy, pool).dropWhile(v -> {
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
            counts.add(strategy, 2, calls.get());
        }

        counts.verify();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers (array-backed): filter / flatmap / flatMapArray / flatmapToObj and
    // the stream-returning flatMap / flatMapToInt / flatMapToObj
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over 0..SIZE-1 with a callback that throws for the failing element once the other THREADS - 1
     * workers are parked in the gate. The siblings are released only after the failure reached the consumer, and the
     * stream is closed only after every worker has finished, so they can stop only because of the failure (never
     * because close() happened to win a race with them). Returns the number of parked-kind callbacks.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<CharStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
            throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final Gate gate = new Gate(THREADS - 1);
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = null;

        try {
            s = stage.apply(parallelArray(range(SIZE), strategy, pool), gate);
            final Iterator2 it = Iterator2.of(s);
            final IllegalStateException e = assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals("boom", e.getMessage());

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
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            }));

            // The element each sibling had in flight; r157 tested all their remaining elements after the failure.
            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<Character> emptyList();
            }));

            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMapArray(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return null;
            }));

            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatmapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatmapToObj(v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return Collections.<String> emptyList();
            }));

            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    /** {@code empty} is the mapped stream of every non-failing element (an empty stream, so the worker never publishes). */
    private static void assertFlatMapFailureStopsSiblings(final BiFunction<CharStream, Function<Character, Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> flatMap,
            final Supplier<Object> empty) throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> flatMap.apply(s, v -> {
                if (v == failing) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return empty.get();
            }));

            // The element each sibling had in flight; r157 went on mapping all their remaining elements to empty streams.
            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    @Test
    public void testArrayFlatMapFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMap(v -> (CharStream) m.apply(v)), CharStream::empty);
    }

    @Test
    public void testArrayFlatMapToIntFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.flatMapToInt(v -> (IntStream) m.apply(v)), IntStream::empty);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testArrayFlatMapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        assertFlatMapFailureStopsSiblings((s, m) -> s.<String> flatMapToObj(v -> (Stream<String>) m.apply(v)), Stream::empty);
    }

    /** A failure while iterating a mapped stream (not in the mapper) also stops the siblings. */
    @Test
    public void testArrayFlatMapMappedStreamFailureStopsSiblingWorkers() throws InterruptedException {
        final PerStrategy counts = new PerStrategy();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final int failing = failingElement(strategy);
            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == failing) {
                    return CharStream.of('a').map(x -> {
                        failAfterSiblingsParked(gate);
                        return x;
                    });
                }

                gate.park();
                return CharStream.empty();
            }));

            counts.add(strategy, THREADS - 1, calls);
        }

        counts.verify();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    private static char[] sorted(final char[] a) {
        Arrays.sort(a);
        return a;
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final char[] a = range(1000);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                final String ctx = strategy + "/" + threads;

                assertArrayEquals(CharStream.of(a).filter(v -> v % 3 == 0).toArray(),
                        sorted(parallelArray(a, strategy, threads).filter(v -> v % 3 == 0).toArray()), ctx);

                assertArrayEquals(CharStream.of(a).dropWhile(v -> v < 600).toArray(),
                        sorted(parallelArray(a, strategy, threads).dropWhile(v -> v < 600).toArray()), ctx);

                assertArrayEquals(CharStream.of(a).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Character> emptyList()).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Character> emptyList())
                                .toArray()),
                        ctx);

                assertArrayEquals(CharStream.of(a).flatMapArray(v -> v % 5 == 0 ? new char[] { v, (char) (v + 1) } : null).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatMapArray(v -> v % 5 == 0 ? new char[] { v, (char) (v + 1) } : null).toArray()), ctx);

                assertArrayEquals(CharStream.of(a).flatMap(v -> v % 3 == 0 ? CharStream.of(v, (char) (v + 1)) : null).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatMap(v -> v % 3 == 0 ? CharStream.of(v, (char) (v + 1)) : null).toArray()), ctx);

                assertArrayEquals(CharStream.of(a).flatMapToInt(v -> v % 4 == 0 ? IntStream.of(v, -v) : IntStream.empty()).sorted().toArray(),
                        sorted(parallelArray(a, strategy, threads).flatMapToInt(v -> v % 4 == 0 ? IntStream.of(v, -v) : IntStream.empty()).toArray()), ctx);

                final List<String> expectedObj = CharStream.of(a).flatMapToObj(v -> v % 6 == 0 ? Stream.of("s" + (int) v) : null).sorted().toList();
                final List<String> actualObj = new ArrayList<>(
                        parallelArray(a, strategy, threads).flatMapToObj(v -> v % 6 == 0 ? Stream.of("s" + (int) v) : null).toList());
                Collections.sort(actualObj);
                assertEquals(expectedObj, actualObj, ctx);

                final List<String> expected = CharStream.of(a)
                        .flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + (int) v, "b" + (int) v) : null)
                        .sorted()
                        .toList();
                final List<String> actual = new ArrayList<>(
                        parallelArray(a, strategy, threads).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + (int) v, "b" + (int) v) : null).toList());
                Collections.sort(actual);
                assertEquals(expected, actual, ctx);
            }
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger closed = new AtomicInteger();
            final char[] a = range(100);

            // dropWhile first: on the array source it drops exactly the leading run 0..19 (a parallel dropWhile after an
            // unordered stage would not).
            try (CharStream s = parallelArray(a, strategy, THREADS).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new char[] { v })) {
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

            assertEquals(90,
                    parallelArray(a, strategy, THREADS).onClose(closed3::incrementAndGet)
                            .flatMap(v -> v < 10 ? null : CharStream.of(v))
                            .flatMapToInt(v -> IntStream.of(v))
                            .count());

            assertEquals(1, closed3.get(), strategy.toString());

            final AtomicInteger closed4 = new AtomicInteger();

            assertEquals(90, parallelArray(a, strategy, THREADS).onClose(closed4::incrementAndGet).flatMapToObj(v -> v < 10 ? null : Stream.of(v)).count());

            assertEquals(1, closed4.get(), strategy.toString());
        }
    }

    /** The constructor's negative-thread-count path (its redundant second closeAfterFailure was removed) still closes once. */
    @Test
    public void testNegativeThreadCountClosesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();
        final Runnable onClose = closed::incrementAndGet;
        handlers.add(StreamBase.LocalRunnable.wrap(onClose));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelArrayCharStream(new char[] { 'a', 'b' }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }
}
