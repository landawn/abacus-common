package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;

/**
 * Deep review 2026-11-30, round 8 (T-2): the {@code step(n)} of the seven primitive streams resumes the unfinished gap
 * after a source failure, as {@code Stream.step} does since round 7 and as {@code Seq.step} does, while the gap is still
 * skipped by one call into the upstream ({@code <X>IteratorEx.advanceResumably}, which reports how much of the gap is
 * left). Upstreams with an advance of their own and no resumable one keep their bulk skip and count an interrupted skip
 * as done, as before.
 */
public class DeepReview20261130PrimitiveStepResumeTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /**
     * 1..n. The failAt-th call (1-based) fails once: of hasNext() for kind 'h', of next() for kind 'n' (throws before
     * the element is consumed) and for kind 'c' (the element is consumed, then the call throws).
     */
    private static final class Src {
        private final int n;
        private final char kind;
        private final int failAt;
        private int cursor = 0;
        private int hasNextCalls = 0;
        private int nextCalls = 0;

        Src(final int n, final char kind, final int failAt) {
            this.n = n;
            this.kind = kind;
            this.failAt = failAt;
        }

        boolean has() {
            if (kind == 'h' && ++hasNextCalls == failAt) {
                throw new IllegalStateException("hasNext#" + failAt);
            }

            return cursor < n;
        }

        int take() {
            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            if (kind == 'n' && ++nextCalls == failAt) {
                throw new IllegalStateException("next#" + failAt);
            }

            if (kind == 'c' && ++nextCalls == failAt) {
                cursor++;
                throw new IllegalStateException("next#" + failAt);
            }

            return ++cursor;
        }
    }

    private static IntIterator ints(final Src s) {
        return new IntIterator() {
            @Override
            public boolean hasNext() {
                return s.has();
            }

            @Override
            public int nextInt() {
                return s.take();
            }
        };
    }

    private static Iterator<Integer> objs(final Src s) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return s.has();
            }

            @Override
            public Integer next() {
                return s.take();
            }
        };
    }

    private static IntIterator failing(final int n, final char kind, final int failAt) {
        return ints(new Src(n, kind, failAt));
    }

    /** Iterates by hand, as a caller that catches a failure and carries on: "N=<element>" per element, "X" per failure. */
    private static String walk(final Iterator<?> iter, final boolean viaHasNext) {
        final StringBuilder sb = new StringBuilder();
        int failures = 0;

        for (int i = 0; i < 40; i++) {
            try {
                if (viaHasNext && !iter.hasNext()) {
                    break;
                }

                final Object next = iter.next();
                sb.append("N=").append(next instanceof final Character c ? (int) c.charValue() : ((Number) next).intValue()).append(' ');
            } catch (final NoSuchElementException e) {
                break;
            } catch (final RuntimeException e) {
                sb.append("X ");

                if (++failures > 3) {
                    break;
                }
            }
        }

        return sb.toString().trim();
    }

    /** Asserts the manual iteration of pipeline(failing(12, kind, failAt)) for kinds 'h' and 'n', with and without hasNext(). */
    private static void assertWalk(final String expected, final Function<IntIterator, IntStream> pipeline, final int failAt) {
        for (final char kind : new char[] { 'h', 'n' }) {
            for (final boolean viaHasNext : new boolean[] { true, false }) {
                assertEquals(expected, walk(pipeline.apply(failing(12, kind, failAt)).iterator(), viaHasNext),
                        "kind=" + kind + " failAt=" + failAt + " viaHasNext=" + viaHasNext);
            }
        }
    }

    /** 0..n-1, counting the calls it receives. */
    private static final class CountingIter extends IntIterator {
        private final int n;
        private int cursor = 0;
        private int hasNextCalls = 0;
        private int nextCalls = 0;

        CountingIter(final int n) {
            this.n = n;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return cursor < n;
        }

        @Override
        public int nextInt() {
            nextCalls++;

            if (cursor >= n) {
                throw new NoSuchElementException("source exhausted");
            }

            return cursor++;
        }
    }

    /**
     * 0..n-1 with a bulk advance; records the nextInt() calls and every advance(n). It reports a failure-atomic advance
     * once {@code atomicFrom} elements were consumed, and its advance fails once (consuming nothing) if asked to. It has
     * an advance of its own and no resumable one (ObjIteratorEx.SKIP_BY_OWN_ADVANCE).
     */
    private static class TrackingIter extends IntIteratorEx {
        private final int n;
        private final int atomicFrom;
        private int cursor = 0;
        private int nextCalls = 0;
        private boolean failNextAdvance = false;
        private final List<Long> advances = new ArrayList<>();

        TrackingIter(final int n, final int atomicFrom) {
            this.n = n;
            this.atomicFrom = atomicFrom;
        }

        @Override
        public boolean hasNext() {
            return cursor < n;
        }

        @Override
        public int nextInt() {
            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return cursor++;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return cursor >= atomicFrom;
        }

        @Override
        public void advance(final long count) {
            if (failNextAdvance) {
                failNextAdvance = false;
                throw new IllegalStateException("advance failed");
            }

            advances.add(count);
            cursor = count < n - cursor ? cursor + (int) count : n;
        }
    }

    /**
     * A TrackingIter that opts in to the counted walk of the default IntIteratorEx.advanceResumably
     * (ObjIteratorEx.SKIP_RESUMABLY), to exercise that walk and its re-check of the capability; unlike the stages of the
     * library, its resumable skip reads more than its own advance(n) does.
     */
    private static final class OptInTrackingIter extends TrackingIter {
        OptInTrackingIter(final int n, final int atomicFrom) {
            super(n, atomicFrom);
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            super.advanceResumably(n, left);
        }
    }

    private static int[] range(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    // ================================================================================================================
    // The audit scenarios of round 7, for IntStream: a plain IntIterator source
    // ================================================================================================================

    // The source's hasNext() fails once while step(3) skips the gap after its first element.
    // Was: "N=1 X N=3 N=6 N=9 N=12" (the gap was dropped before the non-atomic advance, so the retry skipped nothing
    // more and every later element came from a shifted stride).
    @Test
    public void testStep_resumesTheGapAfterAFailureInHasNext() {
        assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.of(failing(12, 'h', 2)).step(3).iterator(), false));
        assertEquals("N=1 X N=4 N=7 N=10", walk(Seq.<Integer, RuntimeException> of(objs(new Src(12, 'h', 2))).step(3).stream().iterator(), false));
    }

    // The source's nextInt() fails once (before consuming) on the first skipped element. Was: "N=1 X N=2 N=5 N=8 N=11".
    @Test
    public void testStep_resumesTheGapAfterAFailureInNext() {
        assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.of(failing(12, 'n', 2)).step(3).iterator(), false));
        assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.of(failing(12, 'n', 2)).step(3).iterator(), true));
        // ... and on the second skipped element: the first one is not skipped twice
        assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.of(failing(12, 'n', 3)).step(3).iterator(), false));
        assertEquals("N=1 X N=5 N=9", walk(IntStream.of(failing(12, 'n', 4)).step(4).iterator(), true));
    }

    // A failure deep inside a long gap: what was skipped before the failure stays skipped, the retried call skips
    // exactly the rest - over a plain IntIterator (counted in the wrapper's loop) and behind map() (the default walk,
    // which counts in runs of up to 1024 elements).
    @Test
    public void testStep_resumesALongGap() {
        for (final int failAt : new int[] { 1, 2, 1023, 1024, 1025, 1500, 2047, 2048, 2049, 2998, 2999 }) {
            for (final char kind : new char[] { 'h', 'n' }) {
                final String label = "kind=" + kind + " failAt=" + failAt;
                final int at = kind == 'h' ? failAt : failAt + 1;

                assertEquals("N=1 X N=3001 N=6001", walk(IntStream.of(failing(7000, kind, at)).step(3000).iterator(), false), label);
                assertEquals("N=1 X N=3001 N=6001", walk(IntStream.of(failing(7000, kind, at)).map(x -> x).step(3000).iterator(), false), label);
                assertEquals("N=1 X N=3001 N=6001",
                        walk(Seq.<Integer, RuntimeException> of(objs(new Src(7000, kind, at))).step(3000).stream().iterator(), false), label);
            }
        }
    }

    // Every combination of step, failure kind, failing call and iteration style gives what Seq gives - over a plain
    // IntIterator and behind map()/filter() (the default walk); a failure that consumed nothing never shifts the stride.
    @Test
    public void testStep_afterASourceFailure_sameAsSeq() {
        for (final int step : new int[] { 2, 3, 4, 7 }) {
            for (final char kind : new char[] { 'h', 'n', 'c' }) {
                for (int failAt = 1; failAt <= 9; failAt++) {
                    for (final boolean viaHasNext : new boolean[] { true, false }) {
                        final String label = "step(" + step + ") kind=" + kind + " failAt=" + failAt + " viaHasNext=" + viaHasNext;
                        final String expected = walk(Seq.<Integer, RuntimeException> of(objs(new Src(12, kind, failAt))).step(step).stream().iterator(),
                                viaHasNext);
                        final String actual = walk(IntStream.of(failing(12, kind, failAt)).step(step).iterator(), viaHasNext);

                        assertEquals(expected, actual, label);
                        assertEquals(
                                walk(Seq.<Integer, RuntimeException> of(objs(new Src(12, kind, failAt))).map(x -> x).step(step).stream().iterator(),
                                        viaHasNext),
                                walk(IntStream.of(failing(12, kind, failAt)).map(x -> x).step(step).iterator(), viaHasNext), "map " + label);
                        // (filter's next() asks the source's hasNext() itself, so its failures can land elsewhere than in Seq.of(..).step)
                        assertEquals(
                                walk(Seq.<Integer, RuntimeException> of(objs(new Src(12, kind, failAt))).filter(x -> true).step(step).stream().iterator(),
                                        viaHasNext),
                                walk(IntStream.of(failing(12, kind, failAt)).filter(x -> true).step(step).iterator(), viaHasNext), "filter " + label);

                        if (kind != 'c') {
                            for (final String token : actual.split(" ")) {
                                if (token.startsWith("N=")) {
                                    assertEquals(1, Integer.parseInt(token.substring(2)) % step, label + ": " + actual);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // A failure that consumed its element (here: the mapper of an upstream map() throws for the second skipped element)
    // cannot be told from one that consumed nothing: the element is not counted as skipped, so the retried call skips
    // one element more, in Seq and in IntStream alike. (Before, IntStream skipped nothing more after any failure.)
    @Test
    public void testStep_afterAFailureThatConsumedItsElement_sameAsSeq() {
        for (final boolean arrayBacked : new boolean[] { false, true }) {
            final AtomicInteger calls = new AtomicInteger();
            final int[] a = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
            final IntStream source = arrayBacked ? IntStream.of(a) : IntStream.of(IntIterator.of(a));
            final IntIterator iter = source.map(x -> {
                if (calls.incrementAndGet() == 3) {
                    throw new IllegalStateException("mapper failed at call 3");
                }

                return x;
            }).step(3).iterator();

            assertEquals("N=1 X N=5 N=8", walk(iter, true), "arrayBacked=" + arrayBacked);
        }

        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> iter = Seq.<Integer, RuntimeException> of(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).iterator()).map(x -> {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException("mapper failed at call 3");
            }

            return x;
        }).step(3).stream().iterator();

        assertEquals("N=1 X N=5 N=8", walk(iter, true));
    }

    // Without a failure nothing changes: elements, laziness (the gap is read on the way in to the next element) and the
    // number of source elements read.
    @Test
    public void testStep_resultsAndLazinessUnchanged() {
        for (int size = 0; size <= 20; size++) {
            for (int step = 1; step <= 7; step++) {
                final List<Integer> expectedList = new ArrayList<>();

                for (int i = 0; i < size; i += step) {
                    expectedList.add(i);
                }

                final int[] expected = expectedList.stream().mapToInt(Integer::intValue).toArray();
                final String label = "size=" + size + " step=" + step;
                final int n = size;

                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).map(x -> x).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).filter(x -> true).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(range(size)).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(IntIteratorEx.of(range(size))).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.defer(() -> IntStream.of(new CountingIter(n))).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).skip(0).limit(100).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).appendIfEmpty(() -> IntStream.empty()).step(step).toArray(), label);
                assertArrayEquals(expected, IntStream.of(new CountingIter(size)).ifEmpty(() -> {
                }).step(step).toArray(), label);
                assertEquals(expected.length, IntStream.of(new CountingIter(size)).step(step).count(), label);
                assertEquals(expectedList,
                        Seq.<Integer, RuntimeException> of(Arrays.asList(Arrays.stream(range(size)).boxed().toArray(Integer[]::new)).iterator())
                                .step(step)
                                .toList(),
                        label);
            }
        }

        final CountingIter source = new CountingIter(100);
        assertArrayEquals(new int[] { 0, 10 }, IntStream.of(source).step(10).limit(2).toArray());
        assertEquals(11, source.nextCalls); // the gap after the last taken element is not read

        final CountingIter source2 = new CountingIter(100);
        assertEquals(0, IntStream.of(source2).step(10).first().get());
        assertEquals(1, source2.nextCalls);

        // Each element is read once. The last gap already discovered the end of the source.
        final CountingIter source3 = new CountingIter(10);
        assertArrayEquals(new int[] { 0, 4, 8 }, IntStream.of(source3).step(4).toArray());
        assertEquals(10, source3.nextCalls);
        assertEquals(11, source3.hasNextCalls);

        // skip(1) and limit(..) in between: the same reads
        final CountingIter source4 = new CountingIter(10);
        assertArrayEquals(new int[] { 1, 5, 9 }, IntStream.of(source4).skip(1).limit(9).step(4).toArray());
        assertEquals(10, source4.nextCalls);
    }

    // A failure-atomic upstream (array-backed and the like) still gets one bulk advance per gap, and a failed advance,
    // which consumed nothing, is simply repeated by the retried call (unchanged) - with an advance of its own only and
    // with a resumable skip alike.
    @Test
    public void testStep_failureAtomicUpstream_bulkAdvancePerGap() {
        for (final boolean optIn : new boolean[] { false, true }) {
            final TrackingIter source = optIn ? new OptInTrackingIter(20, 0) : new TrackingIter(20, 0);
            assertArrayEquals(new int[] { 0, 5, 10, 15 }, IntStream.of(source).step(5).toArray());
            assertEquals(4, source.nextCalls);
            assertEquals(Arrays.asList(4L, 4L, 4L, 4L), source.advances);

            final TrackingIter source2 = optIn ? new OptInTrackingIter(20, 0) : new TrackingIter(20, 0);
            final IntIterator iter = IntStream.of(source2).step(5).iterator();
            assertEquals(0, iter.nextInt());
            source2.failNextAdvance = true;
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals(5, iter.nextInt());
            assertEquals(10, iter.nextInt());
            assertEquals(Arrays.asList(4L, 4L), source2.advances);
        }
    }

    // An upstream with an advance of its own and no resumable one is never read element by element: one advance per gap,
    // also when it is not failure-atomic, and a failure inside it counts the gap as skipped (unchanged).
    @Test
    public void testStep_upstreamWithItsOwnAdvance_unchanged() {
        final TrackingIter source = new TrackingIter(20, Integer.MAX_VALUE);
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(source));
        assertArrayEquals(new int[] { 0, 5, 10, 15 }, IntStream.of(source).step(5).toArray());
        assertEquals(4, source.nextCalls);
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), source.advances);

        final TrackingIter source2 = new TrackingIter(20, Integer.MAX_VALUE);
        final IntIterator iter = IntStream.of(source2).step(5).iterator();
        assertEquals(0, iter.nextInt());
        source2.failNextAdvance = true;
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, iter.nextInt()); // the gap was dropped
        assertEquals(6, iter.nextInt());
        assertEquals(Arrays.asList(4L), source2.advances);

        // A widening conversion must still delegate an opaque custom advance in one call.
        final TrackingIter source3 = new TrackingIter(10_000, Integer.MAX_VALUE);
        assertArrayEquals(new double[] { 0, 5000 }, IntStream.of(source3).asLongStream().asDoubleStream().step(5000).toArray());
        assertEquals(Arrays.asList(4999L, 4999L), source3.advances);
    }

    @Test
    public void testWideningPreservesResumableGaps() {
        for (final boolean viaHasNext : new boolean[] { true, false }) {
            final String expected = "N=1 X N=4 N=7 N=10";
            assertEquals(expected, walk(IntStream.of(failing(12, 'n', 2)).asLongStream().step(3).iterator(), viaHasNext));
            assertEquals(expected, walk(IntStream.of(failing(12, 'n', 3)).asFloatStream().asDoubleStream().step(3).iterator(), viaHasNext));
            assertEquals(expected, walk(IntStream.of(failing(12, 'n', 3)).asLongStream().asFloatStream().boxed().step(3).iterator(), viaHasNext));
        }
    }

    // An upstream whose resumable skip is the default walk (here a test iterator that opts in) is walked, and the walk
    // re-checks the capability every 1024 skipped elements and hands the rest of the gap to the bulk advance, as skip(n)
    // and Seq.step do.
    @Test
    public void testStep_walkedGapSwitchesToTheBulkAdvance() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final TrackingIter source = new OptInTrackingIter(20_000, 10);
            assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(source));

            assertArrayEquals(new int[] { 0, 5000, 10_000, 15_000 }, IntStream.of(source).step(5000).toArray());

            // gap 1: 4999 to skip; 903 are walked until the remaining gap (4096) is a multiple of 1024, the rest is one
            // advance; the later gaps start on an upstream that already is failure-atomic.
            assertEquals(Arrays.asList(4096L, 4999L, 4999L, 4999L), source.advances);
            assertEquals(4 + 903, source.nextCalls);

            // a gap that never meets the capability is walked to its end
            final TrackingIter source2 = new OptInTrackingIter(7000, Integer.MAX_VALUE);
            assertArrayEquals(new int[] { 0, 3000, 6000 }, IntStream.of(source2).step(3000).toArray());
            assertTrue(source2.advances.isEmpty());
            assertEquals(7000, source2.nextCalls);

            // the advance after the switch fails once (having consumed nothing): the retried call repeats exactly that
            // advance
            final TrackingIter source3 = new OptInTrackingIter(20_000, 10);
            source3.failNextAdvance = true;
            final IntIterator iter = IntStream.of(source3).step(5000).iterator();
            assertEquals(0, iter.nextInt());
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals(1 + 903, source3.nextCalls);
            assertTrue(source3.advances.isEmpty());
            assertEquals(5000, iter.nextInt());
            assertEquals(Arrays.asList(4096L), source3.advances);
            assertEquals(1 + 903 + 1, source3.nextCalls);

            // a gap larger than one round of a cycled source (cycled() has an advance of its own: unchanged results)
            final List<Integer> expected = new ArrayList<>();

            for (int i = 0; i < 4; i++) {
                expected.add((i * 3001) % 7);
            }

            assertEquals(expected, IntStream.of(IntIterator.of(range(7))).cycled().step(3001).limit(4).boxed().toList());
            assertEquals(expected, Seq.<Integer, RuntimeException> of(Arrays.asList(0, 1, 2, 3, 4, 5, 6).iterator()).cycled().step(3001).limit(4).toList());
        });
    }

    // ================================================================================================================
    // The upstream reports how far its skip got
    // ================================================================================================================

    // An IntIterator that is an IteratorEx but not an IntIteratorEx, inside IntStream.of(IntIterator): one whose advance
    // is the inherited next() loop is read through hasNext()/nextInt() and counted, so the retried call resumes the gap;
    // one with an advance of its own is skipped by it, once per gap, and a failure inside it counts the gap as skipped
    // (unchanged).
    @Test
    public void testStep_iteratorExThatIsNotAnIntIteratorEx() {
        final IntIterator delegate = failing(12, 'n', 2);

        final class Walked extends IntIterator implements IteratorEx<Integer> {
            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public int nextInt() {
                return delegate.nextInt();
            }
        }

        final Walked walked = new Walked();
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(walked));
        assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.of(walked).step(3).iterator(), true));

        final List<Long> advances = new ArrayList<>();
        final IntIterator delegate2 = failing(12, 'n', 2);

        final class OwnAdvance extends IntIterator implements IteratorEx<Integer> {
            @Override
            public boolean hasNext() {
                return delegate2.hasNext();
            }

            @Override
            public int nextInt() {
                return delegate2.nextInt();
            }

            @Override
            public void advance(final long n) {
                advances.add(n);
                IteratorEx.super.advance(n);
            }
        }

        final OwnAdvance ownAdvance = new OwnAdvance();
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(ownAdvance));
        assertEquals("N=1 X N=2 N=5 N=8 N=11", walk(IntStream.of(ownAdvance).step(3).iterator(), true));
        assertEquals(Arrays.asList(2L, 2L, 2L, 2L, 2L), advances); // the first one failed
    }

    // The stages that only pass the skip on to their upstream (as their advance(n) does) pass the resumable skip on:
    // behind them the retried call resumes the gap too. (Was: the stride shifted, as without them.)
    @Test
    public void testStep_passThroughStages_resumeTheGap() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertWalk("N=2 X N=5 N=8 N=11", s -> IntStream.of(s).skip(1).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> IntStream.of(s).limit(10).step(3), 2);
            assertWalk("N=1 X N=4 N=7", s -> IntStream.of(s).limit(9).step(3), 2);
            assertWalk("N=1 X N=4 N=7 N=10", s -> IntStream.of(s).appendIfEmpty(() -> IntStream.of(-1)).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> IntStream.of(s).ifEmpty(() -> {
            }).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> IntStream.defer(() -> IntStream.of(s)).step(3), 2);
            assertWalk("N=1 X N=4 N=7 N=10", s -> IntStream.of(s).skip(0).limit(100).appendIfEmpty(() -> IntStream.of(-1)).step(3), 3);
            assertWalk("N=1 X N=5 N=9", s -> IntStream.of(s).step(2).step(2), 2);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(new IntIterAsObj(s)).mapToInt(x -> x).step(3), 2);

            // the supplied stream is resumed as well
            assertEquals("N=1 X N=4 N=7 N=10",
                    walk(IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.of(failing(12, 'n', 2))).step(3).iterator(), true));
            // ... and by the appendIfEmpty(Supplier) of an array-backed stream (deep review 2026-12-04 G28-1; it had an advance
            // of its own and no resumable one, and gave "N=1 X N=2 N=5 N=8 N=11")
            assertEquals("N=1 X N=4 N=7 N=10", walk(IntStream.empty().appendIfEmpty(() -> IntStream.of(failing(12, 'n', 2))).step(3).iterator(), true));

            // a cycled source inside its first round, behind limit(..), which reads its gaps element by element
            assertEquals("N=1 X N=4 N=7 N=10 N=1 N=4 N=7 N=10 N=1 N=4", walk(IntStream.of(failing(12, 'n', 2)).cycled().limit(30).step(3).iterator(), true));
            // A direct cycle has the same first-round position as its limited view.
            assertEquals("N=1 X N=4 N=7 N=10 N=1 N=4 N=7 N=10 N=1 N=4", walk(IntStream.of(failing(12, 'n', 2)).cycled().step(3).limit(10).iterator(), true));
        });
    }

    /** A plain Iterator of Integer over an IntIterator. */
    private static final class IntIterAsObj implements Iterator<Integer> {
        private final IntIterator iter;

        IntIterAsObj(final IntIterator iter) {
            this.iter = iter;
        }

        @Override
        public boolean hasNext() {
            return iter.hasNext();
        }

        @Override
        public Integer next() {
            return iter.nextInt();
        }
    }

    // A resumable primitive source keeps its unfinished gap across object and deferred adapters,
    // just as a source that advances through the default nextInt() loop does.
    @Test
    public void testStep_primitiveIteratorInsideAnObjectStream() {
        assertEquals("N=1 X N=4 N=7 N=10",
                walk(Stream.of((Iterator<Integer>) IntStream.of(failing(12, 'n', 2)).map(x -> x).iteratorEx()).step(3).iterator(), true));
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of((Iterator<Integer>) IntStream.of(failing(12, 'n', 2)).iteratorEx()).step(3).iterator(), true));
        assertEquals("N=1 X N=4 N=7 N=10",
                walk(Stream.of(ObjIteratorEx.<Integer> defer(() -> IntIteratorEx.of(failing(12, 'n', 2)))).step(3).iterator(), true));
        assertEquals(Arrays.asList(0, 4, 8), Stream.of((Iterator<Integer>) IntIteratorEx.of(range(11))).step(4).toList());
        assertEquals(Arrays.asList(0, 4, 8), Stream.of(ObjIteratorEx.<Integer> defer(() -> IntIteratorEx.of(range(11)))).step(4).toList());
    }

    private static final AtomicInteger CALLBACKS = new AtomicInteger();

    private static int counted(final int x) {
        CALLBACKS.incrementAndGet();
        return x;
    }

    /** The callbacks run by stream.step(5).toArray() (and the size of its result), as "callbacks/size". */
    private static String callbacksOfStep5(final Supplier<IntStream> stream) {
        CALLBACKS.set(0);
        final int size = stream.get().step(5).toArray().length;
        return CALLBACKS.get() + "/" + size;
    }

    private static IntIterator plain(final int n) {
        return IntIterator.of(range(n));
    }

    // No callback runs on a skipped element where it did not before: the mappers, peeks and predicates that step(5)
    // runs over 100 elements are counted as on the base (the numbers are the base's, from a probe run with --base).
    @Test
    public void testStep_noExtraCallbackOnSkippedElements() {
        final int[] ints = range(100);
        final Integer[] boxed = Arrays.stream(ints).boxed().toArray(Integer[]::new);
        final Map<String, String> expected = new LinkedHashMap<>();
        final Map<String, Supplier<IntStream>> pipelines = new LinkedHashMap<>();

        pipelines.put("ArrayIntStream.map", () -> IntStream.of(ints).map(DeepReview20261130PrimitiveStepResumeTest::counted));
        expected.put("ArrayIntStream.map", "100/20");
        pipelines.put("IteratorIntStream.map", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted));
        expected.put("IteratorIntStream.map", "100/20");
        pipelines.put("IteratorIntStream.peek", () -> IntStream.of(plain(100)).peek(x -> CALLBACKS.incrementAndGet()));
        expected.put("IteratorIntStream.peek", "100/20");
        pipelines.put("IteratorIntStream.filter", () -> IntStream.of(plain(100)).filter(x -> counted(x) >= 0));
        expected.put("IteratorIntStream.filter", "100/20");
        pipelines.put("ArrayIntStream.dropWhile", () -> IntStream.of(ints).dropWhile(x -> counted(x) < 3));
        expected.put("ArrayIntStream.dropWhile", "4/20");
        pipelines.put("IteratorIntStream.dropWhile", () -> IntStream.of(plain(100)).dropWhile(x -> counted(x) < 3));
        expected.put("IteratorIntStream.dropWhile", "4/20");
        pipelines.put("ArrayStream.mapToInt", () -> Stream.of(boxed).mapToInt(DeepReview20261130PrimitiveStepResumeTest::counted));
        expected.put("ArrayStream.mapToInt", "100/20");
        pipelines.put("IteratorStream.mapToInt", () -> Stream.of(Arrays.asList(boxed).iterator()).mapToInt(DeepReview20261130PrimitiveStepResumeTest::counted));
        expected.put("IteratorStream.mapToInt", "100/20");
        pipelines.put("IntStream.from(jdk)", () -> IntStream.from(java.util.stream.IntStream.of(ints).map(DeepReview20261130PrimitiveStepResumeTest::counted)));
        expected.put("IntStream.from(jdk)", "100/20");
        pipelines.put("IntStream.range.map", () -> IntStream.range(0, 100).map(DeepReview20261130PrimitiveStepResumeTest::counted));
        expected.put("IntStream.range.map", "100/20");
        pipelines.put("IteratorIntStream.map.skip(3)", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).skip(3));
        expected.put("IteratorIntStream.map.skip(3)", "100/20");
        pipelines.put("IteratorIntStream.map.limit(80)", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).limit(80));
        expected.put("IteratorIntStream.map.limit(80)", "80/16");
        pipelines.put("ArrayIntStream.map.limit(80)", () -> IntStream.of(ints).map(DeepReview20261130PrimitiveStepResumeTest::counted).limit(80));
        expected.put("ArrayIntStream.map.limit(80)", "80/16");
        pipelines.put("IteratorIntStream.map.appendIfEmpty",
                () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).appendIfEmpty(IntStream::empty));
        expected.put("IteratorIntStream.map.appendIfEmpty", "100/20");
        pipelines.put("IteratorIntStream.map.ifEmpty", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).ifEmpty(() -> {
        }));
        expected.put("IteratorIntStream.map.ifEmpty", "100/20");
        pipelines.put("IntStream.defer(map)", () -> IntStream.defer(() -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted)));
        expected.put("IntStream.defer(map)", "100/20");
        pipelines.put("IteratorIntStream.map.cycled.limit(300)",
                () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).cycled().limit(300));
        expected.put("IteratorIntStream.map.cycled.limit(300)", "100/60");
        pipelines.put("IteratorIntStream.map.top(50)", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).top(50));
        expected.put("IteratorIntStream.map.top(50)", "100/10");
        pipelines.put("IteratorIntStream.flatMap", () -> IntStream.of(plain(100)).flatMap(x -> IntStream.of(counted(x))));
        expected.put("IteratorIntStream.flatMap", "100/20");
        pipelines.put("IteratorIntStream.map.asLongStream.mapToInt",
                () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).asLongStream().mapToInt(x -> (int) x));
        expected.put("IteratorIntStream.map.asLongStream.mapToInt", "100/20");
        pipelines.put("IteratorIntStream.map.step(2)", () -> IntStream.of(plain(100)).map(DeepReview20261130PrimitiveStepResumeTest::counted).step(2));
        expected.put("IteratorIntStream.map.step(2)", "100/10");

        for (final Map.Entry<String, Supplier<IntStream>> e : pipelines.entrySet()) {
            assertEquals(expected.get(e.getKey()), callbacksOfStep5(e.getValue()), e.getKey());
        }

        // one advance(n) per gap, as before: these classes have an advance of their own and no resumable one
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntStream.from(java.util.stream.IntStream.of(ints)).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntStream.range(0, 10).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntStream.of(plain(10)).sorted().iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntStream.of(plain(10)).top(3).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntIteratorEx.empty()));
        // ... these are read by next(), or skip resumably as their advance does
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).asLongStream().iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).cycled().iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(IntStream.of(plain(10)).map(x -> x).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(IntStream.of(plain(10)).filter(x -> true).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(Stream.of(boxed).mapToInt(x -> x).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntIteratorEx.of(ints)));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntIteratorEx.from(Arrays.asList(boxed).iterator())));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).skip(1).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).limit(5).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).appendIfEmpty(IntStream::empty).iteratorEx()));
        // (deep review 2026-12-04 G28-1: the array-backed appendIfEmpty(Supplier) as well; it was SKIP_BY_OWN_ADVANCE)
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.empty().appendIfEmpty(IntStream::empty).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(plain(10)).ifEmpty(() -> {
        }).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.defer(() -> IntStream.of(plain(10))).iteratorEx()));
        // (the object iterators are classified as in round 7)
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(Stream.of(Arrays.asList(boxed).iterator()).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(Stream.of(Arrays.asList(boxed).iterator()).map(x -> x).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(IntStream.of(ints).boxed().iteratorEx()));
    }

    // advanceResumably(n, left) called directly: n <= 0 skips nothing, a source shorter than n is exhausted, and a
    // failure reports in left[0] the elements not consumed. A walk that reached the end records END_OF_SOURCE over a plain
    // IntIterator (the wrapper's loop), the default walk (map), the array iterator, a failure-atomic iterator, the
    // forwarding stages and a deferred iterator; and advanceAsBefore for an iterator with an advance of its own.
    @Test
    public void testAdvanceResumably_directCalls() {
        final long[] left = { 99 };

        // a plain IntIterator
        final CountingIter plain = new CountingIter(5);
        final IntIteratorEx wrapper = IntIteratorEx.of(plain);
        wrapper.advanceResumably(0, left);
        wrapper.advanceResumably(-3, left);
        assertEquals(0, plain.nextCalls);
        wrapper.advanceResumably(2, left);
        assertEquals(2, plain.nextCalls);
        assertEquals(2, wrapper.nextInt());
        wrapper.advanceResumably(10, left);
        assertEquals(ObjIteratorEx.END_OF_SOURCE, left[0]);
        assertFalse(wrapper.hasNext());

        final IntIteratorEx failingWrapper = IntIteratorEx.of(failing(10, 'n', 3));
        assertThrows(IllegalStateException.class, () -> failingWrapper.advanceResumably(5, left));
        assertEquals(3, left[0]); // elements 1 and 2 were skipped, the read of 3 failed
        failingWrapper.advanceResumably(left[0], left);
        assertEquals(6, failingWrapper.nextInt());

        // the default walk
        final IntIteratorEx mapped = IntStream.of(failing(10, 'n', 3)).map(x -> x * 10).iteratorEx();
        mapped.advanceResumably(-1, left);
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> mapped.advanceResumably(5, left));
        assertEquals(3, left[0]);
        mapped.advanceResumably(left[0], left);
        assertEquals(60, mapped.nextInt());
        mapped.advanceResumably(Long.MAX_VALUE, left);
        assertFalse(mapped.hasNext());

        // a skip of one element (step(2): a path of its own in the wrapper, the default walk and limit): a failure leaves it
        final IntIteratorEx one = IntIteratorEx.of(failing(3, 'h', 1));
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> one.advanceResumably(1, left));
        assertEquals(1, left[0]);
        one.advanceResumably(1, left);
        assertEquals(2, one.nextInt());
        one.advanceResumably(1, left);
        one.advanceResumably(1, left); // the source ended inside the skip
        assertFalse(one.hasNext());

        final IntIteratorEx oneMapped = IntStream.of(failing(5, 'n', 1)).map(x -> x).iteratorEx();
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> oneMapped.advanceResumably(1, left));
        assertEquals(1, left[0]);
        oneMapped.advanceResumably(1, left);
        assertEquals(2, oneMapped.nextInt());

        final IntIteratorEx oneLimited = IntStream.of(failing(5, 'c', 1)).limit(4).iteratorEx();
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> oneLimited.advanceResumably(1, left));
        assertEquals(1, left[0]); // element 1 was consumed by the failing read: as in Seq, it is not counted as skipped
        oneLimited.advanceResumably(1, left);
        assertEquals(3, oneLimited.nextInt());

        // the array iterator: one cursor move
        final IntIteratorEx array = IntIteratorEx.of(0, 1, 2, 3, 4, 5);
        array.advanceResumably(0, left);
        assertEquals(0, array.nextInt());
        array.advanceResumably(2, left);
        assertEquals(3, array.nextInt());
        array.advanceResumably(9, left);
        assertFalse(array.hasNext());

        // a failure-atomic iterator: one advance; a failed advance consumed nothing, so all of n is left
        final TrackingIter tracking = new OptInTrackingIter(10, 0);
        tracking.failNextAdvance = true;
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> tracking.advanceResumably(4, left));
        assertEquals(4, left[0]);
        assertEquals(0, tracking.nextInt());

        // skip(..): a failure while its prefix is skipped skipped nothing of n
        final IntIteratorEx skipped = IntStream.of(failing(10, 'n', 1)).skip(2).iteratorEx();
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> skipped.advanceResumably(3, left));
        assertEquals(3, left[0]);
        skipped.advanceResumably(left[0], left);
        assertEquals(6, skipped.nextInt());

        // limit(..): counted in its own loop, and nothing beyond the limit
        final IntIteratorEx limited = IntStream.of(failing(10, 'h', 3)).limit(6).iteratorEx();
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> limited.advanceResumably(4, left));
        assertEquals(2, left[0]); // elements 1 and 2 were skipped, the third hasNext() failed
        limited.advanceResumably(left[0], left);
        assertEquals(5, limited.nextInt());
        limited.advanceResumably(100, left);
        assertFalse(limited.hasNext());

        // an iterator with an advance of its own and no resumable one is skipped by that advance (advanceAsBefore): an
        // interrupted skip counts as done, unless the advance is failure-atomic (which consumed nothing)
        final TrackingIter atomic = new TrackingIter(10, 0);
        atomic.failNextAdvance = true;
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.advanceAsBefore(atomic, 4, left));
        assertEquals(4, left[0]);
        final TrackingIter nonAtomic = new TrackingIter(10, Integer.MAX_VALUE);
        nonAtomic.failNextAdvance = true;
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.advanceAsBefore(nonAtomic, 4, left));
        assertEquals(0, left[0]);

        // a deferred iterator: n <= 0 does not invoke the supplier; a failing supplier skipped nothing
        final AtomicInteger supplied = new AtomicInteger();
        final IntIteratorEx deferred = IntIteratorEx.deferEx(() -> {
            supplied.incrementAndGet();
            return IntIteratorEx.of(failing(10, 'n', 2));
        });
        deferred.advanceResumably(0, left);
        assertEquals(0, supplied.get());
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> deferred.advanceResumably(3, left));
        assertEquals(2, left[0]); // element 1 was skipped, the read of 2 failed
        assertEquals(1, supplied.get());
        deferred.advanceResumably(left[0], left);
        assertEquals(4, deferred.nextInt());

        final Supplier<IntIteratorEx> failingSupplier = () -> {
            throw new IllegalStateException("supplier failed");
        };
        final IntIteratorEx failingDeferred = IntIteratorEx.deferEx(failingSupplier);
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> failingDeferred.advanceResumably(3, left));
        assertEquals(3, left[0]);
    }

    // ================================================================================================================
    // The seven primitive types alike
    // ================================================================================================================

    @FunctionalInterface
    private interface Pipeline {
        /** variant: 0 plain source, 1 map, 2 filter, 3 defer, 4 skip(1), 5 limit(10), 6 appendIfEmpty, 7 ifEmpty. */
        Iterator<?> apply(Src s, int variant, int step);
    }

    private static final int VARIANTS = 8;

    /** The same pipeline over Seq (null for defer, appendIfEmpty and ifEmpty). */
    private static Iterator<?> seq(final Src s, final int variant, final int step) {
        Seq<Integer, RuntimeException> q = Seq.of(objs(s));

        if (variant == 1) {
            q = q.map(x -> x);
        } else if (variant == 2) {
            q = q.filter(x -> true);
        } else if (variant == 4) {
            q = q.skip(1);
        } else if (variant == 5) {
            q = q.limit(10);
        } else if (variant != 0) {
            return null;
        }

        return q.step(step).stream().iterator();
    }

    /** The same pipeline over the object Stream (whose step resumes its gap since round 7). */
    private static Iterator<?> stream(final Src s, final int variant, final int step) {
        final Stream<Integer> x = Stream.of(objs(s));

        return (variant == 1 ? x.map(e -> e)
                : variant == 2 ? x.filter(e -> true)
                        : variant == 3 ? Stream.defer(() -> x)
                                : variant == 4 ? x.skip(1)
                                        : variant == 5 ? x.limit(10)
                                                : variant == 6 ? x.appendIfEmpty(() -> Stream.<Integer> empty()) : variant == 7 ? x.ifEmpty(() -> {
                                                }) : x).step(step).iterator();
    }

    private static final Map<String, Pipeline> FAMILIES = new LinkedHashMap<>();

    static {
        FAMILIES.put("int", (s, v, st) -> {
            final IntStream x = IntStream.of(new IntIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public int nextInt() {
                    return s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? IntStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(IntStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("long", (s, v, st) -> {
            final LongStream x = LongStream.of(new LongIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public long nextLong() {
                    return s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? LongStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(LongStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("double", (s, v, st) -> {
            final DoubleStream x = DoubleStream.of(new DoubleIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public double nextDouble() {
                    return s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? DoubleStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(DoubleStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("float", (s, v, st) -> {
            final FloatStream x = FloatStream.of(new FloatIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public float nextFloat() {
                    return s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? FloatStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(FloatStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("short", (s, v, st) -> {
            final ShortStream x = ShortStream.of(new ShortIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public short nextShort() {
                    return (short) s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? ShortStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(ShortStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("char", (s, v, st) -> {
            final CharStream x = CharStream.of(new CharIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public char nextChar() {
                    return (char) s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? CharStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(CharStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
        FAMILIES.put("byte", (s, v, st) -> {
            final ByteStream x = ByteStream.of(new ByteIterator() {
                @Override
                public boolean hasNext() {
                    return s.has();
                }

                @Override
                public byte nextByte() {
                    return (byte) s.take();
                }
            });

            return (v == 1 ? x.map(e -> e)
                    : v == 2 ? x.filter(e -> true)
                            : v == 3 ? ByteStream.defer(() -> x)
                                    : v == 4 ? x.skip(1) : v == 5 ? x.limit(10) : v == 6 ? x.appendIfEmpty(ByteStream::empty) : v == 7 ? x.ifEmpty(() -> {
                                    }) : x).step(st).iterator();
        });
    }

    // The parity matrix: for each of the seven primitive types, over a plain source and behind map, filter, defer,
    // skip(1), limit(10), appendIfEmpty and ifEmpty, every step, failure kind, failing call and iteration style gives
    // what the object Stream gives for the same pipeline, and what Seq gives where Seq has the same stages.
    @Test
    public void testStep_allSevenTypes_sameAsSeq() {
        for (final Map.Entry<String, Pipeline> family : FAMILIES.entrySet()) {
            for (int variant = 0; variant < VARIANTS; variant++) {
                for (final int step : new int[] { 2, 3, 5 }) {
                    for (final char kind : new char[] { 'h', 'n', 'c' }) {
                        for (int failAt = 1; failAt <= 7; failAt++) {
                            for (final boolean viaHasNext : new boolean[] { true, false }) {
                                final String label = family.getKey() + " variant=" + variant + " step(" + step + ") kind=" + kind + " failAt=" + failAt
                                        + " viaHasNext=" + viaHasNext;

                                final String actual = walk(family.getValue().apply(new Src(12, kind, failAt), variant, step), viaHasNext);
                                final Iterator<?> seq = seq(new Src(12, kind, failAt), variant, step);

                                assertEquals(walk(stream(new Src(12, kind, failAt), variant, step), viaHasNext), actual, "Stream " + label);

                                if (seq != null) {
                                    assertEquals(walk(seq, viaHasNext), actual, "Seq " + label);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ... and the same classification for the seven types: the plain-source wrapper, the array iterator, the forwarding
    // stages, iterator-backed cycles and defer skip resumably, map/filter are read by next().
    @Test
    public void testSkipKind_allSevenTypes() {
        final List<Iterator<?>> resumable = Arrays.asList(LongStream.of(LongIterator.of(1, 2)).iteratorEx(), LongIteratorEx.of(1L, 2L),
                LongStream.of(LongIterator.of(1, 2)).skip(1).iteratorEx(), LongStream.of(LongIterator.of(1, 2)).limit(1).iteratorEx(),
                LongStream.defer(LongStream::empty).iteratorEx(), DoubleStream.of(DoubleIterator.of(1, 2)).iteratorEx(), DoubleIteratorEx.of(1d, 2d),
                DoubleStream.of(DoubleIterator.of(1, 2)).skip(1).iteratorEx(),
                DoubleStream.of(DoubleIterator.of(1, 2)).appendIfEmpty(DoubleStream::empty).iteratorEx(), FloatStream.of(FloatIterator.of(1, 2)).iteratorEx(),
                FloatIteratorEx.of(1f, 2f), FloatStream.of(FloatIterator.of(1, 2)).ifEmpty(() -> {
                }).iteratorEx(), ShortStream.of(ShortIterator.of((short) 1)).iteratorEx(), ShortIteratorEx.of((short) 1, (short) 2),
                ShortStream.of(ShortIterator.of((short) 1)).limit(1).iteratorEx(), CharStream.of(CharIterator.of('a')).iteratorEx(),
                CharIteratorEx.of('a', 'b'), CharStream.defer(CharStream::empty).iteratorEx(), ByteStream.of(ByteIterator.of((byte) 1)).iteratorEx(),
                ByteIteratorEx.of((byte) 1, (byte) 2), ByteStream.of(ByteIterator.of((byte) 1)).skip(1).iteratorEx(),
                LongStream.of(LongIterator.of(1, 2)).cycled().iteratorEx(), DoubleStream.of(DoubleIterator.of(1, 2)).cycled().iteratorEx(),
                FloatStream.of(FloatIterator.of(1, 2)).cycled().iteratorEx(), ShortStream.of(ShortIterator.of((short) 1)).cycled().iteratorEx(),
                CharStream.of(CharIterator.of('a')).cycled().iteratorEx(), ByteStream.of(ByteIterator.of((byte) 1)).cycled().iteratorEx());

        for (final Iterator<?> iter : resumable) {
            assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter), iter.getClass().getName());
        }

        final List<Iterator<?>> byNext = Arrays.asList(LongStream.of(LongIterator.of(1, 2)).map(x -> x).iteratorEx(),
                DoubleStream.of(DoubleIterator.of(1, 2)).filter(x -> true).iteratorEx(), FloatStream.of(FloatIterator.of(1, 2)).map(x -> x).iteratorEx(),
                ShortStream.of(ShortIterator.of((short) 1)).map(x -> x).iteratorEx(), CharStream.of(CharIterator.of('a')).filter(x -> true).iteratorEx(),
                ByteStream.of(ByteIterator.of((byte) 1)).map(x -> x).iteratorEx());

        for (final Iterator<?> iter : byNext) {
            assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(iter), iter.getClass().getName());
        }

        final List<Iterator<?>> ownAdvance = Arrays.asList(LongIteratorEx.empty(), CharIteratorEx.empty());

        for (final Iterator<?> iter : ownAdvance) {
            assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(iter), iter.getClass().getName());
        }

        // results without a failure are unchanged for every type
        assertEquals("N=1 N=4 N=7 N=10", walk(LongStream.of(LongIterator.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)).step(3).iterator(), true));
        assertEquals("N=1 N=4 N=7 N=10", walk(DoubleStream.of(DoubleIterator.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)).map(x -> x).step(3).iterator(), true));
        assertEquals("N=1 N=4 N=7 N=10", walk(FloatStream.of(FloatIteratorEx.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)).step(3).iterator(), true));
        assertEquals("N=97 N=100 N=103", walk(CharStream.of(CharIterator.of("abcdefghi".toCharArray())).skip(0).step(3).iterator(), true));
    }
}
