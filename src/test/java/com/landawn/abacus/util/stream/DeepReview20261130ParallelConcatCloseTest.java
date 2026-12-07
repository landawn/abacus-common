package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 16 of the deep review 2026-11-30: {@code Stream.parallelConcat(Collection<Stream>, ..)}. A worker that
 * has drained a source closes it; a {@code close()} of the result that comes while that close is still running waits
 * for it, so every source has been closed, exactly once, when {@code close()} returns. Before, the worker cleared the
 * source from the shared list first and closed it afterwards, and the result's close skipped it and returned while the
 * source's handlers were still running (seen as a rare failure of
 * {@code StreamDeepReviewCoverageTest#testParallelConcatClosesEachSourceExactlyOnce}).
 */
public class DeepReview20261130ParallelConcatCloseTest extends TestBase {

    /**
     * A close handler that announces it has started, then takes {@code millis} (not interruptible) before it counts.
     */
    private static Runnable slowHandler(final CountDownLatch started, final AtomicInteger closed, final long millis) {
        return () -> {
            started.countDown();
            final long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            boolean interrupted = false;

            while (System.nanoTime() < end) {
                try {
                    Thread.sleep(10);
                } catch (final InterruptedException e) {
                    interrupted = true;
                }
            }

            closed.incrementAndGet();

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        };
    }

    @Test
    public void testCloseWaitsForASourceThatAWorkerIsClosing() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicInteger closed = new AtomicInteger();
        final List<Stream<Integer>> sources = new ArrayList<>();
        // three elements: drained at once by the worker, which then closes the source (slowly)
        sources.add(Stream.of(java.util.List.of(1, 2, 3).iterator()).onClose(slowHandler(started, closed, 300)));

        final Stream<Integer> concatenated = Stream.parallelConcat(sources, 1);
        final Iterator<Integer> it = concatenated.iterator();
        assertTrue(it.hasNext()); // starts the worker
        assertTrue(started.await(10, TimeUnit.SECONDS), "the worker should close the drained source");

        concatenated.close();

        // r169: 0 - close() returned while the worker was still running the source's handler
        assertEquals(1, closed.get());
        Thread.sleep(400);
        assertEquals(1, closed.get(), "the handler runs once");
    }

    @Test
    public void testEverySourceIsClosedExactlyOnceWhenClosedPartWay() {
        for (int rep = 0; rep < 50; rep++) {
            final AtomicInteger[] closed = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
            final List<Stream<Integer>> sources = new ArrayList<>();

            for (int i = 0; i < closed.length; i++) {
                final int base = i * 100;
                sources.add(Stream.of(java.util.stream.IntStream.range(base, base + 20).boxed().iterator()).onClose(closed[i]::incrementAndGet));
            }

            final Stream<Integer> concatenated = Stream.parallelConcat(sources, 3);
            final Iterator<Integer> it = concatenated.iterator();
            it.next();
            concatenated.close();

            for (final AtomicInteger c : closed) {
                assertEquals(1, c.get(), "rep=" + rep);
            }
        }
    }

    @Test
    public void testDrainedResultClosesEverySourceOnce() {
        final AtomicInteger[] closed = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
        final List<Stream<Integer>> sources = new ArrayList<>();

        for (int i = 0; i < closed.length; i++) {
            final int base = i * 100;
            sources.add(Stream.of(java.util.stream.IntStream.range(base, base + 50).boxed().iterator()).onClose(closed[i]::incrementAndGet));
        }

        assertEquals(150, Stream.parallelConcat(sources, 2).toList().size());

        for (final AtomicInteger c : closed) {
            assertEquals(1, c.get());
        }
    }
}
