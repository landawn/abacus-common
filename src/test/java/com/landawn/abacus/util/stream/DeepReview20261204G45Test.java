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
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G45 (AbstractByteStream, ArrayByteStream, IteratorByteStream).
 *
 * <p>G45-1 (sibling of G22-1): {@code intersection(Collection)} scans its source without emitting while no element
 * matches, and once nothing can match any more it walks the rest of the source. Neither looked at close(): both now stop
 * once the stream is closed, within 1,024 elements read without a match or after the current part of 1,024 elements of
 * the rest (a failure-atomic source is still skipped by one advance), and the source is not asked again.</p>
 *
 * <p>G45-2 (sibling of G31-3): {@code difference(Collection)} and {@code symmetricDifference(Collection)} remove source
 * elements against the collection's counts without emitting; a Multiset can make that run huge. They now stop within
 * 1,024 removed elements once the stream is closed.</p>
 *
 * <p>G45-3 (sibling of G28-1): {@code appendIfEmpty(Supplier)} of an empty array-backed stream skips the supplied stream
 * resumably, so a retried {@code step(n)} whose gap failed inside the supplied stream finishes that gap.</p>
 *
 * <p>G45-4 (sibling of G23): the bulk {@code toArray()} of {@code asIntStream()} over an array copies on locals; the
 * results are unchanged. ({@code step(n).toArray()} keeps its loop: G23's shape measured slower for {@code byte[]}; its
 * test here guards the unchanged results.)</p>
 */
public class DeepReview20261204G45Test extends TestBase {

    /** Yields {@code value} until {@code limit} elements have been pulled or {@link #stop()} is called; counts its pulls. */
    private static final class Repeat extends ByteIterator {
        private final byte value;
        private final long limit;
        private final AtomicLong pulled = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean stopped = false;

        Repeat(final int value, final long limit) {
            this.value = (byte) value;
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return !stopped && pulled.get() < limit;
        }

        @Override
        public byte nextByte() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }

            if (pulled.incrementAndGet() == 1000) {
                scanning.countDown();
            }

