package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G31 (AbstractDoubleStream, IteratorDoubleStream).
 *
 * <p>G31-1: {@code intersection(Collection)} of a double stream scans its source without emitting while no element
 * matches, and once nothing can match any more (every occurrence matched, or no {@code Double} in the collection) it
 * consumes the rest of the source by bulk advance. Neither scan ever looked at close(): a reader thread of a downstream
 * {@code buffered()} or parallel stage inside such a scan of an endless source read on for ever after close(), and a
 * close() on the consuming thread was ignored by the next hasNext() (which consumed the whole rest of the source). Both
 * scans now stop once the stream is closed - within 1,024 rejected elements, or after the current part of 1,024
 * elements of the rest (a failure-atomic source is still skipped by one advance) - as filter() and the object stream's
 * intersection (built on filter) do, and as CHANGES 73 states for the primitive streams; the source is not asked again
 * after that (the same shape as G22-1 for IntStream).</p>
 *
 * <p>G31-3: {@code difference(Collection)} and {@code symmetricDifference(Collection)} scan without emitting while they
 * remove source elements against the collection's counts. The run is bounded by those counts, but a Multiset can make
 * them huge, and the scan never looked at close() either: it now stops within 1,024 removed elements once the stream is
 * closed, in the same shape.</p>
 */
public class DeepReview20261204G31Test extends TestBase {

    /** A counting source that a test can end, so that a scan that ignores close() (the old defect) does not outlive it. */
    private interface Endable {
        long pulled();

        void stop();
    }

    /**
     * An endless source of 1.0 whose bulk advance skips without reading (as cycled() once its first round is cached):
     * failure-atomic, and never exhausted by any advance. Counts its reads and advances.
     */
    private static final class EndlessAtomic extends DoubleIteratorEx implements Endable {
        private final AtomicLong pulled = new AtomicLong();
        private volatile boolean stopped = false;

        @Override
        public boolean hasNext() {
            return !stopped;
        }

        @Override
        public double nextDouble() {
            pulled.incrementAndGet();
            return 1.0;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                pulled.incrementAndGet();
            }
        }

        @Override
        public long pulled() {
            return pulled.get();
        }

