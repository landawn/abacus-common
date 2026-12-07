package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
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
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;

/**
 * Deep review 2026-12-04, group G39 (AbstractShortStream, ArrayShortStream, IteratorShortStream).
 *
 * <p>G39-1 (sibling of G22-1): {@code intersection(Collection)} scans its source without emitting while no element
 * matches, and once nothing can match any more it consumes the rest of the source. Neither looked at close(): a reader
 * thread of a downstream {@code buffered()} or parallel stage inside such a scan of an endless source read on for ever
 * after close(), and a close() on the consuming thread was ignored by the next hasNext(). Both now stop once the stream is
 * closed (within 1,024 rejected elements, or after the current part of 1,024 elements of the rest; a failure-atomic source
 * is still skipped by one advance) and the source is not asked again.</p>
 *
 * <p>G39-2 (sibling of G31-3): {@code difference(Collection)} and {@code symmetricDifference(Collection)} scan without
 * emitting while they remove source elements against the collection's counts; a Multiset can make that run huge. They now
 * stop within 1,024 removed elements once the stream is closed, in the same shape.</p>
 *
 * <p>G39-3 (sibling of G32-2 / G28): {@code appendIfEmpty(Supplier)} on an empty array-backed stream skips through the
 * supplied stream's resumable skip, so a retried {@code step(n)} finishes a gap that failed inside the supplied stream.</p>
 *
 * <p>G39-4 (sibling of G23): the bulk {@code toArray()} of the array-backed {@code step(n)} and {@code asIntStream()}
 * iterators copy on locals; the tests pin their results.</p>
 */
public class DeepReview20261204G39Test extends TestBase {

    private static final int INTERVAL = StreamBase.SCAN_CLOSED_CHECK_INTERVAL;

    /** A plain (not failure-atomic) source of {@code size} elements, {@code value(i)} at position i, that counts its reads. */
    private static ShortIterator counting(final AtomicLong reads, final int size, final IntUnaryOperator value) {
        return new ShortIterator() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < size;
            }

