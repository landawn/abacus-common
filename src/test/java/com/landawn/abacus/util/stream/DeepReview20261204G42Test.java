package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-12-04, group G42 (AbstractCharStream, ArrayCharStream, IteratorCharStream).
 *
 * <p>G42-1 (sibling of G22-1, in G35's shape): {@code intersection(Collection)} of a char stream scans its source without
 * emitting while no element matches, and once nothing can match any more it consumes the rest of the source by bulk
 * advance. Neither scan looked at close(): both now stop once the stream is closed (after the current batch of 1,024
 * rejected elements, or after the current part of 1,024 elements of the rest; a failure-atomic source is still skipped by
 * a bulk advance, and the close is checked after it, so an endless one such as cycled() stops too), and the source is
 * not asked again.</p>
 *
 * <p>G42-2 (sibling of G31-3, in G27's shape): {@code difference(Collection)} and {@code symmetricDifference(Collection)}
 * remove source elements against the collection's counts without emitting; a Multiset can make that run huge. It now
 * stops within 1,024 removed elements once the stream is closed.</p>
 *
 * <p>G42-3 (sibling of G28-1): the iterator of {@code appendIfEmpty(Supplier)} on an empty array-backed char stream skips
 * resumably, so a retried {@code step(n)} over it finishes a gap that failed inside a supplied stream that is not
 * failure-atomic, as the iterator-backed appendIfEmpty does.</p>
 *
 * <p>G42-4 (sibling of G23-1): the bulk {@code toArray()} of the array-backed {@code step(n)} and {@code asIntStream()}
 * iterators copy on locals; same results.</p>
 */
public class DeepReview20261204G42Test extends TestBase {

    /**
     * The {@code head} chars, then {@code value} until {@code limit} elements in all or {@link #stop()}; counts its pulls.
     * A plain source (not failure-atomic: its advance(n) reads what it skips) unless {@code atomic}, whose advance(n)
     * skips without reading (and never reaches the end of an endless source).
     */
    private static final class Repeat extends CharIteratorEx {
        private final char[] head;
        private final char value;
        private final long limit;
        private final boolean atomic;
        private final AtomicLong pulled = new AtomicLong();
        private final AtomicLong advanced = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean stopped = false;

        Repeat(final char[] head, final char value, final long limit, final boolean atomic) {
            this.head = head;
            this.value = value;
            this.limit = limit;
            this.atomic = atomic;
        }

        @Override
        public boolean hasNext() {
            return !stopped && pulled.get() + advanced.get() < limit;
        }

        @Override
        public char nextChar() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }

            final long p = pulled.incrementAndGet();

            if (p == head.length + 1000L) {
                scanning.countDown();
            }

            return p <= head.length ? head[(int) p - 1] : value;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return atomic;
        }

        @Override
        public void advance(final long n) {
            if (!atomic) {
                super.advance(n);
            } else if (n > 0) {
                // counts calls, not elements: an endless source is never exhausted by it
                advanced.incrementAndGet();
                scanning.countDown();
            }
        }

        /** Pulls plus bulk advances: any request to the source. */
        long pulled() {
            return pulled.get() + advanced.get();
        }

        /** Ends the source, so that a scan that ignores close() (the old defect) does not outlive its test. */
        void stop() {
            stopped = true;
        }
    }

    private static Repeat repeat(final String head, final char value, final long limit) {
        return new Repeat(head.toCharArray(), value, limit, false);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G42-1: intersection(..) stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIntersection_scanWithoutMatchStopsAfterClose() {
        final Repeat source = repeat("a", 'b', 100_000);
        final CharStream stream = CharStream.of(source).intersection(Arrays.asList('a', 'z'));
        final CharIteratorEx iter = stream.iteratorEx();

        assertEquals('a', iter.nextChar());
        stream.close();

        // r175: read on to the end of the source
        assertFalse(iter.hasNext());
        final long pulledWhenStopped = source.pulled();
        assertTrue(pulledWhenStopped <= 1 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + pulledWhenStopped);

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);
        assertEquals(pulledWhenStopped, source.pulled(), "the source was read again after the scan had stopped");
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsAfterClose() {
        final Repeat source = repeat("a", 'b', 100_000);
        final CharStream stream = CharStream.of(source).intersection(Arrays.asList('a'));
        final CharIteratorEx iter = stream.iteratorEx();

        assertEquals('a', iter.nextChar());
        stream.close();

        // r175: walked the remaining 99,999 elements
        assertFalse(iter.hasNext());
        final long pulledWhenStopped = source.pulled();
        assertTrue(pulledWhenStopped <= 1 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + pulledWhenStopped);

        assertFalse(iter.hasNext());
        assertEquals(pulledWhenStopped, source.pulled());

        // no Character in the collection: the whole source is the rest
        final Repeat none = repeat("", 'a', 100_000);
        final CharStream noneStream = CharStream.of(none).intersection(Arrays.asList("a", 97));
        final CharIteratorEx noneIter = noneStream.iteratorEx();
        noneStream.close();
        assertFalse(noneIter.hasNext());
        assertTrue(none.pulled() <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + none.pulled());
    }

    // An element that hasNext() reported before close() is still returned, as for filter; the scan for the next one stops.
    @Test
    public void testIntersection_elementFoundBeforeCloseIsStillReturned() {
        final Repeat source = repeat("a", 'b', 100_000);
        final CharStream stream = CharStream.of(source).intersection(Arrays.asList('a', 'z'));
        final CharIteratorEx iter = stream.iteratorEx();

        assertTrue(iter.hasNext());
        stream.close();
        assertEquals('a', iter.nextChar());
        assertFalse(iter.hasNext());
        assertTrue(source.pulled() <= 1 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + source.pulled());
    }

    @Test
    public void testIntersection_closeFromAnUpstreamCallbackStopsTheScan() {
        final Repeat source = repeat("", 'b', 100_000);
        final AtomicReference<CharStream> self = new AtomicReference<>();
        final AtomicLong seen = new AtomicLong();
        final CharStream stream = CharStream.of(source).onEach(c -> {
            if (seen.incrementAndGet() == 10) {
                self.get().close();
            }
        }).intersection(Arrays.asList('z'));
        self.set(stream);

        // r175: read all 100,000 elements
        assertFalse(stream.iteratorEx().hasNext());
        assertTrue(source.pulled() <= 10 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL, "pulled: " + source.pulled());
    }

    /**
     * Runs hasNext() of {@code op}'s stage on a second thread over an endless source that the stage reads without returning
     * anything, closes the stream from this thread once the scan is under way, and requires the scan to stop, report the
     * end and not ask the source again.
     */
    private static void assertScanStopsOnCloseFromAnotherThread(final String stage, final Function<CharStream, CharStream> op, final String head,
            final char value, final int elementsToTakeFirst) throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(stage, op, head, value, elementsToTakeFirst, false);
    }

    private static void assertScanStopsOnCloseFromAnotherThread(final String stage, final Function<CharStream, CharStream> op, final String head,
            final char value, final int elementsToTakeFirst, final boolean atomic) throws InterruptedException {
        final Repeat source = new Repeat(head.toCharArray(), value, Long.MAX_VALUE, atomic);
        final CharStream stream = op.apply(CharStream.of(source));

        try {
            final CharIteratorEx iter = stream.iteratorEx();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext(), stage);
                iter.nextChar();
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
            }, "G42-scan-" + stage);
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(60, TimeUnit.SECONDS), stage + ": the scan did not start");

            stream.close();

            // r175: the scanning hasNext() never noticed the close
            assertTrue(done.await(20, TimeUnit.SECONDS), stage + ": the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), stage + ": a closed stage reports no further element");

            final long pulledWhenStopped = source.pulled();
            assertFalse(iter.hasNext(), stage);
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was asked again after the close had been seen");
        } finally {
            source.stop();
            stream.close();
        }
    }

    @Test
    public void testIntersection_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("no match", s -> s.intersection(Arrays.asList('y', 'z')), "", 'b', 0);
        assertScanStopsOnCloseFromAnotherThread("no match, atomic source", s -> s.intersection(Arrays.asList('y', 'z')), "", 'b', 0, true);
    }

    // An endless source whose bulk advance skips without reading is never exhausted by it: the walk after the last match
    // re-checks the close after each advance as well (G35).
    @Test
    public void testIntersection_walkOverAnEndlessFailureAtomicSourceStopsOnClose() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread("atomic, after the last match", s -> s.intersection(Arrays.asList('a')), "a", 'b', 1, true);
        assertScanStopsOnCloseFromAnotherThread("atomic, empty collection", s -> s.intersection(Collections.emptyList()), "", 'b', 0, true);
    }

    // The same with cycled(): the walk after the only match advances the endless cycle. Run on a daemon thread, as it
    // never ended before (r175), whether the close came before the walk or while it ran.
    @Test
    public void testIntersection_walkOverCycledStopsOnClose() throws InterruptedException {
        for (final boolean iteratorBacked : new boolean[] { false, true }) {
            final CharStream cycle = iteratorBacked ? CharStream.of(CharIterator.of('a', 'b')).cycled() : CharStream.of('a', 'b').cycled();
            final CharStream stream = cycle.intersection(Arrays.asList('a'));
            final CharIteratorEx iter = stream.iteratorEx();

            assertEquals('a', iter.nextChar());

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
            }, "G42-cycled-walk");
            scanner.setDaemon(true);
            scanner.start();

            stream.close();

            assertTrue(done.await(20, TimeUnit.SECONDS), "the walk over the endless cycle did not notice the close (iterator-backed: " + iteratorBacked + ")");
            assertEquals(Boolean.FALSE, outcome.get());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testIntersection_walkAfterLastMatchStopsOnCloseFromAnotherThread() throws InterruptedException {
        // walks the rest after the only match
        assertScanStopsOnCloseFromAnotherThread("after the last match", s -> s.intersection(Arrays.asList('a')), "a", 'b', 1);
        // walks from the start
        assertScanStopsOnCloseFromAnotherThread("empty collection", s -> s.intersection(Collections.emptyList()), "", 'b', 0);
    }

    /** Results are unchanged: matches after long runs of non-matching elements, and the whole rest is still consumed. */
    @Test
    public void testIntersection_resultsAcrossLongScansAndParts() {
        final char[] data = new char[5000];
        Arrays.fill(data, 'x');
        data[0] = 'a';
        data[2048] = 'b';
        data[4999] = 'a';

        final List<Character> c = Arrays.asList('a', 'b', 'a', 'z');
        assertArrayEquals(new char[] { 'a', 'b', 'a' }, CharStream.of(CharIterator.of(data)).intersection(c).toArray());
        assertArrayEquals(new char[] { 'a', 'b', 'a' }, CharStream.of(data).intersection(c).toArray());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.of(data).intersection(Arrays.asList('b', 'a')).toArray());

        final Multiset<Character> multiset = new Multiset<>();
        multiset.add('x', 3);
        multiset.add('b');
        assertArrayEquals(new char[] { 'x', 'x', 'x', 'b' }, CharStream.of(CharIterator.of(data)).intersection(multiset).toArray());

        // the rest after the last possible match: a plain source is read in parts of 1,024 elements, and every element
        // still reaches the upstream stages, as before
        final long size = 3 * 1024 + 5000;
        final Repeat rest = repeat("a", 'b', size);
        final AtomicLong seenUpstream = new AtomicLong();
        assertArrayEquals(new char[] { 'a' }, CharStream.of(rest).onEach(ch -> seenUpstream.incrementAndGet()).intersection(Arrays.asList('a')).toArray());
        assertEquals(size, rest.pulled());
        assertEquals(size, seenUpstream.get());

        // nothing to match at all: the whole source is still read
        final Repeat none = repeat("", 'a', 3000);
        assertEquals(0, CharStream.of(none).intersection(new ArrayList<>()).count());
        assertEquals(3000, none.pulled());

        // a failure-atomic source is still skipped by one advance(..) call
        final int[] advanceCalls = { 0 };
        final CharIteratorEx atomic = new CharIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < data.length;
            }

            @Override
            public char nextChar() {
                if (cursor >= data.length) {
                    throw new NoSuchElementException();
                }

                return data[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;

                if (n > 0) {
                    cursor = n >= data.length - cursor ? data.length : cursor + (int) n;
                }
            }
        };
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.of(atomic).intersection(Arrays.asList('b', 'a')).toArray());
        assertEquals(1, advanceCalls[0]);

        // element-wise traversal: the end is reported once the source is used up, and stays reported
        final CharIteratorEx iter = CharStream.of(CharIterator.of('e', 'a', 'e', 'e')).intersection(Arrays.asList('e')).iteratorEx();
        assertEquals('e', iter.nextChar());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G42-2: difference(..) / symmetricDifference(..) stop after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDifferenceAndSymmetricDifference_stopAfterCloseOnTheSameThread() {
        final Multiset<Character> many = new Multiset<>();
        many.add('a', 100_000);

        for (final boolean symmetric : new boolean[] { false, true }) {
            final String stage = symmetric ? "symmetricDifference" : "difference";
            final Repeat source = repeat("", 'a', 300_000);
            final CharStream upstream = CharStream.of(source);
            final CharStream stream = symmetric ? upstream.symmetricDifference(many) : upstream.difference(many);
            final CharIteratorEx iter = stream.iteratorEx();
            stream.close();

            // r175: removed 100,000 elements and returned the next one
            assertFalse(iter.hasNext(), stage);
            final long pulledWhenStopped = source.pulled();
            assertTrue(pulledWhenStopped <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL, stage + ": pulled after close(): " + pulledWhenStopped);
            assertFalse(iter.hasNext(), stage);
            assertThrows(NoSuchElementException.class, iter::nextChar, stage);
            assertEquals(pulledWhenStopped, source.pulled(), stage + ": the source was asked again after the close had been seen");
        }
    }

    @Test
    public void testDifferenceAndSymmetricDifference_stopAfterCloseFromAnotherThread() throws InterruptedException {
        final Multiset<Character> huge = new Multiset<>();
        huge.add('a', Integer.MAX_VALUE);

        // r175: the reader removed up to Integer.MAX_VALUE elements after close() before it returned one
        assertScanStopsOnCloseFromAnotherThread("difference", s -> s.difference(huge), "", 'a', 0);
        assertScanStopsOnCloseFromAnotherThread("symmetricDifference", s -> s.symmetricDifference(huge), "", 'a', 0);
    }

    /** difference(..) and symmetricDifference(..) across runs of removed elements longer than a check interval. */
    @Test
    public void testDifferenceAndSymmetricDifference_resultsAcrossLongRuns() {
        final char[] data = new char[5000];
        Arrays.fill(data, 'a');
        data[4000] = 'b';
        final Multiset<Character> c = new Multiset<>();
        c.add('a', 3000);

        final char[] expected = new char[2000];
        Arrays.fill(expected, 'a');
        expected[1000] = 'b';
        assertArrayEquals(expected, CharStream.of(CharIterator.of(data)).difference(c).toArray());
        assertArrayEquals(expected, CharStream.of(data).difference(c).toArray());

        c.add('c', 2);
        final char[] expectedSym = Arrays.copyOf(expected, 2002);
        expectedSym[2000] = 'c';
        expectedSym[2001] = 'c';
        assertArrayEquals(expectedSym, CharStream.of(CharIterator.of(data)).symmetricDifference(c).toArray());
        assertArrayEquals(expectedSym, CharStream.of(data).symmetricDifference(c).toArray());

        // all of c removed exactly at a check-interval boundary, then the rest is emitted
        final Multiset<Character> exact = new Multiset<>();
        exact.add('a', 2048);
        assertEquals(5000 - 2048, CharStream.of(CharIterator.of(data)).difference(exact).count());
        assertEquals(5000 - 2048, CharStream.of(CharIterator.of(data)).symmetricDifference(exact).count());

        assertArrayEquals(new char[] { 'a', 'b', 'c', 0 }, CharStream.of('a', 'b', 'd').symmetricDifference(Arrays.asList('d', 'c', null)).toArray());
        assertArrayEquals(new char[] { 'b', 'a' }, CharStream.of('a', 'b', 'a', 'a').difference(Arrays.asList('a', 'a', "a", 97)).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G42-3: appendIfEmpty(Supplier) of an empty array-backed stream skips resumably
    // ---------------------------------------------------------------------------------------------------------------

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static CharStream emptyIteratorStream() {
        return new IteratorCharStream(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public char nextChar() {
                throw new NoSuchElementException();
            }
        }, false, null);
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<CharStream> failingOnce(final char failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> CharStream.range((char) 1, (char) 15).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + (int) x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final CharStream s) {
        final CharIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add((int) iter.nextChar());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        return out;
    }

    @Test
    public void testAppendIfEmpty_stepFinishesTheGapAfterAFailure() {
        for (final char failAt : new char[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(CharStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + (int) failAt);
            assertEquals(plain, arrayBacked, "failAt=" + (int) failAt);
        }

        // r175: [1, EX, 4, 8, 12] - the rest of the gap was dropped and the stride shifted
        assertEquals(Arrays.asList(1, "EX", 6, 10, 14), drainRetrying(CharStream.empty().appendIfEmpty(failingOnce((char) 3)).step(4)));
        assertEquals(Arrays.asList(1, 5, "EX", 10, 14), drainRetrying(CharStream.empty().appendIfEmpty(failingOnce((char) 6)).step(4)));

        // r175: SKIP_BY_OWN_ADVANCE
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(CharStream.empty().appendIfEmpty(CharStream::empty).iteratorEx()));
    }

    @Test
    public void testAppendIfEmpty_stepWithoutFailure() {
        final char[] expected = { 1, 5, 9, 13 };
        assertArrayEquals(expected, CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 1, (char) 15).map(x -> x)).step(4).toArray());
        assertArrayEquals(expected, CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 1, (char) 15)).step(4).toArray());
        assertArrayEquals(expected,
                CharStream.empty()
                        .appendIfEmpty(() -> CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5, (char) 6, (char) 7, (char) 8, (char) 9, (char) 10,
                                (char) 11, (char) 12, (char) 13, (char) 14))
                        .step(4)
                        .toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        final char[] gaps = { 0, 2000, 4000 };
        assertArrayEquals(gaps, CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 0, (char) 5000).map(x -> x)).step(2000).toArray());
        assertArrayEquals(gaps, CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 0, (char) 5000)).step(2000).toArray());

        // a supplied stream with an advance(n) of its own (cycled(..)), an empty one and a null one
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, CharStream.empty().appendIfEmpty(() -> CharStream.of('a', 'b', 'c').cycled(3)).step(4).toArray());
        assertArrayEquals(new char[0], CharStream.empty().appendIfEmpty(CharStream::empty).step(3).toArray());
        assertArrayEquals(new char[0], CharStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(new char[] { 'x', 'z' }, CharStream.of('x', 'y', 'z').appendIfEmpty(() -> CharStream.of('a')).step(2).toArray());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyDirectly() {
        final CharStream s = CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 0, (char) 10).map(x -> x));
        final CharIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0, iter.nextChar()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4, iter.nextChar());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testAppendIfEmpty_advanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final CharStream s = CharStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final CharIteratorEx iter = s.iteratorEx();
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
        final CharStream s = CharStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return CharStream.range((char) 0, (char) 10);
        });
        final CharIteratorEx iter = s.iteratorEx();

        assertEquals(0, iter.nextChar());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final CharStream s2 = CharStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return CharStream.range((char) 0, (char) 10);
        });
        final CharIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testAppendIfEmpty_stepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final CharStream s = CharStream.empty().appendIfEmpty(() -> CharStream.range((char) 0, (char) 20).map(x -> x).onClose(closed::incrementAndGet)).step(5);

        assertArrayEquals(new char[] { 0, 5, 10, 15 }, s.toArray());
        assertEquals(1, closed.get());

        final CharStream nonEmpty = CharStream.of('a', 'b');
        assertSame(nonEmpty, nonEmpty.appendIfEmpty(() -> CharStream.of('c')));
        assertEquals(2, nonEmpty.count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G42-4: array step(n) / asIntStream() toArray() on locals - same results
    // ---------------------------------------------------------------------------------------------------------------

    private static char[] sample(final int size) {
        final char[] a = new char[size];

        for (int i = 0; i < size; i++) {
            a[i] = (char) (i * 7919 + 13);
        }

        return a;
    }

    @Test
    public void testArrayStepToArray_overRangesStepsAndAfterNext() {
        final char[] a = sample(1000);

        for (final int[] range : new int[][] { { 0, 1 }, { 0, 2 }, { 0, 1000 }, { 17, 983 }, { 998, 1000 }, { 500, 501 } }) {
            final int from = range[0];
            final int to = range[1];

            for (final long step : new long[] { 2, 3, 7, 999, 1000, 1001, Integer.MAX_VALUE, Long.MAX_VALUE }) {
                final CharList expected = new CharList();

                for (long i = from; i < to; i += step) {
                    expected.add(a[(int) i]);

                    if (step >= to - i) {
                        break; // i + step would overflow for Long.MAX_VALUE
                    }
                }

                final String msg = from + ".." + to + " step " + step;
                assertArrayEquals(expected.toArray(), CharStream.of(a, from, to).step(step).toArray(), msg);
                assertEquals(expected, CharStream.of(a, from, to).step(step).toCharList(), msg);
                assertEquals(expected.size(), CharStream.of(a, from, to).step(step).count(), msg);

                // toArray() after the first element was taken: the rest of the stride
                final CharIteratorEx iter = CharStream.of(a, from, to).step(step).iteratorEx();
                assertEquals(expected.get(0), iter.nextChar(), msg);
                assertArrayEquals(expected.copy(1, expected.size()).toArray(), iter.toArray(), msg);
                assertFalse(iter.hasNext(), msg);
                assertArrayEquals(new char[0], iter.toArray(), msg);
            }
        }

        // an advance inside the stride, then the bulk copy
        final CharIteratorEx iter = CharStream.of(a).step(3).iteratorEx();
        iter.advance(5);
        assertEquals(a[15], iter.nextChar());
        final char[] rest = iter.toArray();
        assertEquals((1000 - 18 + 2) / 3, rest.length);
        assertEquals(a[18], rest[0]);
        assertEquals(a[999], rest[rest.length - 1]);
    }

    @Test
    public void testArrayAsIntStreamToArray_overRangesAndAfterAdvance() {
        final char[] a = sample(1000);
        a[3] = Character.MAX_VALUE;
        a[4] = 0;

        for (final int[] range : new int[][] { { 0, 0 }, { 0, 1 }, { 3, 3 }, { 0, 1000 }, { 17, 983 }, { 999, 1000 } }) {
            final int from = range[0];
            final int to = range[1];

            for (final int skip : new int[] { 0, 1, 5, 2000 }) {
                final int start = Math.min(to, from + skip);
                final int[] expected = new int[to - start];

                for (int i = 0; i < expected.length; i++) {
                    expected[i] = a[start + i];
                }

                final String msg = from + ".." + to + " skip " + skip;
                assertArrayEquals(expected, CharStream.of(a, from, to).asIntStream().skip(skip).toArray(), msg);
                assertEquals(expected.length, CharStream.of(a, from, to).asIntStream().skip(skip).toIntList().size(), msg);
            }
        }

        final IntIteratorEx iter = CharStream.of(a, 2, 18).asIntStream().iteratorEx();
        assertEquals(a[2], iter.nextInt());
        iter.advance(3);
        assertEquals(a[6], iter.nextInt());
        final int[] rest = iter.toArray();
        assertEquals(11, rest.length);
        assertEquals(Character.MAX_VALUE, CharStream.of(a, 3, 4).asIntStream().toArray()[0]);

        for (int i = 0; i < rest.length; i++) {
            assertEquals(a[7 + i], rest[i]);
        }

        assertFalse(iter.hasNext());
        assertArrayEquals(new int[0], iter.toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Measurements (out of the unit suite)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    @Tag("slow-test")
    public void perfArrayStepAndAsIntStreamToArray() {
        final char[] a = sample(1 << 20);
        long sink = 0;

        for (int round = 0; round < 5; round++) {
            final long t0 = System.nanoTime();

            for (int i = 0; i < 50; i++) {
                sink += CharStream.of(a).step(2).toArray().length;
                sink += CharStream.of(a).step(5).toArray().length;
            }

            final long t1 = System.nanoTime();

            for (int i = 0; i < 50; i++) {
                sink += CharStream.of(a).asIntStream().toArray().length;
            }

            final long t2 = System.nanoTime();
            System.out.println("round " + round + ": step toArray " + (t1 - t0) / 1_000_000 + " ms, asIntStream toArray " + (t2 - t1) / 1_000_000 + " ms");
        }

        assertTrue(sink > 0);
    }
}
