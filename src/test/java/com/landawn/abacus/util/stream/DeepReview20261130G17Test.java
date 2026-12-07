package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.u.Optional;

/**
 * Tests for the 2026-11-30 deep review of {@link ParallelIteratorStream} (group G17):
 * <ul>
 * <li>{@code forEachUntil} on a one-thread parallel stream read the source one element past the stop point;</li>
 * <li>a worker skipping the gap between two windows ({@code slidingMap}, {@code forEachPair}, {@code forEachTriple}
 * with a large increment) kept reading the source after the stream was closed or a sibling worker had failed.</li>
 * </ul>
 */
public class DeepReview20261130G17Test extends TestBase {

    private static final int SOURCE_SIZE = 200_000;

    // A worker tests its stop flag once per 1024 skipped elements, so it may read up to 1024 more; far below SOURCE_SIZE.
    private static final int MAX_PULLS_AFTER_STOP = 3000;

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch was not released");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Returns 1, 2, ... {@code size}, counting every {@code next()} call in {@code pulled}. */
    private static Iterator<Integer> countingSource(final int size, final AtomicInteger pulled) {
        return new Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public Integer next() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };
    }

    /**
     * Like {@link #countingSource(int, AtomicInteger)}, but the {@code blockingPull}-th {@code next()} call first runs
     * {@code beforeBlocking} and then waits for {@code release}.
     */
    private static Iterator<Integer> blockingSource(final int size, final AtomicInteger pulled, final int blockingPull, final Runnable beforeBlocking,
            final CountDownLatch release) {
        return new Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public Integer next() {
                if (pulled.incrementAndGet() == blockingPull) {
                    beforeBlocking.run();
                    await(release);
                }

                return ++cursor;
            }
        };
    }

    private static List<String> sortedStrings(final List<?> list) {
        final List<String> result = new ArrayList<>(list.size());

        for (final Object e : list) {
            result.add(String.valueOf(e));
        }

        Collections.sort(result);
        return result;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // forEachUntil with one thread
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testForEachUntilWithOneThreadDoesNotReadPastTheStopPoint() {
        final AtomicInteger pulled = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        final MutableBoolean flagToBreak = MutableBoolean.of(false);

        final Stream<Integer> stream = Stream.of(countingSource(10, pulled)).parallel(1).onClose(closed::incrementAndGet);
        assertTrue(stream instanceof ParallelIteratorStream);

        stream.forEachUntil(flagToBreak, e -> {
            seen.add(e);

            if (e == 3) {
                flagToBreak.setTrue();
            }
        });

        assertEquals(Arrays.asList(1, 2, 3), seen);
        assertEquals(3, pulled.get(), "the source was read past the element that set the flag");
        assertEquals(1, closed.get());
    }

    @Test
    public void testForEachUntilBiConsumerWithOneThreadDoesNotReadPastTheStopPoint() {
        final AtomicInteger pulled = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();

        Stream.of(countingSource(10, pulled)).parallel(1).forEachUntil((e, flagToBreak) -> {
            seen.add(e);

            if (e == 3) {
                flagToBreak.setTrue();
            }
        });

        assertEquals(Arrays.asList(1, 2, 3), seen);
        assertEquals(3, pulled.get(), "the source was read past the element that set the flag");
    }

    @Test
    public void testForEachUntilWithOneThreadReadsTheSameElementsAsASequentialStream() {
        for (int stopAt = 1; stopAt <= 6; stopAt++) {
            final int stop = stopAt;
            final AtomicInteger sequentialPulled = new AtomicInteger();
            final AtomicInteger parallelPulled = new AtomicInteger();
            final List<Integer> sequentialSeen = new ArrayList<>();
            final List<Integer> parallelSeen = new ArrayList<>();

            Stream.of(countingSource(5, sequentialPulled)).forEachUntil((e, flagToBreak) -> {
                sequentialSeen.add(e);
                flagToBreak.setValue(e == stop);
            });

            Stream.of(countingSource(5, parallelPulled)).parallel(1).forEachUntil((e, flagToBreak) -> {
                parallelSeen.add(e);
                flagToBreak.setValue(e == stop);
            });

            assertEquals(sequentialSeen, parallelSeen);
            assertEquals(sequentialPulled.get(), parallelPulled.get(), "stopAt=" + stop);
        }
    }

    @Test
    public void testForEachUntilWithOneThreadAndFlagAlreadySet() {
        final AtomicInteger pulled = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();

        Stream.of(countingSource(10, pulled)).parallel(1).onClose(closed::incrementAndGet).forEachUntil(MutableBoolean.of(true), seen::add);

        assertTrue(seen.isEmpty());
        assertEquals(0, pulled.get());
        assertEquals(1, closed.get());
    }

    @Test
    public void testForEachUntilWithOneThreadActionFailureClosesTheStream() {
        final AtomicInteger pulled = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final IOException failure = new IOException("G17");

        final Stream<Integer> stream = Stream.of(countingSource(10, pulled)).parallel(1).onClose(closed::incrementAndGet);

        final IOException thrown = assertThrows(IOException.class, () -> stream.forEachUntil(MutableBoolean.of(false), e -> {
            if (e == 2) {
                throw failure;
            }
        }));

        assertSame(failure, thrown);
        assertEquals(2, pulled.get());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, stream::count);
    }

    @Test
    public void testForEachUntilWithOneThreadSourceFailureClosesTheStream() {
        final AtomicInteger closed = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        final Iterator<Integer> source = new Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (++cursor == 3) {
                    throw new IllegalStateException("G17-source");
                }

                return cursor;
            }
        };

        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> Stream.of(source).parallel(1).onClose(closed::incrementAndGet).forEachUntil(MutableBoolean.of(false), seen::add));

        assertEquals("G17-source", thrown.getMessage());
        assertEquals(Arrays.asList(1, 2), seen);
        assertEquals(1, closed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The gap between two windows: closed stream / failed sibling worker
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Worker A takes the first window and its mapper waits until worker B is skipping the (huge) gap behind that
     * window; then {@code first()} receives the mapped window and closes the stream. B is held in its first gap read
     * until the source stream's close handler has run, which is after the stage's stop flag was set. B must then stop
     * instead of reading the rest of the source.
     */
    private static void assertGapSkippingStopsAfterClose(final int windowSize, final BiFunction<Stream<Integer>, Runnable, Stream<String>> slidingMap)
            throws Exception {
        final AtomicInteger pulled = new AtomicInteger();
        final CountDownLatch gapStarted = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final Iterator<Integer> source = blockingSource(SOURCE_SIZE, pulled, windowSize + 1, gapStarted::countDown, closed);
        final ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            final Optional<String> first = slidingMap.apply(Stream.of(source).onClose(closed::countDown).parallel(2, executor), () -> await(gapStarted))
                    .first();

            assertTrue(first.isPresent());
        } finally {
            closed.countDown();
            executor.shutdown();
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS), "a worker did not finish");
        }

        assertTrue(pulled.get() <= MAX_PULLS_AFTER_STOP, "a worker kept skipping the gap after the stream was closed: " + pulled.get() + " elements read");
    }

    @Test
    public void testSlidingMapPairStopsSkippingTheGapAfterClose() throws Exception {
        assertGapSkippingStopsAfterClose(2, (s, awaitGap) -> s.slidingMap(Integer.MAX_VALUE, false, (a, b) -> {
            awaitGap.run();
            return a + ":" + b;
        }));
    }

    @Test
    public void testSlidingMapTripleStopsSkippingTheGapAfterClose() throws Exception {
        assertGapSkippingStopsAfterClose(3, (s, awaitGap) -> s.slidingMap(Integer.MAX_VALUE, false, (a, b, c) -> {
            awaitGap.run();
            return a + ":" + b + ":" + c;
        }));
    }

    /**
     * Worker A takes the first window and its action waits until worker B is skipping the (huge) gap behind that
     * window, then fails. B is held in its first gap read until A's task has completed, i.e. until the failure has
     * been recorded. B must then stop instead of reading the rest of the source before the failure is reported.
     */
    private static void assertGapSkippingStopsAfterSiblingFailure(final int windowSize, final GapTerminal terminal) throws Exception {
        final AtomicInteger pulled = new AtomicInteger();
        final CountDownLatch gapStarted = new CountDownLatch(1);
        final CountDownLatch firstWorkerDone = new CountDownLatch(1);
        final List<Thread> threads = new CopyOnWriteArrayList<>();
        final Iterator<Integer> source = blockingSource(SOURCE_SIZE, pulled, windowSize + 1, gapStarted::countDown, firstWorkerDone);

        final Executor executor = command -> {
            final Thread thread = new Thread(() -> {
                try {
                    command.run();
                } finally {
                    firstWorkerDone.countDown();
                }
            }, "DeepReview20261130G17Test");

            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        };

        try {
            final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> terminal.run(Stream.of(source).parallel(2, executor), () -> {
                await(gapStarted);
                throw new IllegalStateException("G17-action");
            }));

            assertEquals("G17-action", thrown.getMessage());
        } finally {
            firstWorkerDone.countDown();

            for (final Thread thread : threads) {
                thread.join(TimeUnit.SECONDS.toMillis(30));
            }
        }

        assertTrue(pulled.get() <= MAX_PULLS_AFTER_STOP, "a worker kept skipping the gap after its sibling had failed: " + pulled.get() + " elements read");
    }

    @FunctionalInterface
    private interface GapTerminal {
        void run(Stream<Integer> stream, Runnable failingAction);
    }

    @Test
    public void testForEachPairStopsSkippingTheGapAfterSiblingFailure() throws Exception {
        assertGapSkippingStopsAfterSiblingFailure(2, (s, failingAction) -> s.forEachPair(Integer.MAX_VALUE, (a, b) -> failingAction.run()));
    }

    @Test
    public void testForEachTripleStopsSkippingTheGapAfterSiblingFailure() throws Exception {
        assertGapSkippingStopsAfterSiblingFailure(3, (s, failingAction) -> s.forEachTriple(Integer.MAX_VALUE, (a, b, c) -> failingAction.run()));
    }

    @Test
    public void testWindowsWithLongGapsMatchTheSequentialResult() {
        final List<Integer> elements = new ArrayList<>(7000);

        for (int i = 1; i <= 7000; i++) {
            elements.add(i);
        }

        // Gaps around the interval at which a skipping worker tests its stop flag (1024 skipped elements).
        for (final int increment : new int[] { 1, 2, 3, 4, 5, 6, 1023, 1024, 1025, 1026, 1027, 1028, 2050, 2051, 6998, 6999, 7000, 7001 }) {
            for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                assertEquals(sortedStrings(Stream.of(elements.iterator()).slidingMap(increment, ignoreNotPaired, (a, b) -> a + ":" + b).toList()),
                        sortedStrings(Stream.of(elements.iterator()).parallel(3).slidingMap(increment, ignoreNotPaired, (a, b) -> a + ":" + b).toList()),
                        "slidingMap pair, increment=" + increment);

                assertEquals(sortedStrings(Stream.of(elements.iterator()).slidingMap(increment, ignoreNotPaired, (a, b, c) -> a + ":" + b + ":" + c).toList()),
                        sortedStrings(
                                Stream.of(elements.iterator()).parallel(3).slidingMap(increment, ignoreNotPaired, (a, b, c) -> a + ":" + b + ":" + c).toList()),
                        "slidingMap triple, increment=" + increment);
            }

            final List<String> sequentialPairs = new ArrayList<>();
            final List<String> parallelPairs = Collections.synchronizedList(new ArrayList<>());
            Stream.of(elements.iterator()).forEachPair(increment, (a, b) -> sequentialPairs.add(a + ":" + b));
            Stream.of(elements.iterator()).parallel(3).forEachPair(increment, (a, b) -> parallelPairs.add(a + ":" + b));
            assertEquals(sortedStrings(sequentialPairs), sortedStrings(parallelPairs), "forEachPair, increment=" + increment);

            final List<String> sequentialTriples = new ArrayList<>();
            final List<String> parallelTriples = Collections.synchronizedList(new ArrayList<>());
            Stream.of(elements.iterator()).forEachTriple(increment, (a, b, c) -> sequentialTriples.add(a + ":" + b + ":" + c));
            Stream.of(elements.iterator()).parallel(3).forEachTriple(increment, (a, b, c) -> parallelTriples.add(a + ":" + b + ":" + c));
            assertEquals(sortedStrings(sequentialTriples), sortedStrings(parallelTriples), "forEachTriple, increment=" + increment);
        }
    }
}
