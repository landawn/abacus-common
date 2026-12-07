package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G27 (AbstractLongStream, IteratorLongStream).
 *
 * <p>intersection, difference and symmetricDifference of a LongStream scan their source without returning an element (an
 * unmatched or a removed run, the walk over the rest of the source after the last possible match of intersection).
 * Like filter, dropWhile and mapPartial since round 19 of the 2026-11-30 review (and so Stream.intersection/difference,
 * built on filter, and Stream.symmetricDifference), these scans now stop once the stream is closed, checking once per
 * 1,024 elements read without returning one (difference and symmetricDifference: once per 1,024 removed elements): a
 * reader thread of a downstream buffered() or parallel stage inside such a scan of an endless source (of a run as long as
 * c's counts) read on after close(). They then release their state and do not ask the source again (as
 * IntStream.intersection, G22; intersection in G35's shape, which also stops the walk over an endless failure-atomic
 * source such as cycled()). debounce, which has the same problem, is fixed for all streams by one coordinator patch and
 * is not tested here.
 */
public class DeepReview20261204G27Test extends TestBase {

    private static final long INTERVAL = StreamBase.SCAN_CLOSED_CHECK_INTERVAL;

    /** A plain (not failure-atomic) source of {@code 0, 1, 2, ...} below {@code size} that counts its reads. */
    private static LongIterator counting(final AtomicLong reads, final long size) {
        return new LongIterator() {
            private long i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public long nextLong() {
                reads.incrementAndGet();
                return i++;
            }
        };
    }

