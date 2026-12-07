package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-27, group G40: ParallelArrayByteStream / ParallelIteratorByteStream.
 *
 * <p>The array-backed parallel byte stream had no stop flag in filter, flatmap, flatMapArray and flatmapToObj (neither for
 * close() nor for a sibling's failure), none for close() in dropWhile, and its stream-mapper flatMap family stopped a worker
 * after a sibling's failure only at the worker's next non-empty mapped stream. The tests park every worker in a callback
 * (a latch), then close the stream or let one worker fail, release the workers, wait for them, and count the callbacks: the
 * counts are exact and do not depend on thread scheduling.
 */
public class DeepReview20261127G40Test extends TestBase {

    private static final int THREADS = 4;
    private static final int SIZE = 20_000;

    /** Element marking the one source position a test treats specially (bytes repeat, so the rest of the array is ONE). */
    private static final byte MARK = 2;
    private static final byte ONE = 1;

    private static byte[] ones(final int size) {
        final byte[] a = new byte[size];
        Arrays.fill(a, ONE);
        return a;
    }

    private static byte[] cycle(final int size) {
        final byte[] a = new byte[size];

        for (int i = 0; i < size; i++) {
            a[i] = (byte) i;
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

    private interface StrategyRun {
        int run(SplitStrategy strategy) throws InterruptedException;
    }

    /** Runs every split strategy before asserting, so a failure reports the counts of all of them. */
    private static void assertPerStrategy(final int expected, final StrategyRun run) throws InterruptedException {
        final StringBuilder expectedCounts = new StringBuilder();
        final StringBuilder actualCounts = new StringBuilder();

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            expectedCounts.append(strategy).append('=').append(expected).append(' ');
            actualCounts.append(strategy).append('=').append(run.run(strategy)).append(' ');
        }

        assertEquals(expectedCounts.toString(), actualCounts.toString());
    }

    private static void shutdownAndWait(final ExecutorService pool) throws InterruptedException {
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "workers did not finish");
    }

    private static ParallelArrayByteStream parallelArray(final byte[] a, final SplitStrategy strategy, final ExecutorService pool) {
        return new ParallelArrayByteStream(a, 0, a.length, false, THREADS, strategy, new AsyncExecutor(pool), false, null);
    }

    private static ParallelArrayByteStream parallelArray(final byte[] a, final int threads, final SplitStrategy strategy) {
        return new ParallelArrayByteStream(a, 0, a.length, false, threads, strategy, null, false, null);
    }

    /**
     * Counts the callbacks of the "other" elements and parks each of them until {@link #release} opens, after signalling
     * {@link #parked}.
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

    /** Minimal adapter so one helper drives byte, int and object results. */
    private interface Iterator2 {
        boolean hasNext();

        Object next();

        static Iterator2 of(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
            if (s instanceof ByteStream) {
                final ByteIterator iter = ((ByteStream) s).iterator();
                return new Iterator2() {
                    @Override
                    public boolean hasNext() {
                        return iter.hasNext();
                    }

                    @Override
                    public Object next() {
                        return iter.nextByte();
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
     * Runs {@code stage} over a source whose element 0 is {@code 0} and every other element is {@link #ONE}: element 0
     * produces {@code expectedFirst}, every other callback parks in the gate. The test takes the first output, waits until
     * all workers are parked, closes the stream and only then releases them. Returns the number of parked-kind callbacks
     * once every worker has finished.
     */
    private static int callbacksAfterClose(final SplitStrategy strategy, final BiFunction<ByteStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage,
            final Object expectedFirst) throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        // The worker that produced element 0 comes back for another element, so all THREADS workers park.
        final Gate gate = new Gate(THREADS);
        final byte[] a = ones(SIZE);
        a[0] = 0;

        try {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stage.apply(parallelArray(a, strategy, pool), gate);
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
        // One parked element per worker; the base went on testing every remaining element after close().
        assertPerStrategy(THREADS, strategy -> callbacksAfterClose(strategy, (s, gate) -> s.filter(v -> {
            if (v == 0) {
                return true;
            }

            gate.park();
            return false;
        }), (byte) 0));
    }

    @Test
    public void testArrayFlatmapStopsWorkersOnClose() throws InterruptedException {
        assertPerStrategy(THREADS, strategy -> callbacksAfterClose(strategy, (s, gate) -> s.flatmap(v -> {
            if (v == 0) {
                return Arrays.asList((byte) 42);
            }

            gate.park();
            return Collections.<Byte> emptyList();
        }), (byte) 42));
    }

    @Test
    public void testArrayFlatMapArrayStopsWorkersOnClose() throws InterruptedException {
        assertPerStrategy(THREADS, strategy -> callbacksAfterClose(strategy, (s, gate) -> s.flatMapArray(v -> {
            if (v == 0) {
                return new byte[] { 42 };
            }

            gate.park();
            return new byte[0];
        }), (byte) 42));
    }

    @Test
    public void testArrayFlatmapToObjStopsWorkersOnClose() throws InterruptedException {
        assertPerStrategy(THREADS, strategy -> callbacksAfterClose(strategy, (s, gate) -> s.flatmapToObj(v -> {
            if (v == 0) {
                return Arrays.asList("x");
            }

            gate.park();
            return Collections.<String> emptyList();
        }), "x"));
    }

    /** Already stopped on close() before the review (mapped-stream holders); pins it next to the new failure stop flag. */
    @Test
    public void testArrayFlatMapFamilyStopsWorkersOnClose() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == 0) {
                    return ByteStream.of((byte) 42);
                }

                gate.park();
                return ByteStream.empty();
            }), (byte) 42), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToInt(v -> {
                if (v == 0) {
                    return IntStream.of(42);
                }

                gate.park();
                return IntStream.empty();
            }), 42), strategy.toString());

            assertEquals(THREADS, callbacksAfterClose(strategy, (s, gate) -> s.flatMapToObj(v -> {
                if (v == 0) {
                    return Stream.of("x");
                }

                gate.park();
                return Stream.empty();
            }), "x"), strategy.toString());
        }
    }

    @Test
    public void testArrayDropWhileStopsDroppingOnClose() throws InterruptedException {
        // Elements 0 and 1; the base kept dropping (calling the predicate on) all SIZE elements after close().
        assertPerStrategy(2, DeepReview20261127G40Test::dropWhileCallsAfterClose);
    }

    private static int dropWhileCallsAfterClose(final SplitStrategy strategy) throws InterruptedException {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Boolean> hasNext = new AtomicReference<>();
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final byte[] a = ones(SIZE);
        a[1] = MARK;

        try {
            // Every element matches, so the whole array is a prefix to drop; the worker dropping it holds the cursor
            // monitor, the other workers wait for it.
            final ByteStream s = parallelArray(a, strategy, pool).dropWhile(v -> {
                calls.incrementAndGet();

                if (v == MARK) {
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

        return calls.get();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a failing callback stops the sibling workers (array-backed)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs {@code stage} over a source of {@link #ONE}s with one {@link #MARK} element (see {@link #failingElement}) whose
     * callback throws once the other THREADS - 1 workers are parked in the gate. After the failure the siblings are
     * released and the pool is drained BEFORE the stream is closed, so only the stop flag can stop them. Returns the number
     * of parked-kind callbacks.
     */
    private static int callbacksAfterFailure(final SplitStrategy strategy, final BiFunction<ByteStream, Gate, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> stage)
            throws InterruptedException {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        final Gate gate = new Gate(THREADS - 1);
        final byte[] a = ones(SIZE);
        a[failingElement(strategy)] = MARK;
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = stage.apply(parallelArray(a, strategy, pool), gate);

        try {
            final Iterator2 it = Iterator2.of(s);
            final IllegalStateException e = assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals("boom", e.getMessage());

            gate.release.countDown();
            shutdownAndWait(pool);
        } finally {
            gate.release.countDown();
            pool.shutdownNow();
            s.close();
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
        // The element each sibling had in flight; the base tested all their remaining elements after the failure.
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.filter(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return false;
        })));
    }

    @Test
    public void testArrayFlatmapFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return Collections.<Byte> emptyList();
        })));
    }

    @Test
    public void testArrayFlatmapIteratorFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatmap(v -> {
            if (v == MARK) {
                // The collection iterator fails in next(), the path nextByte() covers.
                return new FailingCollection(gate);
            }

            gate.park();
            return Collections.<Byte> emptyList();
        })));
    }

    @Test
    public void testArrayFlatMapArrayFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatMapArray(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return null;
        })));
    }

    @Test
    public void testArrayFlatmapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatmapToObj(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return Collections.<String> emptyList();
        })));
    }

    @Test
    public void testArrayFlatMapFailureStopsSiblingWorkers() throws InterruptedException {
        // The base stopped a sibling only at its next non-empty mapped stream: here it mapped its whole slice.
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return ByteStream.empty();
        })));
    }

    @Test
    public void testArrayFlatMapToIntFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToInt(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return IntStream.empty();
        })));
    }

    @Test
    public void testArrayFlatMapToObjFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatMapToObj(v -> {
            if (v == MARK) {
                failAfterSiblingsParked(gate);
            }

            gate.park();
            return Stream.<String> empty();
        })));
    }

    @Test
    public void testArrayFlatMapMappedStreamCloseFailureStopsSiblingWorkers() throws InterruptedException {
        assertPerStrategy(THREADS - 1, strategy -> callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
            if (v == MARK) {
                // Fails when the worker closes the exhausted mapped stream.
                return ByteStream.empty().onClose(() -> failAfterSiblingsParked(gate));
            }

            gate.park();
            return ByteStream.empty();
        })));
    }

    /** No mapped stream is left open by the new stop paths: every mapped stream that was created is closed. */
    @Test
    public void testArrayFlatMapFailureClosesEveryMappedStream() throws InterruptedException {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();

            final int calls = callbacksAfterFailure(strategy, (s, gate) -> s.flatMap(v -> {
                if (v == MARK) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                opened.incrementAndGet();
                // Non-empty: the sibling hands its element to a ring that is already stopped, so it keeps the stream open
                // until the pipeline is closed.
                return ByteStream.of((byte) 7, (byte) 8).onClose(closed::incrementAndGet);
            }));

            assertEquals(THREADS - 1, calls, strategy.toString());
            assertEquals(THREADS - 1, opened.get(), strategy.toString());
            assertEquals(opened.get(), closed.get(), strategy.toString());
        }
    }

    /** A collection whose iterator reports an element and then fails in next() once the siblings are parked. */
    private static final class FailingCollection extends java.util.AbstractCollection<Byte> {
        private final Gate gate;

        FailingCollection(final Gate gate) {
            this.gate = gate;
        }

        @Override
        public Iterator<Byte> iterator() {
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Byte next() {
                    failAfterSiblingsParked(gate);
                    return null;
                }
            };
        }

        @Override
        public int size() {
            return 1;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // results of the touched paths are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testTouchedArrayPathsKeepTheirResults() {
        final byte[] a = cycle(1000);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int threads : new int[] { 1, 2, 3, THREADS, 7 }) {
                final String ctx = strategy + "/" + threads;

                assertArrayEquals(sorted(ByteStream.of(a).filter(v -> v % 3 == 0).toArray()),
                        sorted(parallelArray(a, threads, strategy).filter(v -> v % 3 == 0).toArray()), ctx);

                assertArrayEquals(sorted(ByteStream.of(a).dropWhile(v -> v < 100).toArray()),
                        sorted(parallelArray(a, threads, strategy).dropWhile(v -> v < 100).toArray()), ctx);

                assertArrayEquals(sorted(ByteStream.of(a).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Byte> emptyList()).toArray()), sorted(
                        parallelArray(a, threads, strategy).flatmap(v -> v % 2 == 0 ? Arrays.asList(v, null) : Collections.<Byte> emptyList()).toArray()), ctx);

                assertArrayEquals(sorted(ByteStream.of(a).flatMapArray(v -> v % 5 == 0 ? new byte[] { v, (byte) -v } : null).toArray()),
                        sorted(parallelArray(a, threads, strategy).flatMapArray(v -> v % 5 == 0 ? new byte[] { v, (byte) -v } : null).toArray()), ctx);

                assertArrayEquals(sorted(ByteStream.of(a).flatMap(v -> v % 4 == 0 ? ByteStream.of(v, v) : null).toArray()),
                        sorted(parallelArray(a, threads, strategy).flatMap(v -> v % 4 == 0 ? ByteStream.of(v, v) : null).toArray()), ctx);

                assertArrayEquals(sorted(ByteStream.of(a).flatMapToInt(v -> v % 6 == 0 ? IntStream.of(v, v * 1000) : IntStream.empty()).toArray()),
                        sorted(parallelArray(a, threads, strategy).flatMapToInt(v -> v % 6 == 0 ? IntStream.of(v, v * 1000) : IntStream.empty()).toArray()),
                        ctx);

                assertEquals(sortedList(ByteStream.of(a).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList()),
                        sortedList(parallelArray(a, threads, strategy).flatmapToObj(v -> v % 7 == 0 ? Arrays.asList("a" + v, "b" + v) : null).toList()), ctx);

                assertEquals(sortedList(ByteStream.of(a).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v) : null).toList()),
                        sortedList(parallelArray(a, threads, strategy).flatMapToObj(v -> v % 9 == 0 ? Stream.of("c" + v) : null).toList()), ctx);
            }
        }
    }

    @Test
    public void testTouchedArrayPathsRunCloseHandlersOnce() {
        final byte[] a = cycle(100);

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger closed = new AtomicInteger();

            // dropWhile first: on the array source it drops exactly the leading run 0..19.
            try (ByteStream s = parallelArray(a, THREADS, strategy).onClose(closed::incrementAndGet)
                    .dropWhile(v -> v < 20)
                    .filter(v -> v > 30)
                    .flatMapArray(v -> new byte[] { v })) {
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

            assertEquals(200,
                    parallelArray(a, THREADS, strategy).onClose(closed3::incrementAndGet)
                            .flatMap(v -> ByteStream.of(v, v).onClose(mappedClosed::incrementAndGet))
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
                () -> new ParallelArrayByteStream(new byte[] { 1, 2 }, 0, 2, false, -1, SplitStrategy.ARRAY, null, false, handlers));
        assertEquals(1, closed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // the iterator-backed sibling already behaved this way: parity check for the same scenario
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIteratorFilterAndFlatMapFailureStopSiblingWorkers() throws InterruptedException {
        for (final boolean flatMap : new boolean[] { false, true }) {
            final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            final Gate gate = new Gate(THREADS - 1);
            final byte[] a = ones(SIZE);
            a[0] = MARK;
            final ParallelIteratorByteStream source = new ParallelIteratorByteStream(ByteIterator.of(a), false, THREADS, SplitStrategy.ITERATOR,
                    new AsyncExecutor(pool), false, (Collection<StreamBase.LocalRunnable>) null);
            final ByteStream s = flatMap ? source.flatMap(v -> {
                if (v == MARK) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return ByteStream.empty();
            }) : source.filter(v -> {
                if (v == MARK) {
                    failAfterSiblingsParked(gate);
                }

                gate.park();
                return false;
            });

            try {
                final ByteIterator it = s.iterator();
                assertEquals("boom", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
                gate.release.countDown();
                shutdownAndWait(pool);
            } finally {
                gate.release.countDown();
                pool.shutdownNow();
                s.close();
            }

            assertEquals(THREADS - 1, gate.calls.get(), "flatMap=" + flatMap);
        }
    }

    private static byte[] sorted(final byte[] a) {
        Arrays.sort(a);
        return a;
    }

    private static int[] sorted(final int[] a) {
        Arrays.sort(a);
        return a;
    }

    private static <T extends Comparable<? super T>> List<T> sortedList(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }
}
