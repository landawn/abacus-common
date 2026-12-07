package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G22 (AbstractIntStream, IteratorIntStream).
 *
 * <p>IntStream.intersection(c): the scan over elements that do not match, and the walk over the rest of the source
 * after the last possible match, stop once the stream is closed - as Stream.intersection (built on filter) does since
 * round 19 of the 2026-11-30 review. They read an endless source for ever after close() before.
 */
public class DeepReview20261204G22Test extends TestBase {

    /** A plain (not failure-atomic) source of {@code 0, 1, 2, ...} below {@code size} that counts its reads. */
    private static IntIterator counting(final AtomicLong reads, final int size) {
        return new IntIterator() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public int nextInt() {
                reads.incrementAndGet();
                return i++;
            }
        };
    }

    // ---- an iterator obtained before close() -------------------------------------------------------------------------

    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_scanWithoutMatchStopsAfterClose() {
        final AtomicLong reads = new AtomicLong();
        final IntStream stream = IntStream.of(counting(reads, 100_000)).intersection(Arrays.asList(0, 99_999));
        final IntIterator iter = stream.iterator();

        assertEquals(0, iter.nextInt());
        stream.close();

        // r175: read on to 99,999 and returned it
        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= 1 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + readsWhenStopped);

        assertFalse(iter.hasNext());
        assertEquals(readsWhenStopped, reads.get(), "the source was read again after the scan had stopped");
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_walkAfterLastMatchStopsAfterClose() {
        final AtomicLong reads = new AtomicLong();
        final IntStream stream = IntStream.of(counting(reads, 100_000)).intersection(Arrays.asList(0));
        final IntIterator iter = stream.iterator();

        assertEquals(0, iter.nextInt());
        stream.close();

        // r175: walked the remaining 99,999 elements
        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= 1 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + readsWhenStopped);

        assertFalse(iter.hasNext());
        assertEquals(readsWhenStopped, reads.get());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_closeFromAnUpstreamCallbackStopsTheScan() {
        final AtomicLong reads = new AtomicLong();
        final AtomicReference<IntStream> self = new AtomicReference<>();
        final IntStream stream = IntStream.of(counting(reads, 100_000)).onEach(x -> {
            if (x == 10) {
                self.get().close();
            }
        }).intersection(Arrays.asList(99_999));
        self.set(stream);

        // r175: read all 100,000 elements and found 99,999
        assertFalse(stream.iterator().hasNext());
        assertTrue(reads.get() <= 11 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + reads.get());
    }

    // ---- a scan on another thread than the one that closes ---------------------------------------------------------

    /**
     * An endless source of 1s; it ends only when the test tells it to, so that a scan that missed the close ends too.
     * {@code failureAtomic} makes it a source with a bulk advance that skips without reading (as cycled() over an array,
     * or once its first round is cached), which a bulk advance never exhausts.
     */
    private static final class EndlessOnes extends IntIteratorEx {
        private final boolean failureAtomic;
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        EndlessOnes(final boolean failureAtomic) {
            this.failureAtomic = failureAtomic;
        }

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public int nextInt() {
            pulled();
            return 1;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return failureAtomic;
        }

        @Override
        public void advance(final long n) {
            if (!failureAtomic) {
                super.advance(n);
            } else if (n > 0) {
                pulled();
            }
        }

        private void pulled() {
            if (pulls.incrementAndGet() == 1000) {
                scanning.countDown();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void assertScanStopsOnCloseFromAnotherThread(final Collection<?> c, final int elementsToTakeFirst, final boolean failureAtomic)
            throws InterruptedException {
        final EndlessOnes source = new EndlessOnes(failureAtomic);
        final IntStream stream = IntStream.of(source).intersection(c);

        try {
            final IntIterator iter = stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                assertEquals(1, iter.nextInt());
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext()); // reads the endless source without finding anything to return
                } catch (final Throwable e) {
                    outcome.set(e);
                }
            });
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(30, TimeUnit.SECONDS), "the scan did not start");

            stream.close();
            scanner.join(30_000);

            assertFalse(scanner.isAlive(), "the scanning hasNext() did not notice the close"); // r175
            assertEquals(Boolean.FALSE, outcome.get());

            final long pullsWhenStopped = source.pulls.get();
            assertFalse(iter.hasNext());
            assertEquals(pullsWhenStopped, source.pulls.get(), "the source was read again after the close");
        } finally {
            source.ended = true;
            stream.close();
        }
    }

    @Test
    public void testIntersection_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(2, 3), 0, false); // nothing ever matches
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(2, 3), 0, true);
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(1), 1, false); // walks the rest after the only match
        assertScanStopsOnCloseFromAnotherThread(Collections.emptyList(), 0, false); // walks from the start
    }

    // An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last
    // match re-checks the close after each advance as well.
    @Test
    public void testIntersection_walkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(1), 1, true);
        assertScanStopsOnCloseFromAnotherThread(Collections.emptyList(), 0, true);
    }

    // The same with cycled() over an array (failure-atomic from the start) and over an iterator (failure-atomic once its
    // first round is cached): the walk after the only match advances the endless cycle. Run on a daemon thread, as it
    // never ended before (r175), whether the close came before the walk or while it ran.
    @Test
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        assertWalkOverCycledStopsOnClose(IntStream.of(1, 2).cycled());
        assertWalkOverCycledStopsOnClose(IntStream.of(IntIterator.of(1, 2)).cycled());
    }

    @SuppressWarnings("deprecation")
    private static void assertWalkOverCycledStopsOnClose(final IntStream cycled) throws InterruptedException {
        final IntStream stream = cycled.intersection(Arrays.asList(1));
        final IntIterator iter = stream.iterator();

        assertEquals(1, iter.nextInt());

        final AtomicReference<Object> outcome = new AtomicReference<>();
        final Thread scanner = new Thread(() -> {
            try {
                outcome.set(iter.hasNext());
            } catch (final Throwable e) {
                outcome.set(e);
            }
        });
        scanner.setDaemon(true);
        scanner.start();

        stream.close();
        scanner.join(10_000);

        assertFalse(scanner.isAlive(), "the walk over the endless cycle did not notice the close");
        assertEquals(Boolean.FALSE, outcome.get());
        assertFalse(iter.hasNext());
    }

    // ---- unchanged while nothing is closed --------------------------------------------------------------------------

    @Test
    public void testIntersection_longUnmatchedRunsAndWalksUnchanged() {
        final int n = 20_000;
        final List<Integer> c = Arrays.asList(19_999, 0, 5_000, 5_000, 12_345, -1);
        final int[] expected = { 0, 5_000, 12_345, 19_999 };

        final AtomicLong reads = new AtomicLong();
        assertArrayEquals(expected, IntStream.of(counting(reads, n)).intersection(c).toArray());
        assertEquals(n, reads.get());

        // the rest of the source after the last possible match is still read, and upstream callbacks still run for it
        final AtomicLong readsAfterLastMatch = new AtomicLong();
        final IntList seen = new IntList();
        assertArrayEquals(new int[] { 7 }, IntStream.of(counting(readsAfterLastMatch, n)).onEach(seen::add).intersection(Arrays.asList(7)).toArray());
        assertEquals(n, readsAfterLastMatch.get());
        assertEquals(n, seen.size());
        assertEquals(n - 1, seen.get(n - 1));

        // nothing to match at all: the whole source is still read
        final AtomicLong readsNothing = new AtomicLong();
        assertEquals(0, IntStream.of(counting(readsNothing, n)).intersection(new ArrayList<>()).count());
        assertEquals(n, readsNothing.get());

        final AtomicLong readsMultiset = new AtomicLong();
        assertArrayEquals(new int[] { 1_024, 2_048, 4_096 },
                IntStream.of(counting(readsMultiset, 3 * 1_024 + 4_097)).intersection(new Multiset<>(Arrays.asList(4_096, 2_048, 1_024))).toArray());
        assertEquals(3 * 1_024 + 4_097, readsMultiset.get());

        // array-backed: the rest is still skipped in one step
        assertArrayEquals(new int[] { 2, 3 }, IntStream.of(new int[] { 1, 2, 3, 4, 5 }).intersection(Arrays.asList(3, 2)).toArray());
        assertArrayEquals(new int[] { 2, 3 }, IntStream.range(0, 10_000).intersection(Arrays.asList(3, 2)).toArray());
    }
}