            @Override
            public short nextShort() {
                if (i >= size) {
                    throw new NoSuchElementException();
                }

                reads.incrementAndGet();
                return (short) value.applyAsInt(i++);
            }
        };
    }

    private static List<Short> shorts(final int... values) {
        final List<Short> result = new ArrayList<>(values.length);

        for (final int v : values) {
            result.add((short) v);
        }

        return result;
    }

    private static short[] shortArray(final int... values) {
        final short[] result = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            result[i] = (short) values[i];
        }

        return result;
    }

    // ---- G39-1: intersection(..) stops after close() -------------------------------------------------------------------

    @Test
    public void testIntersection_scanWithoutMatchStopsAfterClose() {
        final AtomicLong reads = new AtomicLong();
        // 1, then 7 for the rest: the 2 in c never comes
        final ShortStream stream = ShortStream.of(counting(reads, 100_000, i -> i == 0 ? 1 : 7)).intersection(shorts(1, 2));
        final ShortIteratorEx iter = stream.iteratorEx();

        assertEquals(1, iter.nextShort());
        stream.close();

        // r175: read on to the end of the source
        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= 1 + INTERVAL, "reads: " + readsWhenStopped);

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextShort);
        assertEquals(readsWhenStopped, reads.get(), "the source was read again after the scan had stopped");
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsAfterClose() {
        final AtomicLong reads = new AtomicLong();
        final ShortStream stream = ShortStream.of(counting(reads, 100_000, i -> i == 0 ? 1 : 7)).intersection(shorts(1));
        final ShortIteratorEx iter = stream.iteratorEx();

        assertEquals(1, iter.nextShort());
        stream.close();

        // r175: walked the remaining 99,999 elements
        assertFalse(iter.hasNext());
        final long readsWhenStopped = reads.get();
        assertTrue(readsWhenStopped <= 1 + INTERVAL, "reads: " + readsWhenStopped);

        assertFalse(iter.hasNext());
        assertEquals(readsWhenStopped, reads.get());

        // no Short in the collection: the whole source is the rest
        final AtomicLong readsNoShort = new AtomicLong();
        final ShortStream noShort = ShortStream.of(counting(readsNoShort, 100_000, i -> 7)).intersection(Arrays.asList("7", 7));
        final ShortIteratorEx iterNoShort = noShort.iteratorEx();
        noShort.close();
        assertFalse(iterNoShort.hasNext());
        assertTrue(readsNoShort.get() <= INTERVAL, "reads: " + readsNoShort.get());
    }

    @Test
    public void testIntersection_closeFromAnUpstreamCallbackStopsTheScan() {
        final AtomicLong reads = new AtomicLong();
        final AtomicReference<ShortStream> self = new AtomicReference<>();
        final ShortStream stream = ShortStream.of(counting(reads, 100_000, i -> 7)).onEach(x -> {
            if (reads.get() == 10) {
                self.get().close();
            }
        }).intersection(shorts(2));
        self.set(stream);

        // r175: read all 100,000 elements
        assertFalse(stream.iteratorEx().hasNext());
        assertTrue(reads.get() <= 10 + INTERVAL, "reads: " + reads.get());
    }

    /**
     * An endless source of 1s; it ends only when the test tells it to, so that a scan that missed the close ends too. A
     * failure-atomic one skips by its own advance(n), which reads nothing and is counted as one pull: such a source is
     * never exhausted by a bulk advance.
     */
    private static final class EndlessOnes extends ShortIteratorEx {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private final boolean failureAtomic;
        private volatile boolean ended = false;

        EndlessOnes(final boolean failureAtomic) {
            this.failureAtomic = failureAtomic;
        }

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public short nextShort() {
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

    private static void assertScanStopsOnCloseFromAnotherThread(final String stage, final Function<ShortStream, ShortStream> op, final int elementsToTakeFirst)
            throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(stage, op, elementsToTakeFirst, false);
    }

    /**
     * Runs hasNext() of {@code op}'s stage on a second thread over an endless source of 1s that the stage reads without
     * returning anything, closes the stream from this thread once the scan runs, and requires the scan to stop, report
     * the end and not ask the source again.
     */
    private static void assertScanStopsOnCloseFromAnotherThread(final String stage, final Function<ShortStream, ShortStream> op, final int elementsToTakeFirst,
            final boolean failureAtomic) throws InterruptedException {
        final EndlessOnes source = new EndlessOnes(failureAtomic);
        final ShortStream stream = op.apply(ShortStream.of(source));

        try {
            final ShortIteratorEx iter = stream.iteratorEx();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext(), stage);
                assertEquals(1, iter.nextShort(), stage);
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
            }, "G39-scan-" + stage);
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(30, TimeUnit.SECONDS), stage + ": the scan did not start");

            stream.close();

            // r175: the scanning hasNext() did not notice the close
            assertTrue(done.await(20, TimeUnit.SECONDS), stage + ": the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), stage);

            final long pullsWhenStopped = source.pulls.get();
            assertFalse(iter.hasNext(), stage);
            assertEquals(pullsWhenStopped, source.pulls.get(), stage + ": the source was read again after the close");
        } finally {
            source.ended = true;
            stream.close();
        }
    }

    @Test
    public void testIntersection_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("no match", s -> s.intersection(shorts(2, 3)), 0, false);
        assertScanStopsOnCloseFromAnotherThread("no match, failure-atomic source", s -> s.intersection(shorts(2, 3)), 0, true);
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("after the only match", s -> s.intersection(shorts(1)), 1, false);
        assertScanStopsOnCloseFromAnotherThread("empty collection", s -> s.intersection(Collections.emptyList()), 0, false);
    }

    // An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last match
    // re-checks the close after each advance as well (G35's shape).
    @Test
    public void testIntersection_walkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("after the only match, failure-atomic source", s -> s.intersection(shorts(1)), 1, true);
        assertScanStopsOnCloseFromAnotherThread("empty collection, failure-atomic source", s -> s.intersection(Collections.emptyList()), 0, true);
    }

    // The same with cycled(): the walk after the only match advances the endless cycle. Run on a daemon thread, as it
    // never ended before (r175), whether the close came before the walk or while it ran.
    @Test
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        for (final ShortStream upstream : new ShortStream[] { ShortStream.of(shortArray(1, 2)).cycled(),
                ShortStream.of(ShortIterator.of(shortArray(1, 2))).cycled() }) {
            final ShortStream stream = upstream.intersection(shorts(1));
            final ShortIteratorEx iter = stream.iteratorEx();

            assertEquals(1, iter.nextShort());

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
            }, "G39-cycled-walk");
            scanner.setDaemon(true);
            scanner.start();

            stream.close();

            assertTrue(done.await(20, TimeUnit.SECONDS), "the walk over the endless cycle did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get());
            assertFalse(iter.hasNext());
        }
    }

    // ---- G39-2: difference(..) / symmetricDifference(..) stop after close() -------------------------------------------

    @Test
    public void testDifferenceAndSymmetricDifference_stopAfterCloseOnTheSameThread() {
        final Multiset<Short> many = new Multiset<>();
        many.add((short) 1, 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final String stage = symmetric ? "symmetricDifference" : "difference";
            final AtomicLong reads = new AtomicLong();
            final ShortStream upstream = ShortStream.of(counting(reads, 300_000, i -> 1));
            final ShortStream stream = symmetric ? upstream.symmetricDifference(many) : upstream.difference(many);
            final ShortIteratorEx iter = stream.iteratorEx();
            stream.close();

            // r175: removed 100,000 elements and returned the next one
            assertFalse(iter.hasNext(), stage);
            final long readsWhenStopped = reads.get();
            assertTrue(readsWhenStopped <= INTERVAL, stage + ": reads after close(): " + readsWhenStopped);
            assertFalse(iter.hasNext(), stage);
            assertThrows(NoSuchElementException.class, iter::nextShort, stage);
            assertEquals(readsWhenStopped, reads.get(), stage + ": the source was read again after the close had been seen");
        }
    }

    @Test
    public void testDifferenceAndSymmetricDifference_stopOnCloseFromAnotherThread() throws InterruptedException {
        final Multiset<Short> huge = new Multiset<>();
        huge.add((short) 1, Integer.MAX_VALUE);

        // r175: the reader removed up to Integer.MAX_VALUE elements after close() before it returned one
        assertScanStopsOnCloseFromAnotherThread("difference", s -> s.difference(huge), 0);
        assertScanStopsOnCloseFromAnotherThread("symmetricDifference", s -> s.symmetricDifference(huge), 0);
    }

    // ---- results unchanged while nothing is closed ----------------------------------------------------------------------

    @Test
    public void testIntersectionDifferenceSymmetricDifference_resultsAcrossLongRuns() {
        // matches separated by more than one check interval of non-matching elements
        final short[] source = new short[5000];
        Arrays.fill(source, (short) 7);
        source[0] = 1;
        source[2048] = 2;
        source[4999] = 1;

        assertArrayEquals(shortArray(1, 2, 1), ShortStream.of(ShortIterator.of(source)).intersection(shorts(1, 2, 1, 9)).toArray());
        assertArrayEquals(shortArray(1, 2, 1), ShortStream.of(source).intersection(shorts(1, 2, 1, 9)).toArray());
        assertArrayEquals(shortArray(1, 2), ShortStream.of(source).intersection(shorts(2, 1)).toArray());

        final Multiset<Short> multiset = new Multiset<>();
        multiset.add((short) 7, 3);
        multiset.add((short) 2);
        assertArrayEquals(shortArray(7, 7, 7, 2), ShortStream.of(ShortIterator.of(source)).intersection(multiset).toArray());

        // the rest after the last possible match is still read in full, and every element still reaches the upstream stages
        final int size = 3 * 1024 + 5000;
        final AtomicLong reads = new AtomicLong();
        final AtomicLong seenUpstream = new AtomicLong();
        assertArrayEquals(shortArray(1),
                ShortStream.of(counting(reads, size, i -> 1))
                        .onEach(x -> seenUpstream.incrementAndGet())
                        .intersection(Collections.singletonList((short) 1))
                        .toArray());
        assertEquals(size, reads.get());
        assertEquals(size, seenUpstream.get());

        final AtomicLong readsNothing = new AtomicLong();
        assertEquals(0, ShortStream.of(counting(readsNothing, 3000, i -> 1)).intersection(Arrays.asList("1")).count());
        assertEquals(3000, readsNothing.get());

        // a failure-atomic source is still skipped by one advance(..) call
        final int[] advanceCalls = { 0 };
        final ShortIteratorEx atomic = new ShortIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < source.length;
            }

            @Override
            public short nextShort() {
                if (cursor >= source.length) {
                    throw new NoSuchElementException();
                }

                return source[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;

                if (n > 0) {
                    cursor = n >= source.length - cursor ? source.length : cursor + (int) n;
                }
            }
        };
        assertArrayEquals(shortArray(1, 2), new IteratorShortStream(atomic).intersection(shorts(2, 1)).toArray());
        assertEquals(1, advanceCalls[0]);

        // element-wise traversal: the end is reported once the source is used up, and stays reported
        final ShortIteratorEx iter = ShortStream.of(ShortIterator.of(shortArray(5, 1, 5, 5))).intersection(shorts(5)).iteratorEx();
        assertEquals(5, iter.nextShort());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextShort);

        // difference / symmetricDifference across runs of removed elements longer than a check interval
        final short[] data = new short[5000];
        Arrays.fill(data, (short) 1);
        data[4000] = 2;
        final Multiset<Short> c = new Multiset<>();
        c.add((short) 1, 3000);

        final short[] expected = new short[2000];
        Arrays.fill(expected, (short) 1);
        expected[1000] = 2;
        assertArrayEquals(expected, ShortStream.of(ShortIterator.of(data)).difference(c).toArray());
        assertArrayEquals(expected, ShortStream.of(data).difference(c).toArray());

        c.add((short) 3, 2);
        final short[] expectedSym = Arrays.copyOf(expected, 2002);
        expectedSym[2000] = 3;
        expectedSym[2001] = 3;
        assertArrayEquals(expectedSym, ShortStream.of(ShortIterator.of(data)).symmetricDifference(c).toArray());
        assertArrayEquals(expectedSym, ShortStream.of(data).symmetricDifference(c).toArray());
        assertArrayEquals(shortArray(1, 2, 3, 0), ShortStream.of(shortArray(1, 2, 4)).symmetricDifference(Arrays.asList((short) 4, (short) 3, null)).toArray());

        // a list (not a Multiset) with repeats
        assertArrayEquals(shortArray(9, 5), ShortStream.of(shortArray(5, 5, 9, 5)).difference(shorts(5, 5)).toArray());
        assertArrayEquals(shortArray(9, 5, 6), ShortStream.of(shortArray(5, 9, 5)).symmetricDifference(shorts(5, 6)).toArray());
    }

    // ---- G39-3: appendIfEmpty(Supplier) on an empty array-backed stream skips resumably ---------------------------------

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static ShortStream emptyIteratorStream() {
        return new IteratorShortStream(new ShortIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public short nextShort() {
                throw new NoSuchElementException();
            }
        }, false, null);
    }

    private static short[] oneToFourteen() {
        final short[] a = new short[14];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (i + 1);
        }

        return a;
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<ShortStream> failingOnce(final int failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> ShortStream.of(oneToFourteen()).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final ShortStream s) {
        final ShortIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add((int) iter.nextShort());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        s.close();
        return out;
    }

    @Test
    public void testAppendIfEmpty_stepFinishesTheGapAfterAFailure() {
        for (final int failAt : new int[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(ShortStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + failAt);
            assertEquals(plain, arrayBacked, "failAt=" + failAt);
        }

        // r175: [1, EX, 4, 8, 12] - the rest of the gap was dropped and the stride shifted
        assertEquals(List.of(1, "EX", 6, 10, 14), drainRetrying(ShortStream.empty().appendIfEmpty(failingOnce(3)).step(4)));
        assertEquals(List.of(1, 5, "EX", 10, 14), drainRetrying(ShortStream.empty().appendIfEmpty(failingOnce(6)).step(4)));
    }

    @Test
    public void testAppendIfEmpty_stepWithoutFailure() {
        final short[] expected = shortArray(1, 5, 9, 13);

        assertArrayEquals(expected, ShortStream.empty().appendIfEmpty(() -> ShortStream.of(oneToFourteen()).map(x -> x)).step(4).toArray());
        assertArrayEquals(expected, ShortStream.empty().appendIfEmpty(() -> ShortStream.of(oneToFourteen())).step(4).toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        final short[] big = new short[5000];

        for (int i = 0; i < big.length; i++) {
            big[i] = (short) i;
        }

        assertArrayEquals(shortArray(0, 2000, 4000), ShortStream.empty().appendIfEmpty(() -> ShortStream.of(big).map(x -> x)).step(2000).toArray());
        assertArrayEquals(shortArray(0, 2000, 4000), ShortStream.empty().appendIfEmpty(() -> ShortStream.of(big)).step(2000).toArray());

        // a supplied stream with an advance(n) of its own and no resumable one (reversed()), and an empty or null one
        assertArrayEquals(shortArray(14, 11, 8, 5, 2), ShortStream.empty().appendIfEmpty(() -> ShortStream.of(oneToFourteen()).reversed()).step(3).toArray());
        assertArrayEquals(new short[0], ShortStream.empty().appendIfEmpty(ShortStream::empty).step(3).toArray());
        assertArrayEquals(new short[0], ShortStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(shortArray(7, 9), ShortStream.of(shortArray(7, 8, 9)).appendIfEmpty(() -> ShortStream.of(shortArray(1, 2, 3))).step(2).toArray());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyDirectly() {
        final ShortStream s = ShortStream.empty().appendIfEmpty(() -> ShortStream.of(shortArray(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)).map(x -> x));
        final ShortIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter)); // r175: SKIP_BY_OWN_ADVANCE

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0, iter.nextShort()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4, iter.nextShort());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
        s.close();
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final ShortStream s = ShortStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final ShortIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertEquals(5L, left[0]); // nothing was skipped

        // the failure is cached: the supplier runs at most once
        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, calls.get());
        s.close();
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyAfterClose() {
        final AtomicInteger calls = new AtomicInteger();
        final ShortStream s = ShortStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return ShortStream.of(shortArray(0, 1, 2, 3, 4, 5, 6, 7, 8, 9));
        });
        final ShortIteratorEx iter = s.iteratorEx();

        assertEquals(0, iter.nextShort());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final ShortStream s2 = ShortStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return ShortStream.of(shortArray(0, 1, 2, 3, 4, 5, 6, 7, 8, 9));
        });
        final ShortIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testAppendIfEmpty_stepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final short[] a = new short[20];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) i;
        }

        final ShortStream s = ShortStream.empty().appendIfEmpty(() -> ShortStream.of(a).map(x -> x).onClose(closed::incrementAndGet)).step(5);

        assertArrayEquals(shortArray(0, 5, 10, 15), s.toArray());
        assertEquals(1, closed.get());
    }

    // ---- G39-4: array-backed step(n) / asIntStream() bulk toArray() ----------------------------------------------------

    @Test
    public void testArrayStepAndAsIntStream_toArrayAfterPartialTraversal() {
        final short[] a = new short[1000];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (i * 37 - 5000);
        }

        final int[][] ranges = { { 0, 0 }, { 0, 1 }, { 0, 1000 }, { 3, 997 }, { 500, 501 }, { 999, 1000 }, { 10, 20 } };
        final long[] steps = { 1, 2, 3, 7, 10, 999, 1000, 1001, Integer.MAX_VALUE, Long.MAX_VALUE };

        for (final int[] range : ranges) {
            final int from = range[0];
            final int to = range[1];

            for (final long step : steps) {
                final ShortList expected = new ShortList();

                for (long i = from; i < to; i = step >= to - i ? to : i + step) {
                    expected.add(a[(int) i]);
                }

                for (int taken = 0; taken <= 3; taken++) {
                    final String what = "[" + from + ", " + to + ") step " + step + " taken " + taken;

                    // step(n)
                    final ShortIteratorEx iter = ShortStream.of(a, from, to).step(step).iteratorEx();
                    final ShortList actual = new ShortList();

                    for (int k = 0; k < taken && iter.hasNext(); k++) {
                        actual.add(iter.nextShort());
                    }

                    actual.addAll(iter.toArray());
                    assertEquals(expected, actual, what);
                    assertFalse(iter.hasNext(), what);
                    assertEquals(0, iter.count(), what);
                    assertArrayEquals(new short[0], iter.toArray(), what);

                    // count() and advance(n) after a partial traversal agree with toArray()
                    final ShortIteratorEx iter2 = ShortStream.of(a, from, to).step(step).iteratorEx();

                    for (int k = 0; k < taken && iter2.hasNext(); k++) {
                        iter2.nextShort();
                    }

                    assertEquals(expected.size() - Math.min(taken, expected.size()), iter2.count(), what);
                }

                assertArrayEquals(expected.toArray(), ShortStream.of(a, from, to).step(step).toArray(), "[" + from + ", " + to + ") step " + step);
                assertEquals(expected, ShortStream.of(a, from, to).step(step).toShortList(), "[" + from + ", " + to + ") step " + step);
            }

            // asIntStream()
            final IntList expectedInts = new IntList();

            for (int i = from; i < to; i++) {
                expectedInts.add(a[i]);
            }

            for (int taken = 0; taken <= 3; taken++) {
                final IntIteratorEx iter = ShortStream.of(a, from, to).asIntStream().iteratorEx();
                final IntList actual = new IntList();

                for (int k = 0; k < taken && iter.hasNext(); k++) {
                    actual.add(iter.nextInt());
                }

                actual.addAll(iter.toArray());
                assertEquals(expectedInts, actual, "[" + from + ", " + to + ") taken " + taken);
                assertFalse(iter.hasNext());
                assertArrayEquals(new int[0], iter.toArray());
            }

            assertArrayEquals(expectedInts.toArray(), ShortStream.of(a, from, to).asIntStream().toArray());
            assertEquals(expectedInts, ShortStream.of(a, from, to).asIntStream().toIntList());
        }

        // extreme values widen with their sign
        assertArrayEquals(new int[] { Short.MIN_VALUE, -1, 0, Short.MAX_VALUE },
                ShortStream.of(shortArray(Short.MIN_VALUE, -1, 0, Short.MAX_VALUE)).asIntStream().toArray());
        assertArrayEquals(shortArray(Short.MIN_VALUE, Short.MAX_VALUE), ShortStream.of(shortArray(Short.MIN_VALUE, 5, Short.MAX_VALUE)).step(2).toArray());
    }
}
