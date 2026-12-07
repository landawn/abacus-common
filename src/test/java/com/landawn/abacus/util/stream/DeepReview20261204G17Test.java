package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;

/**
 * Tests for the 2026-12-04 deep review of {@link ParallelIteratorStream} (group G17).
 */
public class DeepReview20261204G17Test extends TestBase {

    private static final int SOURCE_SIZE = 400_000;
    private static final int GAP_INCREMENT = 300_000;

    // The worker tests its stop flags once per 1024 skipped elements, so it reads at most about that many more.
    private static final long MAX_READS_AFTER_INTERRUPT = 10_000;

    private static void await(final CountDownLatch latch) throws InterruptedException {
        if (!latch.await(30, TimeUnit.SECONDS)) {
            throw new IllegalStateException("latch was not released");
        }
    }

    /**
     * Runs {@code forEachPair}/{@code forEachTriple} with a long gap on a two-thread parallel stream from a separate
     * thread, interrupts that thread while a worker is inside the gap and returns the number of source reads after the
     * interrupt has been handled.
     */
    private static long readsAfterInterruptInGap(final boolean triple, final AtomicReference<Throwable> thrown) throws Exception {
        final AtomicLong reads = new AtomicLong();
        final CountDownLatch inGap = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return reads.get() < SOURCE_SIZE;
            }

            @Override
            public Integer next() {
                final long r = reads.incrementAndGet();

                // The first window takes reads 1 and 2 (1 to 3 for a triple); read 10 is inside the gap that follows.
                if (r == 10) {
                    inGap.countDown();

                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return (int) r;
            }
        };

        final Thread caller = new Thread(() -> {
            try {
                if (triple) {
                    Stream.of(source).parallel(2).forEachTriple(GAP_INCREMENT, (a, b, c) -> {
                        // nothing
                    });
                } else {
                    Stream.of(source).parallel(2).forEachPair(GAP_INCREMENT, (a, b) -> {
                        // nothing
                    });
                }
            } catch (final Throwable e) {
                thrown.set(e);
            }
        });

        caller.start();

        try {
            await(inGap);
            caller.interrupt();

            // The caller has handled the interrupt (recorded it for the workers) once its interrupt status is cleared and
            // it waits for the workers again.
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

            while (caller.isInterrupted() || caller.getState() != Thread.State.WAITING) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("the caller did not handle the interrupt");
                }

                Thread.onSpinWait();
            }

            final long readsAtInterrupt = reads.get();
            release.countDown();
            caller.join(TimeUnit.SECONDS.toMillis(30));

            return reads.get() - readsAtInterrupt;
        } finally {
            release.countDown();
            caller.join(TimeUnit.SECONDS.toMillis(30));
        }
    }

    // deep review 2026-12-04 G17: the gap skip of the parallel forEachPair tested onGoing only, which an interrupt of the
    // waiting caller does not clear (it is recorded in the error holder): the worker read the rest of the gap first.
    @Test
    public void testForEachPairStopsSkippingTheGapWhenTheCallerIsInterrupted() throws Exception {
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final long readsAfterInterrupt = readsAfterInterruptInGap(false, thrown);

        assertTrue(readsAfterInterrupt < MAX_READS_AFTER_INTERRUPT, "reads after the interrupt: " + readsAfterInterrupt);
        assertNotNull(thrown.get());
        assertTrue(thrown.get() instanceof UncheckedInterruptedException, String.valueOf(thrown.get()));
    }

    @Test
    public void testForEachTripleStopsSkippingTheGapWhenTheCallerIsInterrupted() throws Exception {
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final long readsAfterInterrupt = readsAfterInterruptInGap(true, thrown);

        assertTrue(readsAfterInterrupt < MAX_READS_AFTER_INTERRUPT, "reads after the interrupt: " + readsAfterInterrupt);
        assertNotNull(thrown.get());
        assertTrue(thrown.get() instanceof UncheckedInterruptedException, String.valueOf(thrown.get()));
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }

    private static List<String> sorted(final List<String> list) {
        final List<String> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    // The touched path without a failure: windows across gaps longer than one chunk match the sequential stream.
    @Test
    public void testForEachPairAndTripleWithLongGapsMatchTheSequentialResult() {
        for (final int n : new int[] { 0, 1, 2, 3, 2500, 5000, 5003 }) {
            for (final int increment : new int[] { 3, 4, 1030, 2049, 2500 }) {
                final List<String> expectedPairs = Collections.synchronizedList(new ArrayList<>());
                final List<String> actualPairs = Collections.synchronizedList(new ArrayList<>());
                Stream.of(range(n).iterator()).forEachPair(increment, (a, b) -> expectedPairs.add(a + ":" + b));
                Stream.of(range(n).iterator()).parallel(3).forEachPair(increment, (a, b) -> actualPairs.add(a + ":" + b));
                assertEquals(sorted(expectedPairs), sorted(actualPairs), "pairs n=" + n + " increment=" + increment);

                final List<String> expectedTriples = Collections.synchronizedList(new ArrayList<>());
                final List<String> actualTriples = Collections.synchronizedList(new ArrayList<>());
                Stream.of(range(n).iterator()).forEachTriple(increment, (a, b, c) -> expectedTriples.add(a + ":" + b + ":" + c));
                Stream.of(range(n).iterator()).parallel(3).forEachTriple(increment, (a, b, c) -> actualTriples.add(a + ":" + b + ":" + c));
                assertEquals(sorted(expectedTriples), sorted(actualTriples), "triples n=" + n + " increment=" + increment);
            }
        }
    }
}