        @Override
        public void stop() {
            stopped = true;
        }
    }

    /** Yields {@code value} until {@code limit} elements have been pulled or {@link #stop()} is called; counts its pulls. */
    private static final class Repeat extends DoubleIterator implements Endable {
        private final double value;
        private final long limit;
        private final AtomicLong pulled = new AtomicLong();
        private volatile boolean stopped = false;

        Repeat(final double value, final long limit) {
            this.value = value;
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return !stopped && pulled.get() < limit;
        }

        @Override
        public double nextDouble() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }

            pulled.incrementAndGet();
            return value;
        }

        @Override
        public long pulled() {
            return pulled.get();
        }

        /** Ends the source, so that a scan that ignores close() (the old defect) does not outlive its test. */
        @Override
        public void stop() {
            stopped = true;
        }
    }

    /** A plain (non failure-atomic) source: {@code head}, then {@code value} until {@code limit} elements in all. */
    private static DoubleIterator headThenRepeat(final double[] head, final Repeat rest) {
        return new DoubleIterator() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < head.length || rest.hasNext();
            }

            @Override
            public double nextDouble() {
                return idx < head.length ? head[idx++] : rest.nextDouble();
            }
        };
    }

    /**
     * Runs hasNext() of {@code intersection(c)} on a second thread over an endless source of 1.0, closes the stream from
     * this thread, and requires the scan to stop and report the end.
     *
     * @param firstMatches whether the first source element is taken by next() before the scan (then the rest of the
     *        source is the one that can no longer match)
     */
    private static void assertIntersectionStopsAfterCloseFromAnotherThread(final String stage, final Collection<?> c, final boolean firstMatches)
            throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread(stage, s -> s.intersection(c), firstMatches);
    }

    private static void assertScanStopsAfterCloseFromAnotherThread(final String stage, final Function<DoubleStream, DoubleStream> op,
            final boolean firstMatches) throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread(stage, op, firstMatches, false);
    }

    /**
     * Runs hasNext() of {@code op}'s stage on a second thread over an endless source of 1.0 that the stage reads without
     * returning anything, closes the stream from this thread, and requires the scan to stop, report the end and not ask
     * the source again.
     *
     * @param failureAtomic whether the source is an {@link EndlessAtomic} (a bulk advance never exhausts it) instead of a
     *        plain iterator
     */
    private static void assertScanStopsAfterCloseFromAnotherThread(final String stage, final Function<DoubleStream, DoubleStream> op,
            final boolean firstMatches, final boolean failureAtomic) throws InterruptedException {
        final DoubleIterator rawSource = failureAtomic ? new EndlessAtomic() : new Repeat(1.0, Long.MAX_VALUE);
        final Endable source = (Endable) rawSource;
        final DoubleStream stream = op.apply(new IteratorDoubleStream(rawSource));
        final DoubleIteratorEx iter = stream.iteratorEx();

        if (firstMatches) {
            assertEquals(1.0, iter.nextDouble(), stage);
        }

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Object> outcome = new AtomicReference<>();
        final Thread scanner = new Thread(() -> {
            started.countDown();

            try {
                outcome.set(iter.hasNext());
            } catch (final Throwable e) {
                outcome.set(e);
            } finally {
                done.countDown();
            }
        }, "G31-scan-" + stage);
        scanner.setDaemon(true);

        try {
            scanner.start();
            assertTrue(started.await(60, TimeUnit.SECONDS), stage + ": the scanner thread never started");

            stream.close();

            // Whether the close() came before or during the scan, the scan ends within one check interval or part.
            assertTrue(done.await(20, TimeUnit.SECONDS), stage + ": the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), stage + ": a closed stage reports no further element");

            final long pulledWhenStopped = source.pulled();
            assertFalse(iter.hasNext());
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was asked again after the close had been seen");
        } finally {
            source.stop();
            stream.close();
        }
    }

    @Test
    public void g31_1_intersectionScanStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertIntersectionStopsAfterCloseFromAnotherThread("no match", Arrays.asList(2d), false);
        assertScanStopsAfterCloseFromAnotherThread("no match, failure-atomic source", s -> s.intersection(Arrays.asList(2d)), false, true);
    }

    @Test
    public void g31_1_intersectionRestStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertIntersectionStopsAfterCloseFromAnotherThread("after the last match", Arrays.asList(1d), true);
        assertIntersectionStopsAfterCloseFromAnotherThread("no Double in c", Arrays.asList("x", 1), false);
    }

    // An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last match
    // re-checks the close after each advance as well (as G35 for FloatStream).
    @Test
    public void g31_1_intersectionWalkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("after the last match, failure-atomic source", s -> s.intersection(Arrays.asList(1d)), true, true);
        assertScanStopsAfterCloseFromAnotherThread("empty c, failure-atomic source", s -> s.intersection(Collections.emptyList()), false, true);
    }

    // The same with cycled(): the walk after the only match advances the endless cycle. Run on a daemon thread, as it never
    // ended before (r175), whether the close came before the walk or while it ran.
    @Test
    public void g31_1_intersectionWalkOverCycledStopsOnClose() throws InterruptedException {
        final DoubleStream stream = DoubleStream.of(1d, 2d).cycled().intersection(Arrays.asList(1d));
        final DoubleIteratorEx iter = stream.iteratorEx();

        assertEquals(1d, iter.nextDouble());

        final AtomicReference<Object> outcome = new AtomicReference<>();
        final Thread scanner = new Thread(() -> {
            try {
                outcome.set(iter.hasNext());
            } catch (final Throwable e) {
                outcome.set(e);
            }
        }, "G31-cycled-walk");
        scanner.setDaemon(true);
        scanner.start();

        stream.close();
        scanner.join(20_000);

        assertFalse(scanner.isAlive(), "the walk over the endless cycle did not notice the close");
        assertEquals(Boolean.FALSE, outcome.get());
        assertFalse(iter.hasNext());
    }

    /** A close() on the consuming thread between two elements: the next hasNext() reads at most one check interval more. */
    @Test
    public void g31_1_intersectionStopsAfterCloseOnTheSameThread() {
        // the scan for a further match
        Repeat rest = new Repeat(1.0, 100_000);
        DoubleStream stream = new IteratorDoubleStream(headThenRepeat(new double[] { 1, 2 }, rest)).intersection(Arrays.asList(2d, 2d));
        DoubleIteratorEx iter = stream.iteratorEx();
        assertEquals(2.0, iter.nextDouble());
        stream.close();
        assertFalse(iter.hasNext()); // r175: read on to the end of the source
        final long pulledWhenStopped = rest.pulled();
        assertTrue(pulledWhenStopped <= 1024, "pulled after close(): " + pulledWhenStopped);
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertFalse(iter.hasNext());
        assertEquals(pulledWhenStopped, rest.pulled(), "the source was asked again after the scan had stopped");

        // the rest of the source after the last possible match
        rest = new Repeat(1.0, 100_000);
        stream = new IteratorDoubleStream(headThenRepeat(new double[] { 1, 2 }, rest)).intersection(Arrays.asList(2d));
        iter = stream.iteratorEx();
        assertEquals(2.0, iter.nextDouble());
        stream.close();
        assertFalse(iter.hasNext()); // r175: walked the remaining 100,000 elements
        assertTrue(rest.pulled() <= 1024, "pulled after close(): " + rest.pulled());
        assertFalse(iter.hasNext());
        assertTrue(rest.pulled() <= 1024, "the source was asked again after the walk had stopped: " + rest.pulled());

        // no Double in the collection: the whole source is the rest
        rest = new Repeat(1.0, 100_000);
        stream = new IteratorDoubleStream(rest).intersection(Arrays.asList("1.0"));
        iter = stream.iteratorEx();
        stream.close();
        assertFalse(iter.hasNext());
        assertTrue(rest.pulled() <= 1024, "pulled after close(): " + rest.pulled());

        // a close() from an upstream callback stops the scan too
        final Repeat source = new Repeat(1.0, 100_000);
        final DoubleStream[] self = new DoubleStream[1];
        final long[] seen = { 0 };
        self[0] = new IteratorDoubleStream(source).onEach(d -> {
            if (++seen[0] == 10) {
                self[0].close();
            }
        }).intersection(Arrays.asList(2d));
        assertFalse(self[0].iteratorEx().hasNext()); // r175: read all 100,000 elements
        assertTrue(source.pulled() <= 10 + 1024, "pulled: " + source.pulled());
    }

    /**
     * G31-3: difference(..) and symmetricDifference(..) remove at most as many source elements as c holds, but a Multiset
     * with large counts made them read that many after close(): they now stop within 1,024 removed elements, as filter()
     * and Stream.difference(..) do (CHANGES 73), and do not ask the source again.
     */
    @Test
    public void g31_3_differenceAndSymmetricDifferenceStopAfterCloseOnTheSameThread() {
        final Multiset<Double> many = new Multiset<>();
        many.add(1d, 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final String stage = symmetric ? "symmetricDifference" : "difference";
            final Repeat source = new Repeat(1.0, 300_000);
            final IteratorDoubleStream upstream = new IteratorDoubleStream(source);
            final DoubleStream stream = symmetric ? upstream.symmetricDifference(many) : upstream.difference(many);
            final DoubleIteratorEx iter = stream.iteratorEx();
            stream.close();

            assertFalse(iter.hasNext(), stage); // r175: removed 100,000 elements and returned the next one
            final long pulledWhenStopped = source.pulled();
            assertTrue(pulledWhenStopped <= 1024, stage + ": pulled after close(): " + pulledWhenStopped);
            assertFalse(iter.hasNext(), stage);
            assertThrows(NoSuchElementException.class, iter::nextDouble, stage);
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was asked again after the close had been seen");
        }
    }

    @Test
    public void g31_3_differenceAndSymmetricDifferenceStopAfterCloseFromAnotherThread() throws InterruptedException {
        final Multiset<Double> huge = new Multiset<>();
        huge.add(1d, Integer.MAX_VALUE);

        // r175: the reader removed up to Integer.MAX_VALUE elements after close() before it returned one
        assertScanStopsAfterCloseFromAnotherThread("difference", s -> s.difference(huge), false);
        assertScanStopsAfterCloseFromAnotherThread("symmetricDifference", s -> s.symmetricDifference(huge), false);
    }

    /** difference(..) and symmetricDifference(..) across runs of removed elements longer than a check interval. */
    @Test
    public void g31_differenceAndSymmetricDifferenceAcrossLongRuns() {
        final double[] data = new double[5000];
        Arrays.fill(data, 1);
        data[4000] = 2;
        final Multiset<Double> c = new Multiset<>();
        c.add(1d, 3000);

        final double[] expected = new double[2000];
        Arrays.fill(expected, 1);
        expected[1000] = 2;
        assertArrayEquals(expected, new IteratorDoubleStream(DoubleIterator.of(data)).difference(c).toArray());
        assertArrayEquals(expected, DoubleStream.of(data).difference(c).toArray());

        c.add(3d, 2);
        final double[] expectedSym = Arrays.copyOf(expected, 2002);
        expectedSym[2000] = 3;
        expectedSym[2001] = 3;
        assertArrayEquals(expectedSym, new IteratorDoubleStream(DoubleIterator.of(data)).symmetricDifference(c).toArray());
        assertArrayEquals(expectedSym, DoubleStream.of(data).symmetricDifference(c).toArray());
        assertArrayEquals(new double[] { 1, 2, 3, 0 }, DoubleStream.of(1, 2, 4).symmetricDifference(Arrays.asList(4d, 3d, null)).toArray());
    }

    /** Results are unchanged: matches after long runs of non-matching elements, and the whole rest is still consumed. */
    @Test
    public void g31_1_intersectionResultsAcrossLongScansAndParts() {
        // matches separated by more than one check interval of non-matching elements
        final double[] source = new double[5000];
        Arrays.fill(source, 7);
        source[0] = 1;
        source[2048] = 2;
        source[4999] = 1;
        assertArrayEquals(new double[] { 1, 2, 1 }, new IteratorDoubleStream(DoubleIterator.of(source)).intersection(Arrays.asList(1d, 2d, 1d, 9d)).toArray());
        assertArrayEquals(new double[] { 1, 2, 1 }, DoubleStream.of(source).intersection(Arrays.asList(1d, 2d, 1d, 9d)).toArray());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.of(source).intersection(Arrays.asList(2d, 1d)).toArray());

        final Multiset<Double> multiset = new Multiset<>();
        multiset.add(7d, 3);
        multiset.add(2d);
        assertArrayEquals(new double[] { 7, 7, 7, 2 }, new IteratorDoubleStream(DoubleIterator.of(source)).intersection(multiset).toArray());

        // the rest after the last possible match: a plain source is read in parts of 1,024 elements, and every element
        // still reaches the upstream stages, as before
        final long size = 3 * 1024 + 5000;
        final Repeat rest = new Repeat(1.0, size);
        final AtomicLong seenUpstream = new AtomicLong();
        assertArrayEquals(new double[] { 1 },
                new IteratorDoubleStream(rest).onEach(d -> seenUpstream.incrementAndGet()).intersection(Collections.singletonList(1d)).toArray());
        assertEquals(size, rest.pulled());
        assertEquals(size, seenUpstream.get());

        // a failure-atomic source is still skipped by one advance(..) call
        final int[] advanceCalls = { 0 };
        final DoubleIteratorEx atomic = new DoubleIteratorEx() {
            private final double[] a = source;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < a.length;
            }

            @Override
            public double nextDouble() {
                if (cursor >= a.length) {
                    throw new NoSuchElementException();
                }

                return a[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;

                if (n > 0) {
                    cursor = n >= a.length - cursor ? a.length : cursor + (int) n;
                }
            }
        };
        assertArrayEquals(new double[] { 1, 2 }, new IteratorDoubleStream(atomic).intersection(Arrays.asList(2d, 1d)).toArray());
        assertEquals(1, advanceCalls[0]);

        // a JDK source: the elements read through its iterator still pass its peek(..) stage
        final AtomicLong peeked = new AtomicLong();
        assertArrayEquals(new double[] { 2 },
                DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4, 5).peek(d -> peeked.incrementAndGet()))
                        .intersection(Arrays.asList(2d))
                        .toArray());
        assertEquals(5, peeked.get());

        final Repeat none = new Repeat(1.0, 3000);
        assertEquals(0, new IteratorDoubleStream(none).intersection(Arrays.asList("1.0")).count());
        assertEquals(3000, none.pulled());

        // element-wise traversal: the end is reported once the source is used up, and stays reported
        final DoubleIteratorEx iter = new IteratorDoubleStream(DoubleIterator.of(5, 1, 5, 5)).intersection(Arrays.asList(5d)).iteratorEx();
        assertEquals(5, iter.nextDouble());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
    }
}
