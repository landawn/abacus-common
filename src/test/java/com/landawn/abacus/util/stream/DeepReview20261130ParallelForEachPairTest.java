package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, round 8, item P-1: the parallel iterator-backed {@code forEachPair(increment, ..)} /
 * {@code forEachTriple(increment, ..)} do what the sequential versions do since round 5 (S-9), as Seq: a window that
 * could not be filled is the last one (no worker asks the source again after it has reported its end), and the gap
 * between two windows is skipped by {@code advance()}, in chunks with the stop flag tested between two.
 */
public class DeepReview20261130ParallelForEachPairTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** 0..total-1; hasNext() answers false once when the cursor is at pauseAfter, then goes on. */
    private static Iterator<Integer> resumable(final int pauseAfter, final int total) {
        return new Iterator<>() {
            private int cursor = 0;
            private boolean paused = false;

            @Override
            public boolean hasNext() {
                if (cursor == pauseAfter && !paused) {
                    paused = true;
                    return false;
                }

                return cursor < total;
            }

            @Override
            public Integer next() {
                if (cursor >= total) {
                    throw new NoSuchElementException();
                }

                return cursor++;
            }
        };
    }

    /** 0..n-1 as a plain Iterator, counting the hasNext() calls made after it answered false. */
    private static final class CountingIter implements Iterator<Integer> {
        private final int n;
        private int cursor = 0;
        private boolean saidFalse = false;
        int hasNextAfterFalse = 0;

        CountingIter(final int n) {
            this.n = n;
        }

        @Override
        public synchronized boolean hasNext() {
            if (saidFalse) {
                hasNextAfterFalse++;
            }

            final boolean ret = cursor < n;
            saidFalse |= !ret;
            return ret;
        }

        @Override
        public synchronized Integer next() {
            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    /** 0..n-1 with a bulk advance (a cursor move); counts next() and advance() calls. */
    private static final class BulkSource extends ObjIteratorEx<Integer> {
        private final int n;
        private int cursor = 0;
        final AtomicInteger nextCalls = new AtomicInteger();
        final AtomicInteger advanceCalls = new AtomicInteger();

        BulkSource(final int n) {
            this.n = n;
        }

        @Override
        public boolean hasNext() {
            return cursor < n;
        }

        @Override
        public Integer next() {
            nextCalls.incrementAndGet();

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }

        @Override
        public void advance(final long k) {
            advanceCalls.incrementAndGet();

            if (k > 0) {
                cursor = (int) Math.min(n, cursor + k);
            }
        }
    }

    private static String sorted(final List<String> windows) {
        final List<String> copy = new ArrayList<>(windows);
        Collections.sort(copy);
        return String.join("", copy);
    }

    private static String pairs(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        assertTimeoutPreemptively(TIMEOUT, () -> s.forEachPair(increment, (a, b) -> out.add("(" + a + "," + b + ")")));
        return sorted(out);
    }

    private static String triples(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        assertTimeoutPreemptively(TIMEOUT, () -> s.forEachTriple(increment, (a, b, c) -> out.add("(" + a + "," + b + "," + c + ")")));
        return sorted(out);
    }

    // Was (2 threads): forEachPair(2) (0,null)(1,2)(3,4)(5,null), forEachPair(1) (0,null)(null,1)(1,2)(2,3)(3,4)(4,5),
    // forEachTriple(1) (0,null,null)(null,null,1)(null,1,2)(1,2,3).. for a source that reports its end once after 1 of 6.
    @Test
    public void testAPartialWindowIsTheLastOne() {
        for (final int threads : new int[] { 2, 3 }) {
            for (int increment = 1; increment <= 4; increment++) {
                assertEquals("(0,null)", pairs(Stream.of(resumable(1, 6)).parallel(threads), increment), "forEachPair(" + increment + ")");
                assertEquals("(0,null,null)", triples(Stream.of(resumable(1, 6)).parallel(threads), increment), "forEachTriple(" + increment + ")");
                assertEquals("(0,1,null)", triples(Stream.of(resumable(2, 6)).parallel(threads), increment), "forEachTriple(" + increment + ")");
            }
        }
    }

    @Test
    public void testWindowsOverAPausingSourceMatchTheSequentialOnes() {
        for (final int threads : new int[] { 2, 3 }) {
            for (int pauseAfter = 0; pauseAfter <= 6; pauseAfter++) {
                for (int increment = 1; increment <= 6; increment++) {
                    final String label = "threads=" + threads + " pauseAfter=" + pauseAfter + " increment=" + increment;
                    assertEquals(pairs(Stream.of(resumable(pauseAfter, 6)), increment), pairs(Stream.of(resumable(pauseAfter, 6)).parallel(threads), increment),
                            "forEachPair " + label);
                    assertEquals(triples(Stream.of(resumable(pauseAfter, 6)), increment),
                            triples(Stream.of(resumable(pauseAfter, 6)).parallel(threads), increment), "forEachTriple " + label);
                }
            }
        }
    }

    // Was: in 58 of the 182 cases (2 threads) a worker asked the source again after it had reported its end.
    @Test
    public void testTheSourceIsNotAskedAgainAfterItsEnd() {
        for (final int threads : new int[] { 2, 3 }) {
            for (int size = 0; size <= 12; size++) {
                for (int increment = 1; increment <= 7; increment++) {
                    final String label = "threads=" + threads + " size=" + size + " increment=" + increment;

                    final CountingIter seq2 = new CountingIter(size);
                    final CountingIter par2 = new CountingIter(size);
                    assertEquals(pairs(Stream.of(seq2), increment), pairs(Stream.of(par2).parallel(threads), increment), "forEachPair " + label);
                    assertEquals(seq2.hasNextAfterFalse, par2.hasNextAfterFalse, "forEachPair " + label);
                    assertTrue(par2.hasNextAfterFalse <= 1, "forEachPair " + label);

                    final CountingIter seq3 = new CountingIter(size);
                    final CountingIter par3 = new CountingIter(size);
                    assertEquals(triples(Stream.of(seq3), increment), triples(Stream.of(par3).parallel(threads), increment), "forEachTriple " + label);
                    assertEquals(seq3.hasNextAfterFalse, par3.hasNextAfterFalse, "forEachTriple " + label);
                    assertTrue(par3.hasNextAfterFalse <= 1, "forEachTriple " + label);
                }
            }
        }
    }

    // Was: every skipped element was read by next() (10000 reads for forEachPair(3000) over 10000 elements).
    @Test
    public void testTheGapIsSkippedByAdvance() {
        final BulkSource pairSource = new BulkSource(10_000);
        assertEquals("(0,1)(3000,3001)(6000,6001)(9000,9001)", pairs(Stream.of(pairSource).parallel(2), 3000));
        assertEquals(8, pairSource.nextCalls.get());
        // 2998 skipped elements per gap = chunks of 1024, 1024 and 950; the last gap ends in its first chunk.
        assertEquals(10, pairSource.advanceCalls.get());

        final BulkSource tripleSource = new BulkSource(10_000);
        assertEquals("(0,1,2)(3000,3001,3002)(6000,6001,6002)(9000,9001,9002)", triples(Stream.of(tripleSource).parallel(2), 3000));
        assertEquals(12, tripleSource.nextCalls.get());
        assertEquals(10, tripleSource.advanceCalls.get());

        final BulkSource shortGap = new BulkSource(20);
        assertEquals("(0,1)(10,11)(15,16)(5,6)", pairs(Stream.of(shortGap).parallel(3), 5));
        assertEquals(8, shortGap.nextCalls.get());
        assertEquals(4, shortGap.advanceCalls.get());

        final BulkSource shortGap3 = new BulkSource(20);
        assertEquals("(0,1,2)(14,15,16)(7,8,9)", triples(Stream.of(shortGap3).parallel(3), 7));
        assertEquals(9, shortGap3.nextCalls.get());
        assertEquals(3, shortGap3.advanceCalls.get());
    }

    /**
     * An endless source with a bulk advance. The read that starts the first gap (an advance(), or before round 8 the
     * first next() after the first window) reports itself and is held until the first worker's task has completed, i.e.
     * until the failure of its action has been recorded.
     */
    private static final class EndlessGapSource extends ObjIteratorEx<Integer> {
        private final int windowSize;
        private final CountDownLatch gapStarted;
        private final CountDownLatch release;
        private int cursor = 0;
        final AtomicInteger nextCalls = new AtomicInteger();
        final AtomicInteger advanceCalls = new AtomicInteger();

        EndlessGapSource(final int windowSize, final CountDownLatch gapStarted, final CountDownLatch release) {
            this.windowSize = windowSize;
            this.gapStarted = gapStarted;
            this.release = release;
        }

        private void holdOnFirstGapRead() {
            gapStarted.countDown();
            await(release);
        }

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public Integer next() {
            if (nextCalls.incrementAndGet() == windowSize + 1) {
                holdOnFirstGapRead();
            }

            return cursor++;
        }

        @Override
        public void advance(final long n) {
            if (advanceCalls.incrementAndGet() == 1) {
                holdOnFirstGapRead();
            }

            cursor += (int) Math.min(n, 1_000_000);
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @FunctionalInterface
    private interface GapTerminal {
        void run(Stream<Integer> stream, Runnable failingAction);
    }

    // The stop flag of round 1 (G17) is still tested between two chunks: a sibling worker's failure stops a gap of
    // Integer.MAX_VALUE - 2 elements over an endless source after the chunk that was being skipped.
    private static void assertGapStopsAfterSiblingFailure(final int windowSize, final GapTerminal terminal) throws Exception {
        final CountDownLatch gapStarted = new CountDownLatch(1);
        final CountDownLatch firstWorkerDone = new CountDownLatch(1);
        final List<Thread> threads = new CopyOnWriteArrayList<>();
        final EndlessGapSource source = new EndlessGapSource(windowSize, gapStarted, firstWorkerDone);

        final Executor executor = command -> {
            final Thread thread = new Thread(() -> {
                try {
                    command.run();
                } finally {
                    firstWorkerDone.countDown();
                }
            }, "DeepReview20261130ParallelForEachPairTest");

            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        };

        try {
            final IllegalStateException thrown = assertTimeoutPreemptively(TIMEOUT,
                    () -> assertThrows(IllegalStateException.class, () -> terminal.run(Stream.of(source).parallel(2, executor), () -> {
                        await(gapStarted);
                        throw new IllegalStateException("P-1-action");
                    })));

            assertEquals("P-1-action", thrown.getMessage());
        } finally {
            firstWorkerDone.countDown();

            for (final Thread thread : threads) {
                thread.join(TimeUnit.SECONDS.toMillis(30));
            }
        }

        assertEquals(windowSize, source.nextCalls.get(), "only the first window is read by next()");
        assertEquals(1, source.advanceCalls.get(), "the gap stops after the chunk that was being skipped");
    }

    @Test
    public void testForEachPairGapStopsAfterSiblingFailure() throws Exception {
        assertGapStopsAfterSiblingFailure(2, (s, failingAction) -> s.forEachPair(Integer.MAX_VALUE, (a, b) -> failingAction.run()));
    }

    @Test
    public void testForEachTripleGapStopsAfterSiblingFailure() throws Exception {
        assertGapStopsAfterSiblingFailure(3, (s, failingAction) -> s.forEachTriple(Integer.MAX_VALUE, (a, b, c) -> failingAction.run()));
    }
}