            return value;
        }

        long pulled() {
            return pulled.get();
        }

        /** Ends the source, so that a scan that ignores close() (the old defect) does not outlive its test. */
        void stop() {
            stopped = true;
        }
    }

    /**
     * An endless source of 1s whose bulk advance skips without reading and says so (failure-atomic): an advance never
     * exhausts it. Counts its pulls and advances.
     */
    private static final class EndlessAtomicOnes extends ByteIteratorEx {
        private final AtomicLong calls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        private void recordCall() {
            if (calls.incrementAndGet() == 1000) {
                scanning.countDown();
            }
        }

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public byte nextByte() {
            recordCall();
            return 1;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                recordCall();
            }
        }
    }

    /** A plain (not failure-atomic) source: {@code head}, then the elements of {@code rest}. */
    private static ByteIterator headThenRest(final byte[] head, final ByteIterator rest) {
        return new ByteIterator() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < head.length || rest.hasNext();
            }

            @Override
            public byte nextByte() {
                return idx < head.length ? head[idx++] : rest.nextByte();
            }
        };
    }

    /** A plain (not failure-atomic) source of {@code values}. */
    private static ByteIterator plain(final byte... values) {
        return headThenRest(values, ByteIterator.empty());
    }

    private static byte[] bytes(final int... values) {
        final byte[] a = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (byte) values[i];
        }

        return a;
    }

    private static byte[] filled(final int length, final int value) {
        final byte[] a = new byte[length];
        Arrays.fill(a, (byte) value);
        return a;
    }

    /**
     * Runs hasNext() of {@code op}'s stage on a second thread over an endless source of 1s that the stage reads without
     * returning anything, closes the stream from this thread, and requires the scan to stop, report the end and not ask
     * the source again.
     *
     * @param firstMatches whether the first source element is taken by next() before the scan
     */
    private static void assertScanStopsOnCloseFromAnotherThread(final String stage, final Function<ByteStream, ByteStream> op, final boolean firstMatches)
            throws InterruptedException {
        final Repeat source = new Repeat(1, Long.MAX_VALUE);
        final ByteStream stream = op.apply(ByteStream.of(source));

        try {
            final ByteIteratorEx iter = stream.iteratorEx();

            if (firstMatches) {
                assertTrue(iter.hasNext(), stage);
                assertEquals(1, iter.nextByte(), stage);
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final CountDownLatch done = new CountDownLatch(1);
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext()); // reads the endless source without finding anything to return
                } catch (final Throwable e) {
                    outcome.set(e);
                } finally {
                    done.countDown();
                }
            }, "G45-scan-" + stage);
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(60, TimeUnit.SECONDS), stage + ": the scan did not start");

            stream.close();

            // r175: the scan read the endless source for ever
            assertTrue(done.await(30, TimeUnit.SECONDS), stage + ": the scanning hasNext() did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get(), stage);

            final long pulledWhenStopped = source.pulled();
            assertFalse(iter.hasNext(), stage);
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was read again after the close had been seen");
        } finally {
            source.stop();
            stream.close();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G45-1: intersection(..) stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIntersection_scanWithoutMatchStopsAfterClose() {
        final Repeat rest = new Repeat(1, 100_000);
        final ByteStream stream = ByteStream.of(headThenRest(bytes(1, 2), rest)).intersection(Arrays.asList((byte) 2, (byte) 2));
        final ByteIteratorEx iter = stream.iteratorEx();

        assertEquals(2, iter.nextByte());
        stream.close();

        // r175: read on to the end of the source
        assertFalse(iter.hasNext());
        final long pulledWhenStopped = rest.pulled();
        assertTrue(pulledWhenStopped <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled after close(): " + pulledWhenStopped);
        assertThrows(NoSuchElementException.class, iter::nextByte);
        assertFalse(iter.hasNext());
        assertEquals(pulledWhenStopped, rest.pulled(), "the source was asked again after the scan had stopped");
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsAfterClose() {
        // the rest of the source after the last possible match
        Repeat rest = new Repeat(1, 100_000);
        ByteStream stream = ByteStream.of(headThenRest(bytes(1, 2), rest)).intersection(Arrays.asList((byte) 2));
        ByteIteratorEx iter = stream.iteratorEx();
        assertEquals(2, iter.nextByte());
        stream.close();

        // r175: walked the remaining 100,000 elements
        assertFalse(iter.hasNext());
        final long pulledWhenStopped = rest.pulled();
        assertTrue(pulledWhenStopped <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled after close(): " + pulledWhenStopped);
        assertFalse(iter.hasNext());
        assertEquals(pulledWhenStopped, rest.pulled());

        // no Byte in the collection: the whole source is the rest
        rest = new Repeat(1, 100_000);
        stream = ByteStream.of(rest).intersection(Arrays.asList("1", 1));
        iter = stream.iteratorEx();
        stream.close();
        assertFalse(iter.hasNext());
        assertTrue(rest.pulled() <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled after close(): " + rest.pulled());
    }

    @Test
    public void testIntersection_closeFromAnUpstreamCallbackStopsTheScan() {
        final Repeat source = new Repeat(1, 100_000);
        final ByteStream[] self = new ByteStream[1];
        final long[] seen = { 0 };
        self[0] = ByteStream.of(source).onEach(b -> {
            if (++seen[0] == 10) {
                self[0].close();
            }
        }).intersection(Arrays.asList((byte) 2));

        // r175: read all 100,000 elements
        assertFalse(self[0].iteratorEx().hasNext());
        assertTrue(source.pulled() <= 10 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + source.pulled());
    }

    @Test
    public void testIntersection_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("no match", s -> s.intersection(Arrays.asList((byte) 2, (byte) 3)), false);
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("after the last match", s -> s.intersection(Arrays.asList((byte) 1)), true);
        assertScanStopsOnCloseFromAnotherThread("nothing to match", s -> s.intersection(Collections.emptyList()), false);
    }

    /**
     * An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last match
     * re-checks the close after each advance as well (G35's finding), and the scan without a match stops as on a plain
     * source.
     */
    @Test
    public void testIntersection_overAnEndlessFailureAtomicSourceStopsOnCloseFromAnotherThread() throws InterruptedException {
        for (final Collection<?> c : List.of(Arrays.asList((byte) 1), Collections.emptyList(), Arrays.asList((byte) 2))) {
            final boolean firstMatches = c.contains((byte) 1);
            final EndlessAtomicOnes source = new EndlessAtomicOnes();
            final ByteStream stream = ByteStream.of(source).intersection(c);

            try {
                final ByteIteratorEx iter = stream.iteratorEx();

                if (firstMatches) {
                    assertEquals(1, iter.nextByte());
                }

                final AtomicReference<Object> outcome = new AtomicReference<>();
                final CountDownLatch done = new CountDownLatch(1);
                final Thread scanner = new Thread(() -> {
                    try {
                        outcome.set(iter.hasNext());
                    } catch (final Throwable e) {
                        outcome.set(e);
                    } finally {
                        done.countDown();
                    }
                }, "G45-atomic-" + c);
                scanner.setDaemon(true);
                scanner.start();

                assertTrue(source.scanning.await(60, TimeUnit.SECONDS), c + ": the scan did not start");

                stream.close();

                // r175: the walk advanced the endless source for ever
                assertTrue(done.await(30, TimeUnit.SECONDS), c + ": the scan did not notice the close");
                assertEquals(Boolean.FALSE, outcome.get(), String.valueOf(c));

                final long callsWhenStopped = source.calls.get();
                assertFalse(iter.hasNext());
                assertEquals(callsWhenStopped, source.calls.get(), c + ": the source was asked again after the close had been seen");
            } finally {
                source.ended = true;
                stream.close();
            }
        }
    }

    /** The same with cycled() over an array: the walk after the only match advances the endless cycle (r175: for ever). */
    @Test
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        for (final boolean closeFirst : new boolean[] { true, false }) {
            final ByteStream stream = ByteStream.of(bytes(1, 2)).cycled().intersection(Arrays.asList((byte) 1));
            final ByteIteratorEx iter = stream.iteratorEx();

            assertEquals(1, iter.nextByte());

            if (closeFirst) {
                stream.close();
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final CountDownLatch done = new CountDownLatch(1);
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext());
                } catch (final Throwable e) {
                    outcome.set(e);
                } finally {
                    done.countDown();
                }
            }, "G45-cycled");
            scanner.setDaemon(true);
            scanner.start();

            stream.close();

            assertTrue(done.await(30, TimeUnit.SECONDS), "the walk over the endless cycle did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get());
            assertFalse(iter.hasNext());
        }

        // a finite cycle: the walk ends with the cycle
        assertArrayEquals(bytes(1, 2, 1), ByteStream.of(bytes(1, 2)).cycled(3).intersection(Arrays.asList((byte) 2, (byte) 1, (byte) 1)).toArray());
        assertArrayEquals(bytes(1, 2, 1), ByteStream.of(plain(bytes(1, 2))).cycled(3).intersection(Arrays.asList((byte) 2, (byte) 1, (byte) 1)).toArray());
    }

    @Test
    public void testIntersection_resultsUnchanged() {
        // matches separated by more than one check interval of non-matching elements, on a plain and an array source
        final byte[] data = filled(5000, 7);
        data[0] = 1;
        data[2048] = 2;
        data[4999] = 1;
        final List<Byte> c = Arrays.asList((byte) 1, (byte) 2, (byte) 1, (byte) 9);
        assertArrayEquals(bytes(1, 2, 1), ByteStream.of(plain(data)).intersection(c).toArray());
        assertArrayEquals(bytes(1, 2, 1), ByteStream.of(data).intersection(c).toArray());
        assertArrayEquals(bytes(1, 2), ByteStream.of(data).intersection(Arrays.asList((byte) 2, (byte) 1)).toArray());

        final Multiset<Byte> multiset = new Multiset<>();
        multiset.add((byte) 7, 3);
        multiset.add((byte) 2);
        assertArrayEquals(bytes(7, 7, 7, 2), ByteStream.of(plain(data)).intersection(multiset).toArray());

        // the rest of the source after the last possible match is still read, and upstream callbacks still run for it
        final AtomicLong readsAfterLastMatch = new AtomicLong();
        assertArrayEquals(bytes(7),
                ByteStream.of(plain(data)).onEach(b -> readsAfterLastMatch.incrementAndGet()).intersection(Arrays.asList((byte) 7)).toArray());
        assertEquals(data.length, readsAfterLastMatch.get());

        // nothing to match at all: the whole source is still read
        final Repeat nothing = new Repeat(5, 20_000);
        assertEquals(0, ByteStream.of(nothing).intersection(new ArrayList<>()).count());
        assertEquals(20_000, nothing.pulled());

        // array-backed: the rest is still skipped in one step
        assertArrayEquals(bytes(2, 3), ByteStream.of(bytes(1, 2, 3, 4, 5)).intersection(Arrays.asList((byte) 3, (byte) 2)).toArray());
        assertArrayEquals(bytes(-128, 127),
                ByteStream.rangeClosed(Byte.MIN_VALUE, Byte.MAX_VALUE).intersection(Arrays.asList((byte) 127, (byte) -128)).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G45-2: difference(..) and symmetricDifference(..) stop after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDifferenceAndSymmetricDifference_stopAfterCloseOnTheSameThread() {
        final Multiset<Byte> many = new Multiset<>();
        many.add((byte) 1, 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final String stage = symmetric ? "symmetricDifference" : "difference";
            final Repeat source = new Repeat(1, 300_000);
            final ByteStream upstream = ByteStream.of(source);
            final ByteStream stream = symmetric ? upstream.symmetricDifference(many) : upstream.difference(many);
            final ByteIteratorEx iter = stream.iteratorEx();
            stream.close();

            // r175: removed 100,000 elements and returned the next one
            assertFalse(iter.hasNext(), stage);
            final long pulledWhenStopped = source.pulled();
            assertTrue(pulledWhenStopped <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, stage + ": pulled after close(): " + pulledWhenStopped);
            assertFalse(iter.hasNext(), stage);
            assertThrows(NoSuchElementException.class, iter::nextByte, stage);
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was asked again after the close had been seen");
        }
    }

    @Test
    public void testDifferenceAndSymmetricDifference_stopAfterCloseFromAnotherThread() throws InterruptedException {
        final Multiset<Byte> huge = new Multiset<>();
        huge.add((byte) 1, Integer.MAX_VALUE);

        // r175: the reader removed up to Integer.MAX_VALUE elements after close() before it returned one
        assertScanStopsOnCloseFromAnotherThread("difference", s -> s.difference(huge), false);
        assertScanStopsOnCloseFromAnotherThread("symmetricDifference", s -> s.symmetricDifference(huge), false);
    }

    @Test
    public void testDifferenceAndSymmetricDifference_closeFromAnUpstreamCallbackStopsTheRemoval() {
        final Multiset<Byte> many = new Multiset<>();
        many.add((byte) 1, 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final Repeat source = new Repeat(1, 300_000);
            final ByteStream[] self = new ByteStream[1];
            final long[] seen = { 0 };
            final ByteStream upstream = ByteStream.of(source).onEach(b -> {
                if (++seen[0] == 10) {
                    self[0].close();
                }
            });
            self[0] = symmetric ? upstream.symmetricDifference(many) : upstream.difference(many);

            // r175: removed 100,000 elements and returned the next one
            assertFalse(self[0].iteratorEx().hasNext(), "symmetric: " + symmetric);
            assertTrue(source.pulled() <= 10 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "symmetric: " + symmetric + ", pulled: " + source.pulled());
        }
    }

    /** An element that hasNext() reported before close() is still returned, as for filter; the next scan stops. */
    @Test
    public void testSetOperations_elementFoundBeforeCloseIsStillReturned() {
        final Multiset<Byte> many = new Multiset<>();
        many.add((byte) 1, 100_000);

        final ByteStream intersection = ByteStream.of(headThenRest(bytes(5), new Repeat(1, 100_000))).intersection(Arrays.asList((byte) 5, (byte) 9));
        ByteIteratorEx iter = intersection.iteratorEx();
        assertTrue(iter.hasNext());
        intersection.close();
        assertEquals(5, iter.nextByte());
        assertFalse(iter.hasNext());

        final ByteStream difference = ByteStream.of(headThenRest(bytes(5), new Repeat(1, 100_000))).difference(many);
        iter = difference.iteratorEx();
        assertTrue(iter.hasNext());
        difference.close();
        assertEquals(5, iter.nextByte());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testDifferenceAndSymmetricDifference_largeCountsUnchanged() {
        final Multiset<Byte> ones = new Multiset<>();
        ones.add((byte) 1, 100_000);

        final Repeat source = new Repeat(1, 300_000);
        assertEquals(200_000, ByteStream.of(source).difference(ones).count());
        assertEquals(300_000, source.pulled());
        assertEquals(200_000, ByteStream.of(new Repeat(1, 300_000)).symmetricDifference(ones).count());
        assertArrayEquals(bytes(1, 1), ByteStream.of(new Repeat(1, 100_002)).difference(ones).toArray());
        assertArrayEquals(bytes(1, 1), ByteStream.of(new Repeat(1, 100_002)).symmetricDifference(ones).toArray());
        assertEquals(99_998, ByteStream.of(new Repeat(1, 2)).symmetricDifference(ones).count()); // the rest of c is emitted
        // exactly a multiple of the check interval removed: the run ends where remaining reaches 0
        final Multiset<Byte> exact = new Multiset<>();
        exact.add((byte) 1, 2048);
        assertArrayEquals(bytes(1, 1, 1), ByteStream.of(new Repeat(1, 2051)).difference(exact).toArray());
        assertArrayEquals(bytes(1, 1, 1), ByteStream.of(new Repeat(1, 2051)).symmetricDifference(exact).toArray());
        assertArrayEquals(bytes(1, 1), ByteStream.of(new Repeat(1, 2046)).symmetricDifference(exact).toArray()); // c's 2 left
    }

    @Test
    public void testDifferenceAndSymmetricDifference_resultsAcrossLongRuns() {
        final byte[] data = filled(5000, 1);
        data[4000] = 2;
        final Multiset<Byte> c = new Multiset<>();
        c.add((byte) 1, 3000);

        final byte[] expected = filled(2000, 1);
        expected[1000] = 2;
        assertArrayEquals(expected, ByteStream.of(plain(data)).difference(c).toArray());
        assertArrayEquals(expected, ByteStream.of(data).difference(c).toArray());

        c.add((byte) 3, 2);
        final byte[] expectedSym = Arrays.copyOf(expected, 2002);
        expectedSym[2000] = 3;
        expectedSym[2001] = 3;
        assertArrayEquals(expectedSym, ByteStream.of(plain(data)).symmetricDifference(c).toArray());
        assertArrayEquals(expectedSym, ByteStream.of(data).symmetricDifference(c).toArray());
        assertArrayEquals(bytes(1, 2, 3, 0), ByteStream.of(bytes(1, 2, 4)).symmetricDifference(Arrays.asList((byte) 4, (byte) 3, null)).toArray());

        // a list (not a Multiset) of removals longer than a check interval
        final List<Byte> list = new ArrayList<>(Collections.nCopies(2500, (byte) 1));
        list.add((byte) -1);
        final byte[] expectedList = filled(2500, 1);
        expectedList[1500] = 2;
        assertArrayEquals(expectedList, ByteStream.of(plain(data)).difference(list).toArray());
        final byte[] expectedListSym = Arrays.copyOf(expectedList, 2501);
        expectedListSym[2500] = -1;
        assertArrayEquals(expectedListSym, ByteStream.of(plain(data)).symmetricDifference(list).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G45-3: ArrayByteStream.appendIfEmpty(Supplier) on an empty stream: resumable skip of the supplied stream
    // ---------------------------------------------------------------------------------------------------------------

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static ByteStream emptyIteratorStream() {
        return new IteratorByteStream(ByteIteratorEx.empty(), false, null);
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<ByteStream> failingOnce(final int failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> ByteStream.range((byte) 1, (byte) 15).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final ByteStream s) {
        final ByteIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add((int) iter.nextByte());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        return out;
    }

    @Test
    public void testAppendIfEmpty_stepFinishesTheGapAfterAFailure() {
        for (final int failAt : new int[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(ByteStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + failAt);
            assertEquals(plain, arrayBacked, "failAt=" + failAt);
        }

        // r175: [1, EX, 4, 8, 12] - the rest of the gap was dropped and the stride shifted
        assertEquals(List.of(1, "EX", 6, 10, 14), drainRetrying(ByteStream.empty().appendIfEmpty(failingOnce(3)).step(4)));
        assertEquals(List.of(1, 5, "EX", 10, 14), drainRetrying(ByteStream.of(new byte[0]).appendIfEmpty(failingOnce(6)).step(4)));
    }

    @Test
    public void testAppendIfEmpty_stepWithoutFailure() {
        assertArrayEquals(bytes(1, 5, 9, 13), ByteStream.empty().appendIfEmpty(() -> ByteStream.range((byte) 1, (byte) 15).map(x -> x)).step(4).toArray());
        assertArrayEquals(bytes(1, 5, 9, 13), ByteStream.empty().appendIfEmpty(() -> ByteStream.range((byte) 1, (byte) 15)).step(4).toArray());
        assertArrayEquals(bytes(1, 5, 9, 13),
                ByteStream.empty().appendIfEmpty(() -> ByteStream.of(plain(bytes(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14)))).step(4).toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        final byte[] big = new byte[5000];

        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) (i / 1000);
        }

        assertArrayEquals(bytes(0, 2, 4), ByteStream.empty().appendIfEmpty(() -> ByteStream.of(big).map(x -> x)).step(2000).toArray());
        assertArrayEquals(bytes(0, 2, 4), ByteStream.empty().appendIfEmpty(() -> ByteStream.of(big)).step(2000).toArray());

        // a supplied stream with an advance(n) of its own and no resumable one (sorted(), cycled()), and an empty or null one
        assertArrayEquals(bytes(1, 4), ByteStream.empty().appendIfEmpty(() -> ByteStream.of(plain(bytes(5, 1, 4, 2, 3))).sorted()).step(3).toArray());
        assertArrayEquals(bytes(1, 2, 3), ByteStream.empty().appendIfEmpty(() -> ByteStream.of(plain(bytes(1, 2, 3))).cycled().limit(10)).step(4).toArray());
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(ByteStream.of(plain(bytes(5, 1))).sorted().iteratorEx()));
        assertArrayEquals(new byte[0], ByteStream.empty().appendIfEmpty(ByteStream::empty).step(3).toArray());
        assertArrayEquals(new byte[0], ByteStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(bytes(7, 9), ByteStream.of(bytes(7, 8, 9)).appendIfEmpty(() -> ByteStream.of(bytes(1, 2, 3))).step(2).toArray());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyDirectly() {
        final ByteStream s = ByteStream.empty().appendIfEmpty(() -> ByteStream.range((byte) 0, (byte) 10).map(x -> x));
        final ByteIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        // r175: SKIP_BY_OWN_ADVANCE
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter));

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0, iter.nextByte()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4, iter.nextByte());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final ByteStream s = ByteStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final ByteIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertEquals(5L, left[0]); // nothing was skipped

        // the failure is cached: the supplier runs at most once
        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, calls.get());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyAfterClose() {
        final AtomicInteger calls = new AtomicInteger();
        final ByteStream s = ByteStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return ByteStream.range((byte) 0, (byte) 10);
        });
        final ByteIteratorEx iter = s.iteratorEx();

        assertEquals(0, iter.nextByte());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final ByteStream s2 = ByteStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return ByteStream.range((byte) 0, (byte) 10);
        });
        final ByteIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testAppendIfEmpty_stepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final ByteStream s = ByteStream.empty().appendIfEmpty(() -> ByteStream.range((byte) 0, (byte) 10).map(x -> x).onClose(closed::incrementAndGet));

        assertArrayEquals(bytes(0, 3, 6, 9), s.step(3).toArray());
        assertEquals(1, closed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G45-4: ArrayByteStream step(n).toArray() and asIntStream().toArray() (copy loops on locals)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    @SuppressWarnings("deprecation")
    public void testArrayStepToArray_sameAsElementByElement() {
        final byte[] data = new byte[37];

        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 7 - 100);
        }

        for (final int from : new int[] { 0, 1, 5 }) {
            for (final int to : new int[] { from, from + 1, 20, 37 }) {
                for (final long step : new long[] { 2, 3, 5, 36, 37, 100, Integer.MAX_VALUE, Long.MAX_VALUE }) {
                    for (final int taken : new int[] { 0, 1, 2 }) {
                        final String label = "from=" + from + " to=" + to + " step=" + step + " taken=" + taken;
                        final ByteList expected = new ByteList();
                        final ByteIterator reference = new ArrayByteStream(data, from, to).step(step).iterator();

                        while (reference.hasNext()) {
                            expected.add(reference.nextByte());
                        }

                        final ByteIteratorEx iter = new ArrayByteStream(data, from, to).step(step).iteratorEx();
                        int skipped = 0;

                        for (; skipped < taken && iter.hasNext(); skipped++) {
                            assertEquals(expected.get(skipped), iter.nextByte(), label);
                        }

                        final byte[] rest = iter.toArray();
                        assertArrayEquals(expected.copy(skipped, expected.size()).toArray(), rest, label);
                        assertFalse(iter.hasNext(), label);
                        assertEquals(0, iter.toArray().length, label);
                    }
                }
            }
        }

        assertArrayEquals(bytes(1, 3, 5), ByteStream.of(bytes(1, 2, 3, 4, 5, 6)).step(2).toArray());
        assertArrayEquals(bytes(1, 4), ByteStream.of(bytes(1, 2, 3, 4, 5, 6)).step(3).toArray());
        assertEquals(ByteList.of(bytes(2, 4, 6)), ByteStream.of(bytes(1, 2, 3, 4, 5, 6)).skip(1).step(2).toByteList());
    }

    @Test
    public void testArrayAsIntStreamToArray_sameAsElementByElement() {
        final byte[] data = new byte[300];

        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }

        for (final int from : new int[] { 0, 3 }) {
            for (final int to : new int[] { from, from + 1, 299, 300 }) {
                for (final int taken : new int[] { 0, 1, 7 }) {
                    final String label = "from=" + from + " to=" + to + " taken=" + taken;
                    final IntIteratorEx iter = new ArrayByteStream(data, from, to).asIntStream().iteratorEx();
                    int i = from;

                    for (int k = 0; k < taken && iter.hasNext(); k++, i++) {
                        assertEquals(data[i], iter.nextInt(), label);
                    }

                    final int[] rest = iter.toArray();
                    assertEquals(to - i, rest.length, label);

                    for (int k = 0; k < rest.length; k++) {
                        assertEquals(data[i + k], rest[k], label);
                    }

                    assertFalse(iter.hasNext(), label);
                    assertEquals(0, iter.toArray().length, label);
                }
            }
        }

        assertArrayEquals(new int[] { -128, -1, 0, 127 }, ByteStream.of(bytes(-128, -1, 0, 127)).asIntStream().toArray());
        assertEquals(4, ByteStream.of(bytes(-128, -1, 0, 127)).asIntStream().toList().size());
    }

    /** The intersection/difference results of every check above, on parallel streams too (no change there). */
    @Test
    public void testSetOperations_parallelUnchanged() {
        final Collection<Byte> c = Arrays.asList((byte) 1, (byte) 2, (byte) 2, (byte) 9);
        assertArrayEquals(bytes(1, 2, 2), ByteStream.of(bytes(1, 2, 2, 2, 3)).parallel().intersection(c).sorted().toArray());
        assertArrayEquals(bytes(2, 3), ByteStream.of(bytes(1, 2, 2, 2, 3)).parallel().difference(c).sorted().toArray());
    }
}