    private static List<Long> range(final long fromInclusive, final long toExclusive) {
        final List<Long> list = new ArrayList<>((int) (toExclusive - fromInclusive));

        for (long i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    // ---- an iterator obtained before close() -------------------------------------------------------------------------

    /**
     * Takes the first element (0), closes the stream, and checks that the scan for the next one stops within 1,024
     * reads; when {@code latched}, also that the source is not read again.
     */
    @SuppressWarnings("deprecation")
    private static void assertStopsAfterClose(final Function<LongStream, LongStream> stage, final boolean latched) {
        final AtomicLong reads = new AtomicLong();
        final LongStream stream = stage.apply(LongStream.of(counting(reads, 100_000)));
        final LongIterator iter = stream.iterator();

        assertEquals(0L, iter.nextLong());
        stream.close();

        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= 1 + INTERVAL, "reads: " + readsWhenStopped);

        if (latched) {
            assertFalse(iter.hasNext());
            assertEquals(readsWhenStopped, reads.get(), "the source was read again after the scan had stopped");
        }
    }

    // r175: read on to 99,999 and returned it.
    @Test
    public void testIntersection_scanWithoutMatchStopsAfterClose() {
        assertStopsAfterClose(s -> s.intersection(Arrays.asList(0L, 99_999L)), true);
    }

    // r175: walked the remaining 99,999 elements.
    @Test
    public void testIntersection_walkAfterLastMatchStopsAfterClose() {
        assertStopsAfterClose(s -> s.intersection(Arrays.asList(0L)), true);
    }

    // r175: read the 49,999 removed elements after close() and returned 50,000.
    @Test
    public void testDifference_removedRunStopsAfterClose() {
        assertStopsAfterClose(s -> s.difference(range(1, 50_000)), true);
    }

    // r175: read the 49,999 removed elements after close() and returned 50,000.
    @Test
    public void testSymmetricDifference_removedRunStopsAfterClose() {
        assertStopsAfterClose(s -> s.symmetricDifference(range(1, 50_000)), true);
    }

    /** {@code size} times the value 1, counting its reads. */
    private static LongIterator countingOnes(final AtomicLong reads, final long size) {
        return new LongIterator() {
            private long i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public long nextLong() {
                reads.incrementAndGet();
                i++;
                return 1L;
            }
        };
    }

    // G31's case: a Multiset with a large count. r175: close() then hasNext() read 100,001 elements and returned true.
    @Test
    @SuppressWarnings("deprecation")
    public void testDifferenceAndSymmetricDifference_largeMultisetCountStopsAfterClose() {
        final Multiset<Long> ones = new Multiset<>();
        ones.add(1L, 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final AtomicLong reads = new AtomicLong();
            final LongStream source = LongStream.of(countingOnes(reads, 300_000));
            final LongStream stream = symmetric ? source.symmetricDifference(ones) : source.difference(ones);
            final LongIterator iter = stream.iterator();
            stream.close();

            assertFalse(iter.hasNext(), "symmetric: " + symmetric);
            final long readsWhenStopped = reads.get();
            assertTrue(readsWhenStopped <= INTERVAL, "symmetric: " + symmetric + ", reads: " + readsWhenStopped);
            assertFalse(iter.hasNext());
            assertEquals(readsWhenStopped, reads.get(), "the source was read again after the scan had stopped");
        }

        // unchanged while nothing is closed
        final AtomicLong reads = new AtomicLong();
        assertEquals(200_000, LongStream.of(countingOnes(reads, 300_000)).difference(ones).count());
        assertEquals(300_000, reads.get());
        assertEquals(200_000, LongStream.of(countingOnes(new AtomicLong(), 300_000)).symmetricDifference(ones).count());
        assertEquals(List.of(1L, 1L), LongStream.of(countingOnes(new AtomicLong(), 100_002)).difference(ones).toList());
        assertEquals(List.of(1L, 1L), LongStream.of(countingOnes(new AtomicLong(), 100_002)).symmetricDifference(ones).toList());
        assertEquals(99_998, LongStream.of(countingOnes(new AtomicLong(), 2)).symmetricDifference(ones).count()); // rest of c emitted
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_closeFromAnUpstreamCallbackStopsTheScan() {
        final AtomicLong reads = new AtomicLong();
        final AtomicReference<LongStream> self = new AtomicReference<>();
        final LongStream stream = LongStream.of(counting(reads, 100_000)).onEach(x -> {
            if (x == 10) {
                self.get().close();
            }
        }).intersection(Arrays.asList(99_999L));
        self.set(stream);

        // r175: read all 100,000 elements and found 99,999
        assertFalse(stream.iterator().hasNext());
        assertTrue(reads.get() <= 11 + INTERVAL, "reads: " + reads.get());
    }

    // An element that hasNext() reported before close() is still returned, as for filter; the scan for the next one stops.
    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_elementFoundBeforeCloseIsStillReturned() {
        final LongStream stream = LongStream.of(counting(new AtomicLong(), 100_000)).intersection(Arrays.asList(0L, 99_999L));
        final LongIterator iter = stream.iterator();
        assertTrue(iter.hasNext());
        stream.close();
        assertEquals(0L, iter.nextLong());
        assertFalse(iter.hasNext());
    }

    // ---- a scan on another thread than the one that closes ---------------------------------------------------------

    /**
     * An endless source of 1s; it ends only when the test tells it to, so that a scan that missed the close ends too.
     * {@code failureAtomic} makes it a source with a bulk advance that skips without reading (as cycled() once its
     * first round is cached), which a bulk advance never exhausts.
     */
    private static final class EndlessOnes extends LongIteratorEx {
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
        public long nextLong() {
            pulled();
            return 1L;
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
    private static void assertScanStopsOnCloseFromAnotherThread(final Function<LongStream, LongStream> stage, final int elementsToTakeFirst,
            final boolean failureAtomic) throws InterruptedException {
        final EndlessOnes source = new EndlessOnes(failureAtomic);
        final LongStream stream = stage.apply(LongStream.of(source));

        try {
            final LongIterator iter = stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                assertEquals(1L, iter.nextLong());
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
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Arrays.asList(2L, 3L)), 0, false); // nothing ever matches
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Arrays.asList(2L, 3L)), 0, true);
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Arrays.asList(1L)), 1, false); // walks the rest after the only match
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Collections.emptyList()), 0, false); // walks from the start
    }

    // (from G35) An endless source whose bulk advance skips without reading is never exhausted by it: the walk after
    // the last match re-checks the close after each advance as well.
    @Test
    public void testIntersection_walkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Arrays.asList(1L)), 1, true);
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(Collections.emptyList()), 0, true);
    }

    // (from G35) The same with cycled(): the walk after the only match advances the endless cycle. Run on a daemon
    // thread, as it never ended before (r175), whether the close came before the walk or while it ran.
    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        final LongStream stream = LongStream.of(1L, 2L).cycled().intersection(Arrays.asList(1L));
        final LongIterator iter = stream.iterator();

        assertEquals(1L, iter.nextLong());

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

    @Test
    public void testDifferenceAndSymmetricDifference_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        final Multiset<Long> manyOnes = new Multiset<>();
        manyOnes.add(1L, Integer.MAX_VALUE); // removes the first 2^31 - 1 elements of the endless source

        assertScanStopsOnCloseFromAnotherThread(s -> s.difference(manyOnes), 0, false);
        assertScanStopsOnCloseFromAnotherThread(s -> s.symmetricDifference(manyOnes), 0, false);
    }

    // ---- unchanged while nothing is closed --------------------------------------------------------------------------

    @Test
    public void testLongRunsUnchanged() {
        final long n = 20_000;

        final AtomicLong reads = new AtomicLong();
        assertEquals(List.of(0L, 5_000L, 12_345L, 19_999L),
                LongStream.of(counting(reads, n)).intersection(Arrays.asList(19_999L, 0L, 5_000L, 5_000L, 12_345L, -1L)).toList());
        assertEquals(n, reads.get());

        // the rest of the source after the last possible match is still read, and upstream callbacks still run for it
        final AtomicLong readsAfterLastMatch = new AtomicLong();
        final LongList seen = new LongList();
        assertEquals(List.of(7L), LongStream.of(counting(readsAfterLastMatch, n)).onEach(seen::add).intersection(Arrays.asList(7L)).toList());
        assertEquals(n, readsAfterLastMatch.get());
        assertEquals(n, seen.size());
        assertEquals(n - 1, seen.get((int) n - 1));

        // nothing to match at all: the whole source is still read
        final AtomicLong readsNothing = new AtomicLong();
        assertEquals(0, LongStream.of(counting(readsNothing, n)).intersection(new ArrayList<>()).count());
        assertEquals(n, readsNothing.get());

        final Multiset<Long> ms = new Multiset<>();
        ms.add(7L, 3);
        ms.add(15_000L, 2);
        assertEquals(List.of(7L, 7L, 7L, 15_000L), LongStream.of(7L, 1L, 7L, 7L, 7L).append(LongStream.range(8, 20_000)).intersection(ms).toList());

        // array-backed and mapped: the rest is still skipped
        final long[] array = LongStream.range(0, 20_000).toArray();
        assertEquals(List.of(3L, 17_000L), LongStream.of(array).intersection(Arrays.asList(17_000L, 3L)).toList());
        assertEquals(List.of(4L, 17_001L), LongStream.of(array).map(x -> x + 1).intersection(Arrays.asList(17_001L, 4L)).toList());
        assertEquals(2, LongStream.of(array).map(x -> x).intersection(Arrays.asList(17_000L, 3L)).count());

        final AtomicLong readsDifference = new AtomicLong();
        assertEquals(5_000, LongStream.of(counting(readsDifference, n)).difference(range(0, 15_000)).count());
        assertEquals(n, readsDifference.get());
        assertEquals(List.of(15_000L, 15_001L), LongStream.of(counting(new AtomicLong(), 15_002)).difference(range(0, 15_000)).toList());

        final List<Long> expected = new ArrayList<>(range(0, 10_000));
        expected.addAll(range(20_000, 30_000));
        assertEquals(expected, LongStream.of(counting(new AtomicLong(), n)).symmetricDifference(range(10_000, 30_000)).toList());

        final AtomicLong readsDebounce = new AtomicLong();
        assertEquals(List.of(4_999L), LongStream.of(counting(readsDebounce, 5_000)).debounce(Duration.ofSeconds(1000)).toList());
        assertEquals(5_000, readsDebounce.get());
    }
}
