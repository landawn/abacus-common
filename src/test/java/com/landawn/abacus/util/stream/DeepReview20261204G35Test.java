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
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G35 (AbstractFloatStream, IteratorFloatStream).
 *
 * <p>FloatStream.intersection(c) (as G22-1 for IntStream): the scan over elements that do not match, and the walk over
 * the rest of the source after the last possible match, stop once the stream is closed - as Stream.intersection (built
 * on filter) does since round 19 of the 2026-11-30 review. They read an endless source for ever after close() before.
 */
public class DeepReview20261204G35Test extends TestBase {

    /** A plain (not failure-atomic) source of {@code 0, 1, 2, ...} below {@code size} that counts its reads. */
    private static FloatIterator counting(final AtomicLong reads, final int size) {
        return new FloatIterator() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public float nextFloat() {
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
        final FloatStream stream = FloatStream.of(counting(reads, 100_000)).intersection(Arrays.asList(0f, 99_999f));
        final FloatIterator iter = stream.iterator();

        assertEquals(0f, iter.nextFloat(), 0f);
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
        final FloatStream stream = FloatStream.of(counting(reads, 100_000)).intersection(Arrays.asList(0f));
        final FloatIterator iter = stream.iterator();

        assertEquals(0f, iter.nextFloat(), 0f);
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
        final AtomicReference<FloatStream> self = new AtomicReference<>();
        final FloatStream stream = FloatStream.of(counting(reads, 100_000)).onEach(x -> {
            if (x == 10f) {
                self.get().close();
            }
        }).intersection(Arrays.asList(99_999f));
        self.set(stream);

        // r175: read all 100,000 elements and found 99,999
        assertFalse(stream.iterator().hasNext());
        assertTrue(reads.get() <= 11 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + reads.get());
    }

    // ---- a scan on another thread than the one that closes ---------------------------------------------------------

    /**
     * An endless source of 1s; it ends only when the test tells it to, so that a scan that missed the close ends too.
     * {@code failureAtomic} makes it a source with a bulk advance that skips without reading (as cycled() once its
     * first round is cached), which a bulk advance never exhausts.
     */
    private static final class EndlessOnes extends FloatIteratorEx {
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
        public float nextFloat() {
            pulled();
            return 1f;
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

    private static void assertScanStopsOnCloseFromAnotherThread(final Collection<?> c, final int elementsToTakeFirst, final boolean failureAtomic)
            throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.intersection(c), elementsToTakeFirst, failureAtomic);
    }

    @SuppressWarnings("deprecation")
    private static void assertScanStopsOnCloseFromAnotherThread(final Function<FloatStream, FloatStream> op, final int elementsToTakeFirst,
            final boolean failureAtomic) throws InterruptedException {
        final EndlessOnes source = new EndlessOnes(failureAtomic);
        final FloatStream stream = op.apply(FloatStream.of(source));

        try {
            final FloatIterator iter = stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                assertEquals(1f, iter.nextFloat(), 0f);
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
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(2f, 3f), 0, false); // nothing ever matches
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(2f, 3f), 0, true);
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(1f), 1, false); // walks the rest after the only match
        assertScanStopsOnCloseFromAnotherThread(Collections.emptyList(), 0, false); // walks from the start
    }

    // An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last
    // match re-checks the close after each advance as well.
    @Test
    public void testIntersection_walkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(Arrays.asList(1f), 1, true);
        assertScanStopsOnCloseFromAnotherThread(Collections.emptyList(), 0, true);
    }

    // The same with cycled(): the walk after the only match advances the endless cycle. Run on a daemon thread, as it
    // never ended before (r175), whether the close came before the walk or while it ran.
    @Test
    @SuppressWarnings("deprecation")
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        final FloatStream stream = FloatStream.of(1f, 2f).cycled().intersection(Arrays.asList(1f));
        final FloatIterator iter = stream.iterator();

        assertEquals(1f, iter.nextFloat(), 0f);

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
        final List<Float> c = Arrays.asList(19_999f, 0f, 5_000f, 5_000f, 12_345f, -1f);
        final float[] expected = { 0f, 5_000f, 12_345f, 19_999f };

        final AtomicLong reads = new AtomicLong();
        assertArrayEquals(expected, FloatStream.of(counting(reads, n)).intersection(c).toArray());
        assertEquals(n, reads.get());

        // the rest of the source after the last possible match is still read, and upstream callbacks still run for it
        final AtomicLong readsAfterLastMatch = new AtomicLong();
        final FloatList seen = new FloatList();
        assertArrayEquals(new float[] { 7f }, FloatStream.of(counting(readsAfterLastMatch, n)).onEach(seen::add).intersection(Arrays.asList(7f)).toArray());
        assertEquals(n, readsAfterLastMatch.get());
        assertEquals(n, seen.size());
        assertEquals(n - 1, seen.get(n - 1), 0f);

        // nothing to match at all: the whole source is still read
        final AtomicLong readsNothing = new AtomicLong();
        assertEquals(0, FloatStream.of(counting(readsNothing, n)).intersection(new ArrayList<>()).count());
        assertEquals(n, readsNothing.get());

        final AtomicLong readsMultiset = new AtomicLong();
        assertArrayEquals(new float[] { 1_024f, 2_048f, 4_096f },
                FloatStream.of(counting(readsMultiset, 3 * 1_024 + 4_097)).intersection(new Multiset<>(Arrays.asList(4_096f, 2_048f, 1_024f))).toArray());
        assertEquals(3 * 1_024 + 4_097, readsMultiset.get());

        // array-backed: the rest is still skipped in one step
        assertArrayEquals(new float[] { 2f, 3f }, FloatStream.of(new float[] { 1f, 2f, 3f, 4f, 5f }).intersection(Arrays.asList(3f, 2f)).toArray());
        assertArrayEquals(new float[] { 2f, 3f }, IntStream.range(0, 10_000).asFloatStream().intersection(Arrays.asList(3f, 2f)).toArray());
        // a finite cycle: the walk ends with the cycle
        assertArrayEquals(new float[] { 1f, 2f, 1f }, FloatStream.of(1f, 2f).cycled(3).intersection(Arrays.asList(2f, 1f, 1f)).toArray());
    }

    // ---- difference(c) / symmetricDifference(c) (from G31): the removal of source elements against c's counts ----------

    /** A plain (not failure-atomic) source of {@code size} copies of {@code value} that counts its reads. */
    private static FloatIterator constant(final AtomicLong reads, final int size, final float value) {
        return new FloatIterator() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public float nextFloat() {
                reads.incrementAndGet();
                i++;
                return value;
            }
        };
    }

    private static Multiset<Float> ones(final int count) {
        final Multiset<Float> ms = new Multiset<>();
        ms.add(1f, count);
        return ms;
    }

    @SuppressWarnings("deprecation")
    private static void assertRemovalStopsAfterClose(final Function<FloatStream, FloatStream> op) {
        final AtomicLong reads = new AtomicLong();
        final FloatStream stream = op.apply(FloatStream.of(constant(reads, 300_000, 1f)));
        final FloatIterator iter = stream.iterator();

        stream.close();

        // r175: removed 100,000 elements, then returned true for the next one
        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + readsWhenStopped);

        assertFalse(iter.hasNext());
        assertEquals(readsWhenStopped, reads.get(), "the source was read again after the removal had stopped");
    }

    @Test
    public void testDifference_removalStopsAfterClose() {
        assertRemovalStopsAfterClose(s -> s.difference(ones(100_000)));
    }

    @Test
    public void testSymmetricDifference_removalStopsAfterClose() {
        // the collection's remaining elements (5f, 5f) are not emitted after the close either
        final Multiset<Float> ms = ones(100_000);
        ms.add(5f, 2);
        assertRemovalStopsAfterClose(s -> s.symmetricDifference(ms));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testDifferenceAndSymmetricDifference_closeFromAnUpstreamCallbackStopsTheRemoval() {
        for (final boolean symmetric : new boolean[] { false, true }) {
            final AtomicLong reads = new AtomicLong();
            final AtomicReference<FloatStream> self = new AtomicReference<>();
            final FloatStream upstream = FloatStream.of(constant(reads, 300_000, 1f)).onEach(x -> {
                if (reads.get() == 10) {
                    self.get().close();
                }
            });
            final FloatStream stream = symmetric ? upstream.symmetricDifference(ones(100_000)) : upstream.difference(ones(100_000));
            self.set(stream);

            // r175: removed 100,000 elements and returned the next one
            assertFalse(stream.iterator().hasNext());
            assertTrue(reads.get() <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "reads: " + reads.get());
        }
    }

    @Test
    public void testDifferenceAndSymmetricDifference_removalStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.difference(ones(Integer.MAX_VALUE)), 0, false);
        assertScanStopsOnCloseFromAnotherThread(s -> s.symmetricDifference(ones(Integer.MAX_VALUE)), 0, false);
    }

    @Test
    public void testDifferenceAndSymmetricDifference_longRemovalRunsUnchanged() {
        final int n = 3_000;
        final float[] source = new float[n + 2];
        Arrays.fill(source, 0, n, 1f);
        source[n] = 2f;
        source[n + 1] = 3f;

        final List<Float> list = new ArrayList<>(Collections.nCopies(2_500, 1f));
        final float[] expectedDifference = new float[502];
        Arrays.fill(expectedDifference, 0, 500, 1f);
        expectedDifference[500] = 2f;
        expectedDifference[501] = 3f;

        for (final Collection<Float> c : Arrays.<Collection<Float>> asList(list, ones(2_500))) {
            final AtomicLong reads = new AtomicLong();
            assertArrayEquals(expectedDifference, FloatStream.of(FloatIterator.of(source)).onEach(x -> reads.incrementAndGet()).difference(c).toArray());
            assertEquals(n + 2, reads.get());
            assertArrayEquals(expectedDifference, FloatStream.of(source).difference(c).toArray());
            assertEquals(502, FloatStream.of(source).difference(c).count());
        }

        // symmetric: the source's own unmatched elements first, then the collection's unmatched ones in its order
        final List<Float> symList = new ArrayList<>(Collections.nCopies(2_500, 1f));
        symList.add(5f);
        symList.add(null);
        symList.add(5f);
        final Multiset<Float> symMultiset = ones(2_500);
        symMultiset.add(5f, 2);

        final float[] expectedFromList = Arrays.copyOf(expectedDifference, 505);
        expectedFromList[502] = 5f;
        expectedFromList[503] = 0f; // a null element of c is emitted as 0
        expectedFromList[504] = 5f;
        final float[] expectedFromMultiset = Arrays.copyOf(expectedDifference, 504);
        expectedFromMultiset[502] = 5f;
        expectedFromMultiset[503] = 5f;

        final AtomicLong reads = new AtomicLong();
        assertArrayEquals(expectedFromList,
                FloatStream.of(FloatIterator.of(source)).onEach(x -> reads.incrementAndGet()).symmetricDifference(symList).toArray());
        assertEquals(n + 2, reads.get());
        assertArrayEquals(expectedFromMultiset, FloatStream.of(source).symmetricDifference(symMultiset).toArray());

        // more occurrences in the source than in c, and a removal run that ends exactly at the end of the source
        assertArrayEquals(new float[0],
                FloatStream.of(FloatIterator.of(new float[2_048])).difference(new ArrayList<>(Collections.nCopies(4_096, 0f))).toArray());
        final float[] fives = new float[2_048];
        Arrays.fill(fives, 5f);
        assertArrayEquals(new float[] { 0f, 0f },
                FloatStream.of(FloatIterator.of(new float[2_050])).symmetricDifference(new ArrayList<>(Collections.nCopies(2_048, 0f))).toArray());
        assertArrayEquals(new float[] { 7f },
                FloatStream.of(FloatIterator.of(fives)).symmetricDifference(new ArrayList<>(Arrays.asList(5f, 7f))).skip(2_047).toArray());
    }
}
