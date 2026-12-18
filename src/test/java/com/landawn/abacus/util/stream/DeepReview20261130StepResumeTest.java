package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Throwables;

/**
 * Deep review 2026-11-30, round 7: {@code Stream.step(n)} resumes the unfinished gap after a source failure, as
 * {@code Seq.step} does, while the gap is still skipped by one call into the upstream
 * ({@code ObjIteratorEx.advanceResumably}, which reports how much of the gap is left). Stages that skip in bulk without
 * being failure-atomic keep their bulk skip and count an interrupted skip as done, as before.
 */
public class DeepReview20261130StepResumeTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @SafeVarargs
    private static <T> Iterator<T> it(final T... a) {
        return new ArrayList<>(Arrays.asList(a)).iterator();
    }

    private static Iterator<Integer> range(final int n) {
        return new CountingIter(n);
    }

    /**
     * 1..n. The failAt-th call (1-based) fails once: of hasNext() for kind 'h', of next() for kind 'n' (throws before
     * the element is consumed) and for kind 'c' (the element is consumed, then the call throws).
     */
    private static Iterator<Integer> failing(final int n, final char kind, final int failAt) {
        return new Iterator<>() {
            private int cursor = 0;
            private int hasNextCalls = 0;
            private int nextCalls = 0;

            @Override
            public boolean hasNext() {
                if (kind == 'h' && ++hasNextCalls == failAt) {
                    throw new IllegalStateException("hasNext#" + failAt);
                }

                return cursor < n;
            }

            @Override
            public Integer next() {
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
        };
    }

    /** A collection whose iterator is the given one (Stream.of(Collection) reads it through ObjIteratorEx.of(Collection)). */
    private static Collection<Integer> collectionOf(final Iterator<Integer> iter) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return iter;
            }

            @Override
            public int size() {
                return 12;
            }
        };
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
                sb.append("N=").append(next).append(' ');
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
    private static void assertWalk(final String expected, final Function<Iterator<Integer>, Stream<?>> pipeline, final int failAt) {
        for (final char kind : new char[] { 'h', 'n' }) {
            for (final boolean viaHasNext : new boolean[] { true, false }) {
                assertEquals(expected, walk(pipeline.apply(failing(12, kind, failAt)).iterator(), viaHasNext),
                        "kind=" + kind + " failAt=" + failAt + " viaHasNext=" + viaHasNext);
            }
        }
    }

    /** 0..n-1, counting the calls it receives. */
    private static final class CountingIter implements Iterator<Integer> {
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
        public Integer next() {
            nextCalls++;

            if (cursor >= n) {
                throw new NoSuchElementException("source exhausted");
            }

            return cursor++;
        }
    }

    /**
     * 0..n-1 with a bulk advance; records the next() calls and every advance(n). It reports a failure-atomic advance
     * once {@code atomicFrom} elements were consumed, and its advance fails once (consuming nothing) if asked to. It has
     * an advance of its own and no resumable one (ObjIteratorEx.SKIP_BY_OWN_ADVANCE).
     */
    private static class TrackingIter extends ObjIteratorEx<Integer> {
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
        public Integer next() {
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
     * A TrackingIter that opts in to the counted walk of the default ObjIteratorEx.advanceResumably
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

    /** A list collector that counts the containers it creates, i.e. the chunks or windows that are actually built. */
    private static Collector<Integer, ?, List<Integer>> countingToList(final AtomicInteger built) {
        return Collector.<Integer, List<Integer>> of(() -> {
            built.incrementAndGet();
            return new ArrayList<>();
        }, List::add, (a, b) -> {
            a.addAll(b);
            return a;
        });
    }

    /** Every step-th element of the list, from the first one. */
    private static <T> List<T> everyNth(final List<T> list, final int step) {
        final List<T> result = new ArrayList<>();

        for (int i = 0; i < list.size(); i += step) {
            result.add(list.get(i));
        }

        return result;
    }

    // ================================================================================================================
    // The audit scenarios (round 5's tests, adapted): a plain iterator source
    // ================================================================================================================

    // The source's hasNext() fails once while step(3) skips the gap after its first element.
    // Was: "N=1 X N=3 N=6 N=9 N=12" (the gap was dropped before the non-atomic advance, so the retry skipped nothing
    // more and every later element came from a shifted stride).
    @Test
    public void testStep_resumesTheGapAfterAFailureInHasNext() {
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of(failing(12, 'h', 2)).step(3).iterator(), false));
        assertEquals("N=1 X N=4 N=7 N=10", walk(Seq.<Integer, RuntimeException> of(failing(12, 'h', 2)).step(3).stream().iterator(), false));
    }

    // The source's next() fails once (before consuming) on the first skipped element.
    @Test
    public void testStep_resumesTheGapAfterAFailureInNext() {
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of(failing(12, 'n', 2)).step(3).iterator(), false));
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of(failing(12, 'n', 2)).step(3).iterator(), true));
        // ... and on the second skipped element: the first one is not skipped twice
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of(failing(12, 'n', 3)).step(3).iterator(), false));
        assertEquals("N=1 X N=5 N=9", walk(Stream.of(failing(12, 'n', 4)).step(4).iterator(), true));
    }

    // A failure deep inside a long gap: what was skipped before the failure stays skipped, the retried call skips
    // exactly the rest - over a plain iterator (counted in the wrapper's loop) and behind map() (the default walk,
    // which counts in runs of up to 1024 elements).
    @Test
    public void testStep_resumesALongGap() {
        for (final int failAt : new int[] { 1, 2, 1023, 1024, 1025, 1500, 2047, 2048, 2049, 2998, 2999 }) {
            for (final char kind : new char[] { 'h', 'n' }) {
                final String label = "kind=" + kind + " failAt=" + failAt;
                final int at = kind == 'h' ? failAt : failAt + 1;

                assertEquals("N=1 X N=3001 N=6001", walk(Stream.of(failing(7000, kind, at)).step(3000).iterator(), false), label);
                assertEquals("N=1 X N=3001 N=6001", walk(Stream.of(failing(7000, kind, at)).map(x -> x).step(3000).iterator(), false), label);
                assertEquals("N=1 X N=3001 N=6001", walk(Seq.<Integer, RuntimeException> of(failing(7000, kind, at)).step(3000).stream().iterator(), false),
                        label);
            }
        }
    }

    // Every combination of step, failure kind, failing call and iteration style gives what Seq gives - over a plain
    // iterator, a collection, and behind map()/filter() (the default walk); a failure that consumed nothing never
    // shifts the stride.
    @Test
    public void testStep_afterASourceFailure_sameAsSeq() {
        for (final int step : new int[] { 2, 3, 4, 7 }) {
            for (final char kind : new char[] { 'h', 'n', 'c' }) {
                for (int failAt = 1; failAt <= 9; failAt++) {
                    for (final boolean viaHasNext : new boolean[] { true, false }) {
                        final String label = "step(" + step + ") kind=" + kind + " failAt=" + failAt + " viaHasNext=" + viaHasNext;
                        final String expected = walk(Seq.<Integer, RuntimeException> of(failing(12, kind, failAt)).step(step).stream().iterator(), viaHasNext);
                        final String actual = walk(Stream.of(failing(12, kind, failAt)).step(step).iterator(), viaHasNext);

                        assertEquals(expected, actual, label);
                        assertEquals(expected, walk(Stream.of(collectionOf(failing(12, kind, failAt))).step(step).iterator(), viaHasNext), label);
                        assertEquals(walk(Seq.<Integer, RuntimeException> of(failing(12, kind, failAt)).map(x -> x).step(step).stream().iterator(), viaHasNext),
                                walk(Stream.of(failing(12, kind, failAt)).map(x -> x).step(step).iterator(), viaHasNext), "map " + label);
                        // (filter's next() asks the source's hasNext() itself, so its failures can land elsewhere than in Seq.of(..).step)
                        assertEquals(
                                walk(Seq.<Integer, RuntimeException> of(failing(12, kind, failAt)).filter(x -> true).step(step).stream().iterator(),
                                        viaHasNext),
                                walk(Stream.of(failing(12, kind, failAt)).filter(x -> true).step(step).iterator(), viaHasNext), "filter " + label);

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
    // one element more, in Seq and in Stream alike. (Before, Stream skipped nothing more after any failure.)
    @Test
    public void testStep_afterAFailureThatConsumedItsElement_sameAsSeq() {
        for (final boolean arrayBacked : new boolean[] { false, true }) {
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> source = arrayBacked ? Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10) : Stream.of(it(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
            final Iterator<Integer> iter = source.map(x -> {
                if (calls.incrementAndGet() == 3) {
                    throw new IllegalStateException("mapper failed at call 3");
                }

                return x;
            }).step(3).iterator();

            assertEquals("N=1 X N=5 N=8", walk(iter, true), "arrayBacked=" + arrayBacked);
        }

        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> iter = Seq.<Integer, RuntimeException> of(it(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)).map(x -> {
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
                final List<Integer> expected = new ArrayList<>();

                for (int i = 0; i < size; i += step) {
                    expected.add(i);
                }

                final String label = "size=" + size + " step=" + step;
                final List<Integer> all = Stream.of(range(size)).toList();

                assertEquals(expected, Stream.of(range(size)).step(step).toList(), label);
                assertEquals(expected, Stream.of(range(size)).map(x -> x).step(step).toList(), label);
                assertEquals(expected, Stream.of(range(size)).filter(x -> true).step(step).toList(), label);
                assertEquals(expected, Stream.of(all).step(step).toList(), label);
                assertEquals(expected, Stream.of(new ArrayList<>(all).iterator()).step(step).toList(), label);
                assertEquals(expected, Stream.of(ObjIteratorEx.of(all.toArray(new Integer[0]))).step(step).toList(), label);
                final int n = size;
                assertEquals(expected, Stream.defer(() -> Stream.of(range(n))).step(step).toList(), label);
                assertEquals(expected.size(), Stream.of(range(size)).step(step).count(), label);
                assertEquals(expected, Seq.<Integer, RuntimeException> of(range(size)).step(step).toList(), label);
            }
        }

        final CountingIter source = new CountingIter(100);
        assertEquals(Arrays.asList(0, 10), Stream.of(source).step(10).limit(2).toList());
        assertEquals(11, source.nextCalls); // the gap after the last taken element is not read

        final CountingIter source2 = new CountingIter(100);
        assertEquals(0, Stream.of(source2).step(10).first().get().intValue());
        assertEquals(1, source2.nextCalls);

        // Each element is read once. The last gap already discovered the end of the source.
        final CountingIter source3 = new CountingIter(10);
        assertEquals(Arrays.asList(0, 4, 8), Stream.of(source3).step(4).toList());
        assertEquals(10, source3.nextCalls);
        assertEquals(11, source3.hasNextCalls);

        // split before step: each skipped chunk is still one element of the gap
        assertEquals(Arrays.asList(Arrays.asList(0, 1), Arrays.asList(6, 7), Arrays.asList(12)), Stream.of(range(13)).split(2).step(3).toList());
    }

    // A failure-atomic upstream (array-backed and the like) still gets one bulk advance per gap, and a failed advance,
    // which consumed nothing, is simply repeated by the retried call (unchanged) - with an advance of its own only and
    // with a resumable skip alike.
    @Test
    public void testStep_failureAtomicUpstream_bulkAdvancePerGap() {
        for (final boolean optIn : new boolean[] { false, true }) {
            final TrackingIter source = optIn ? new OptInTrackingIter(20, 0) : new TrackingIter(20, 0);
            assertEquals(Arrays.asList(0, 5, 10, 15), Stream.of(source).step(5).toList());
            assertEquals(4, source.nextCalls);
            assertEquals(Arrays.asList(4L, 4L, 4L, 4L), source.advances);

            final TrackingIter source2 = optIn ? new OptInTrackingIter(20, 0) : new TrackingIter(20, 0);
            final Iterator<Integer> iter = Stream.of(source2).step(5).iterator();
            assertEquals(0, iter.next().intValue());
            source2.failNextAdvance = true;
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals(5, iter.next().intValue());
            assertEquals(10, iter.next().intValue());
            assertEquals(Arrays.asList(4L, 4L), source2.advances);
        }
    }

    // An upstream with an advance of its own and no resumable one is never read element by element: one advance per gap,
    // also when it is not failure-atomic, and a failure inside it counts the gap as skipped (unchanged).
    @Test
    public void testStep_upstreamWithItsOwnAdvance_unchanged() {
        final TrackingIter source = new TrackingIter(20, Integer.MAX_VALUE);
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(source));
        assertEquals(Arrays.asList(0, 5, 10, 15), Stream.of(source).step(5).toList());
        assertEquals(4, source.nextCalls);
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), source.advances);

        final TrackingIter source2 = new TrackingIter(20, Integer.MAX_VALUE);
        final Iterator<Integer> iter = Stream.of(source2).step(5).iterator();
        assertEquals(0, iter.next().intValue());
        source2.failNextAdvance = true;
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, iter.next().intValue()); // the gap was dropped
        assertEquals(6, iter.next().intValue());
        assertEquals(Arrays.asList(4L), source2.advances);
    }

    // An upstream whose resumable skip is the default walk (here a test iterator that opts in) is walked, and the walk
    // re-checks the capability every 1024 skipped elements and hands the rest of the gap to the bulk advance, as skip(n)
    // and Seq.step do.
    @Test
    public void testStep_walkedGapSwitchesToTheBulkAdvance() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final TrackingIter source = new OptInTrackingIter(20_000, 10);
            assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(source));

            assertEquals(Arrays.asList(0, 5000, 10_000, 15_000), Stream.of(source).step(5000).toList());

            // gap 1: 4999 to skip; 903 are walked until the remaining gap (4096) is a multiple of 1024, the rest is one
            // advance; the later gaps start on an upstream that already is failure-atomic.
            assertEquals(Arrays.asList(4096L, 4999L, 4999L, 4999L), source.advances);
            assertEquals(4 + 903, source.nextCalls);

            // a gap that never meets the capability is walked to its end
            final TrackingIter source2 = new OptInTrackingIter(7000, Integer.MAX_VALUE);
            assertEquals(Arrays.asList(0, 3000, 6000), Stream.of(source2).step(3000).toList());
            assertTrue(source2.advances.isEmpty());
            assertEquals(7000, source2.nextCalls);

            // the advance after the switch fails once (having consumed nothing): the retried call repeats exactly that
            // advance
            final TrackingIter source3 = new OptInTrackingIter(20_000, 10);
            source3.failNextAdvance = true;
            final Iterator<Integer> iter = Stream.of(source3).step(5000).iterator();
            assertEquals(0, iter.next().intValue());
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals(1 + 903, source3.nextCalls);
            assertTrue(source3.advances.isEmpty());
            assertEquals(5000, iter.next().intValue());
            assertEquals(Arrays.asList(4096L), source3.advances);
            assertEquals(1 + 903 + 1, source3.nextCalls);

            // a gap larger than one round of a cycled source (cycled() has an advance of its own: unchanged results)
            final List<Integer> expected = new ArrayList<>();

            for (int i = 0; i < 4; i++) {
                expected.add((i * 3001) % 7);
            }

            assertEquals(expected, Stream.of(range(7)).cycled().step(3001).limit(4).toList());
            assertEquals(expected, Seq.<Integer, RuntimeException> of(range(7)).cycled().step(3001).limit(4).toList());
        });
    }

    // ================================================================================================================
    // Round 7: the upstream reports how far its skip got
    // ================================================================================================================

    // An IteratorEx that is not an ObjIteratorEx, inside Stream.of(iterator): one whose advance is the inherited next()
    // loop is read through hasNext()/next() and counted, so the retried call resumes the gap; one with an advance of
    // its own is skipped by it, once per gap, and a failure inside it counts the gap as skipped (unchanged).
    @Test
    public void testStep_iteratorExThatIsNotAnObjIteratorEx() {
        final IteratorEx<Integer> walked = new IteratorEx<>() {
            private final Iterator<Integer> delegate = failing(12, 'n', 2);

            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public Integer next() {
                return delegate.next();
            }
        };

        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(walked));
        assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.of(walked).step(3).iterator(), true));

        final List<Long> advances = new ArrayList<>();

        final IteratorEx<Integer> ownAdvance = new IteratorEx<>() {
            private final Iterator<Integer> delegate = failing(12, 'n', 2);

            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public Integer next() {
                return delegate.next();
            }

            @Override
            public void advance(final long n) {
                advances.add(n);
                IteratorEx.super.advance(n);
            }
        };

        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(ownAdvance));
        assertEquals("N=1 X N=2 N=5 N=8 N=11", walk(Stream.of(ownAdvance).step(3).iterator(), true));
        assertEquals(Arrays.asList(2L, 2L, 2L, 2L, 2L), advances); // the first one failed

        // a primitive IteratorEx: its failure-atomic bulk advance is used
        final Iterator<Integer> ints = IntIteratorEx.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertEquals(Arrays.asList(0, 4, 8), Stream.of(ints).step(4).toList());
    }

    // The stages that only pass the skip on to their upstream (as their advance(n) does) pass the resumable skip on:
    // behind them the retried call resumes the gap too. (Was: the stride shifted, as without them.)
    @Test
    public void testStep_passThroughStages_resumeTheGap() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).mapFirst(x -> x).step(3), 2);
            assertWalk("N=2 X N=5 N=8 N=11", s -> Stream.of(s).skip(1).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).limit(10).step(3), 2);
            assertWalk("N=1 X N=4 N=7", s -> Stream.of(s).limit(9).step(3), 2);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).appendIfEmpty(Arrays.asList(-1)).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).appendIfEmpty(() -> Stream.of(-1)).step(3), 3);
            assertWalk("N=0=1 X N=3=4 N=6=7 N=9=10", s -> Stream.of(s).indexed().step(3).map(v -> v.longIndex() + "=" + v.value()), 2);
            assertWalk("N=0=1 X N=3=4 N=6=7 N=9=10", s -> Stream.of(s).mapToInt(v -> v).indexed().step(3).map(v -> v.longIndex() + "=" + v.value()), 2);
            // A failure after the first member of the skipped pair must preserve both the gap and the index.
            assertEquals("N=0=1 X N=3=4 N=6=7 N=9=10",
                    walk(Stream.of(failing(12, 'n', 3)).mapToInt(v -> v).indexed().step(3).map(v -> v.longIndex() + "=" + v.value()).iterator(), true));
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).ifEmpty(() -> {
            }).step(3), 3);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.defer(() -> Stream.of(s)).step(3), 2);
            assertWalk("N=2 X N=5 N=8 N=11", s -> Stream.of(s).skipRange(0, 1).step(3), 4);
            assertWalk("N=1 X N=4 N=7 N=10", s -> Stream.of(s).splitAt(x -> x == 1).skip(1).first().get().step(3), 3);
            assertWalk("N=1 X N=5 N=9", s -> Stream.of(s).step(2).step(2), 2);

            // the appended collection and the supplied stream are resumed as well
            assertEquals("N=1 X N=4 N=7 N=10",
                    walk(Stream.of(Collections.<Integer> emptyIterator()).appendIfEmpty(collectionOf(failing(12, 'n', 2))).step(3).iterator(), true));
            assertEquals("N=1 X N=4 N=7 N=10",
                    walk(Stream.of(Collections.<Integer> emptyIterator()).appendIfEmpty(() -> Stream.of(failing(12, 'n', 2))).step(3).iterator(), true));
            // ... and by the appendIfEmpty(Supplier) of an array-backed stream (deep review 2026-12-04 G28-1; it had an advance
            // of its own and no resumable one, and gave "N=1 X N=2 N=5 N=8 N=11")
            assertEquals("N=1 X N=4 N=7 N=10", walk(Stream.<Integer> empty().appendIfEmpty(() -> Stream.of(failing(12, 'n', 2))).step(3).iterator(), true));

            // a cycled source inside its first round, behind limit(..), which reads its gaps element by element
            assertEquals("N=1 X N=4 N=7 N=10 N=1 N=4 N=7 N=10 N=1 N=4", walk(Stream.of(failing(12, 'n', 2)).cycled().limit(30).step(3).iterator(), true));
        });
    }

    // ... and keep the bulk skip of a stage before them: the chunks of split(..) that a gap covers are not built, as
    // before. limit(..) reads its gaps element by element (its own advance(n) does over an upstream that is not
    // failure-atomic), so it builds them, as before.
    @Test
    public void testStep_passThroughStages_keepTheUpstreamBulkSkip() {
        final AtomicInteger built = new AtomicInteger();

        // 50 chunks; skip(1) reads chunk 0 itself (its prefix is walked), then the chunks 1, 6, ..., 46 are taken
        assertEquals(10, Stream.of(range(100)).split(2, countingToList(built)).skip(1).step(5).count());
        assertEquals(11, built.get());

        built.set(0);
        assertEquals(8, Stream.of(range(100)).split(2, countingToList(built)).limit(40).step(5).toList().size());
        assertEquals(40, built.get());

        built.set(0);
        assertEquals(10, Stream.of(range(100)).split(2, countingToList(built)).mapFirst(x -> x).step(5).toList().size());
        assertEquals(10, built.get());

        built.set(0);
        assertEquals(10, Stream.defer(() -> Stream.of(range(100)).split(2, countingToList(built))).step(5).toList().size());
        assertEquals(10, built.get());
    }

    // split(int, ..) and sliding(..) keep their bulk skip: no skipped chunk or window is built. Their skip is not
    // failure-atomic, so after a failure inside it the gap counts as skipped (as before): the retried call starts the
    // next chunk at the failed element.
    @Test
    public void testStep_bulkStages_keepTheirBulkSkip() {
        for (final int size : new int[] { 0, 1, 7, 20, 41 }) {
            for (final int step : new int[] { 2, 3, 5 }) {
                final String label = "size=" + size + " step=" + step;
                final AtomicInteger built = new AtomicInteger();

                assertEquals(everyNth(Stream.of(range(size)).split(2).toList(), step), Stream.of(range(size)).split(2).step(step).toList(), label);
                assertEquals(everyNth(Stream.of(range(size)).split(3).toList(), step),
                        Stream.of(range(size)).split(3, countingToList(built)).step(step).toList(), label);
                assertEquals(everyNth(Stream.of(range(size)).split(3).toList(), step).size(), built.get(), label);

                built.set(0);
                assertEquals(everyNth(Stream.of(range(size)).sliding(3, 2).toList(), step), Stream.of(range(size)).sliding(3, 2).step(step).toList(), label);
                assertEquals(everyNth(Stream.of(range(size)).sliding(2, 3).toList(), step),
                        Stream.of(range(size)).sliding(2, 3, countingToList(built)).step(step).toList(), label);
                assertEquals(everyNth(Stream.of(range(size)).sliding(2, 3).toList(), step).size(), built.get(), label);
            }
        }

        final Function<Iterator<Integer>, Stream<?>> split = s -> Stream.of(s).split(2).step(3);
        final Function<Iterator<Integer>, Stream<?>> splitCollector = s -> Stream.of(s).split(2, countingToList(new AtomicInteger())).step(3);
        final Function<Iterator<Integer>, Stream<?>> sliding = s -> Stream.of(s).sliding(2, 2).step(3);
        final Function<Iterator<Integer>, Stream<?>> slidingCollector = s -> Stream.of(s).sliding(2, 2, countingToList(new AtomicInteger())).step(3);

        for (final Function<Iterator<Integer>, Stream<?>> pipeline : Arrays.asList(split, splitCollector, sliding, slidingCollector)) {
            // next() fails on element 3, inside the gap of two chunks after [1, 2]: the gap counts as skipped
            assertEquals("N=[1, 2] X N=[3, 4] N=[9, 10]", walk(pipeline.apply(failing(12, 'n', 3)).iterator(), true));
            // the failure while the first chunk is read is not inside a gap
            assertEquals("X N=[2, 3] N=[8, 9]", walk(pipeline.apply(failing(12, 'n', 2)).iterator(), true));
        }
    }

    // The stages over a materialized result skip by a cursor move: results unchanged, and step(..) over splitAt(..)
    // does not hand out the skipped part (which would take the source's close handlers along).
    @Test
    public void testStep_materializingStages_keepTheirBulkSkip() {
        for (final int step : new int[] { 2, 3, 4 }) {
            assertEquals(everyNth(Stream.of(1, 2, 3, 4).combinations(2, true).toList(), step), Stream.of(1, 2, 3, 4).combinations(2, true).step(step).toList());
            assertEquals(everyNth(Stream.of(it(1, 2, 3, 4)).combinations(2, true).toList(), step),
                    Stream.of(it(1, 2, 3, 4)).combinations(2, true).step(step).toList());
            assertEquals(everyNth(Stream.of(it(1, 2, 3)).cartesianProduct(Arrays.asList(Arrays.asList(4, 5), Arrays.asList(6, 7))).toList(), step),
                    Stream.of(it(1, 2, 3)).cartesianProduct(Arrays.asList(Arrays.asList(4, 5), Arrays.asList(6, 7))).step(step).toList());
            assertEquals(everyNth(Stream.of(it(1, 2, 3, 4, 5)).rollup().toList(), step), Stream.of(it(1, 2, 3, 4, 5)).rollup().step(step).toList());
        }

        assertEquals(Arrays.asList(Arrays.asList(1, 2)), Stream.of(it(1, 2, 3, 4, 5)).splitAt(2).step(2).map(Stream::toList).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2)), Stream.of(it(1, 2, 3, 4, 5)).splitAt(x -> x == 3).step(2).map(Stream::toList).toList());

        for (final boolean byPredicate : new boolean[] { false, true }) {
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> source = Stream.of(it(1, 2, 3, 4, 5)).onClose(closed::incrementAndGet);
            final Stream<Stream<Integer>> stepped = (byPredicate ? source.splitAt(x -> x == 3) : source.splitAt(2)).step(2);
            final Iterator<Stream<Integer>> iter = stepped.iterator();

            assertEquals(Arrays.asList(1, 2), iter.next().toList());
            assertFalse(iter.hasNext());
            stepped.close();
            assertEquals(1, closed.get(), "byPredicate=" + byPredicate);
        }
    }

    /** 0..19 as a Seq source with a bulk advance; records every advance(n) and counts the next() calls. */
    private static Throwables.Iterator<Integer, RuntimeException> seqSource(final List<Long> advances, final int[] nextCalls) {
        return new Throwables.Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 20;
            }

            @Override
            public Integer next() {
                if (cursor >= 20) {
                    throw new NoSuchElementException();
                }

                nextCalls[0]++;
                return cursor++;
            }

            @Override
            public void advance(final long n) {
                advances.add(n);
                cursor = (int) Math.min(20, cursor + n);
            }
        };
    }

    // An ObjIteratorEx implemented outside this package (here the bridge of Seq.stream()) cannot override
    // advanceResumably or report a failure-atomic advance: its own advance(n) is used once per gap, as before (the row
    // streams of Dataset and Sheet skip by a cursor move), and after a failure inside it the gap counts as skipped. The
    // same behind the stages that pass a skip on to their upstream; limit(..) reads the gap, as its advance(n) does.
    @Test
    public void testStep_iteratorFromOutsideThePackage_keepsItsOwnAdvance() {
        final List<Long> advances = new ArrayList<>();
        final int[] nextCalls = { 0 };

        assertEquals(Arrays.asList(0, 5, 10, 15), Seq.of(seqSource(advances, nextCalls)).stream().step(5).toList());
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), advances);
        assertEquals(4, nextCalls[0]);

        assertEquals("N=1 X N=2 N=5 N=8 N=11", walk(Seq.<Integer, RuntimeException> of(failing(12, 'n', 2)).stream().step(3).iterator(), true));

        final List<Function<Stream<Integer>, Stream<Integer>>> stages = Arrays.asList(s -> s.mapFirst(x -> x), s -> s.ifEmpty(() -> {
        }), s -> s.appendIfEmpty(() -> Stream.of(-1)), s -> s.appendIfEmpty(Arrays.asList(-1)), s -> Stream.defer(() -> s));

        for (int i = 0; i < stages.size(); i++) {
            advances.clear();
            nextCalls[0] = 0;
            assertEquals(Arrays.asList(0, 5, 10, 15), stages.get(i).apply(Seq.of(seqSource(advances, nextCalls)).stream()).step(5).toList(), "stage " + i);
            assertEquals(Arrays.asList(4L, 4L, 4L, 4L), advances, "stage " + i);
            assertEquals(4, nextCalls[0], "stage " + i);
        }

        // skip(1): its prefix is read element by element (as before), then one advance per gap
        advances.clear();
        nextCalls[0] = 0;
        assertEquals(Arrays.asList(1, 6, 11, 16), Seq.of(seqSource(advances, nextCalls)).stream().skip(1).step(5).toList());
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), advances);
        assertEquals(5, nextCalls[0]);

        // the second part of splitAt(Predicate): its first element is the one the split read
        advances.clear();
        nextCalls[0] = 0;
        assertEquals(Arrays.asList(0, 5, 10, 15), Seq.of(seqSource(advances, nextCalls)).stream().splitAt(x -> x == 0).skip(1).first().get().step(5).toList());
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), advances);
        assertEquals(4, nextCalls[0]);

        // limit(..) reads the gap element by element over an upstream that is not failure-atomic, as its advance(n) does
        advances.clear();
        nextCalls[0] = 0;
        assertEquals(Arrays.asList(0, 5, 10, 15), Seq.of(seqSource(advances, nextCalls)).stream().limit(20).step(5).toList());
        assertTrue(advances.isEmpty());
        assertEquals(20, nextCalls[0]);
    }

    // The same for an IteratorEx implemented outside this package inside Stream.of(iterator) (here a dynamic proxy,
    // whose class is in a package of its own): its own advance(n) is used once per gap, as before.
    @Test
    public void testStep_iteratorExFromOutsideThePackage_keepsItsOwnAdvance() {
        final List<Long> advances = new ArrayList<>();
        final int[] cursor = { 0 };

        @SuppressWarnings("unchecked")
        final IteratorEx<Integer> source = (IteratorEx<Integer>) Proxy.newProxyInstance(IteratorEx.class.getClassLoader(), new Class<?>[] { IteratorEx.class },
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hasNext":
                            return cursor[0] < 20;

                        case "next":
                            if (cursor[0] >= 20) {
                                throw new NoSuchElementException();
                            }

                            return cursor[0]++;

                        case "advance":
                            advances.add((Long) args[0]);
                            cursor[0] = (int) Math.min(20, cursor[0] + (Long) args[0]);
                            return null;

                        case "closeResource":
                            return null;

                        case "hashCode":
                            return System.identityHashCode(proxy);

                        case "equals":
                            return proxy == args[0];

                        case "toString":
                            return "IteratorEx proxy";

                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });

        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(source));
        assertEquals(Arrays.asList(0, 5, 10, 15), Stream.of(source).step(5).toList());
        assertEquals(Arrays.asList(4L, 4L, 4L, 4L), advances);
    }

    private static final AtomicInteger CALLBACKS = new AtomicInteger();

    private static <T> T counted(final T t) {
        CALLBACKS.incrementAndGet();
        return t;
    }

    /** The callbacks run by stream.step(5).toList() (and the size of its result), as "callbacks/size". */
    private static String callbacksOfStep5(final Supplier<Stream<?>> stream) {
        CALLBACKS.set(0);
        final int size = stream.get().step(5).toList().size();
        return CALLBACKS.get() + "/" + size;
    }

    // No callback runs on a skipped element where it did not before: the mappers, peeks and collector suppliers that
    // step(5) runs over 100 elements are counted as on r169 (the numbers are the base's, from a probe run with --base).
    // An upstream with an advance of its own and no resumable one is skipped by that advance, one call per gap, so the
    // mapFirst/mapLast of an array-backed stream map nothing they skip, Stream.from(..) keeps its own skip,
    // and split/sliding build no skipped chunk or window. Indexed skips can also report partial progress on failure.
    @Test
    public void testStep_noExtraCallbackOnSkippedElements() {
        final int[] ints = new int[100];
        final Integer[] boxed = new Integer[100];
        final List<Integer> list = new ArrayList<>();
        final Map<Integer, Integer> map = new LinkedHashMap<>();

        for (int i = 0; i < 100; i++) {
            ints[i] = i;
            boxed[i] = i;
            list.add(i);
            map.put(i, i * 10);
        }

        final Function<Integer, Integer> f = DeepReview20261130StepResumeTest::counted;
        final Map<String, String> expected = new LinkedHashMap<>();
        final Map<String, Supplier<Stream<?>>> pipelines = new LinkedHashMap<>();

        pipelines.put("ArrayIntStream.mapToObj", () -> IntStream.of(ints).mapToObj(DeepReview20261130StepResumeTest::counted));
        expected.put("ArrayIntStream.mapToObj", "100/20");
        pipelines.put("IteratorIntStream.mapToObj", () -> IntStream.of(ints).filter(i -> true).mapToObj(DeepReview20261130StepResumeTest::counted));
        expected.put("IteratorIntStream.mapToObj", "100/20");
        pipelines.put("ArrayIntStream.peek.boxed", () -> IntStream.of(ints).peek(i -> CALLBACKS.incrementAndGet()).boxed());
        expected.put("ArrayIntStream.peek.boxed", "100/20");
        pipelines.put("IteratorIntStream.boxed", () -> IntStream.of(ints).filter(i -> counted(i) >= 0).boxed());
        expected.put("IteratorIntStream.boxed", "100/20");
        pipelines.put("ArrayIntStream.map.indexed", () -> IntStream.of(ints).map(DeepReview20261130StepResumeTest::counted).indexed());
        expected.put("ArrayIntStream.map.indexed", "100/20");
        pipelines.put("IteratorIntStream.indexed", () -> IntStream.of(ints).filter(i -> counted(i) >= 0).indexed());
        expected.put("IteratorIntStream.indexed", "100/20");
        pipelines.put("ArrayStream.map", () -> Stream.of(boxed).map(f));
        expected.put("ArrayStream.map", "100/20");
        pipelines.put("ArrayStream.mapFirst", () -> Stream.of(boxed).mapFirst(f));
        expected.put("ArrayStream.mapFirst", "1/20");
        pipelines.put("ArrayStream.mapLast", () -> Stream.of(boxed).mapLast(f));
        expected.put("ArrayStream.mapLast", "1/20");
        pipelines.put("IteratorStream.map", () -> Stream.of(list.iterator()).map(f));
        expected.put("IteratorStream.map", "100/20");
        pipelines.put("IteratorStream.mapFirst", () -> Stream.of(list.iterator()).mapFirst(f));
        expected.put("IteratorStream.mapFirst", "1/20");
        pipelines.put("IteratorStream.mapLast", () -> Stream.of(list.iterator()).mapLast(f));
        expected.put("IteratorStream.mapLast", "1/20");
        pipelines.put("EntryStream.mapValue", () -> EntryStream.of(map).mapValue(DeepReview20261130StepResumeTest::counted).entries());
        expected.put("EntryStream.mapValue", "100/20");
        pipelines.put("EntryStream.mapKey.keys", () -> EntryStream.of(map).mapKey(DeepReview20261130StepResumeTest::counted).keys());
        expected.put("EntryStream.mapKey.keys", "100/20");
        pipelines.put("EntryStream.peek.values", () -> EntryStream.of(map).peek(e -> CALLBACKS.incrementAndGet()).values());
        expected.put("EntryStream.peek.values", "100/20");
        pipelines.put("Stream.from(jdk)", () -> Stream.from(java.util.stream.Stream.of(boxed).map(f)));
        expected.put("Stream.from(jdk)", "100/20");
        pipelines.put("IteratorStream.split(3)", () -> Stream.of(list.iterator()).split(3, countingToList(CALLBACKS)));
        expected.put("IteratorStream.split(3)", "7/7");
        pipelines.put("ArrayStream.split(3)", () -> Stream.of(boxed).split(3, countingToList(CALLBACKS)));
        expected.put("ArrayStream.split(3)", "7/7");
        pipelines.put("IteratorStream.sliding(2, 2)", () -> Stream.of(list.iterator()).sliding(2, 2, countingToList(CALLBACKS)));
        expected.put("IteratorStream.sliding(2, 2)", "10/10");
        pipelines.put("ArrayStream.sliding(2, 2)", () -> Stream.of(boxed).sliding(2, 2, countingToList(CALLBACKS)));
        expected.put("ArrayStream.sliding(2, 2)", "10/10");

        for (final Map.Entry<String, Supplier<Stream<?>>> e : pipelines.entrySet()) {
            assertEquals(expected.get(e.getKey()), callbacksOfStep5(e.getValue()), e.getKey());
        }

        // one advance(n) per gap, as before: these classes have an advance of their own and no resumable one
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.of(boxed).mapFirst(f).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.of(boxed).mapLast(f).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.from(java.util.stream.Stream.of(boxed)).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.of(list.iterator()).split(3).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.of(list.iterator()).sliding(2, 2).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(Stream.of(list.iterator()).cycled().iteratorEx()));
        // ... and these are read by next(), or skip resumably as their advance does
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(IntStream.of(ints).indexed().iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(Stream.of(boxed).indexed().iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_BY_NEXT, ObjIteratorEx.skipKind(Stream.of(list.iterator()).map(f).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(Stream.of(list.iterator()).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(Stream.of(list).iteratorEx()));
        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(Stream.of(list.iterator()).limit(10).iteratorEx()));
    }

    // advanceResumably(n, left) called directly: n <= 0 skips nothing, a source shorter than n is exhausted, and a
    // failure reports in left[0] the elements not consumed. A walk that reached the end records END_OF_SOURCE over a plain
    // iterator (the wrapper's loop), a collection, the default walk (map), a failure-atomic iterator and a deferred
    // iterator; and advanceAsBefore for an iterator with an advance of its own.
    @Test
    public void testAdvanceResumably_directCalls() {
        final long[] left = { 99 };

        // a plain iterator
        final CountingIter plain = new CountingIter(5);
        final ObjIteratorEx<Integer> wrapper = ObjIteratorEx.of(plain);
        wrapper.advanceResumably(0, left);
        wrapper.advanceResumably(-3, left);
        assertEquals(0, plain.nextCalls);
        wrapper.advanceResumably(2, left);
        assertEquals(2, plain.nextCalls);
        assertEquals(2, wrapper.next().intValue());
        wrapper.advanceResumably(10, left);
        assertEquals(ObjIteratorEx.END_OF_SOURCE, left[0]);
        assertFalse(wrapper.hasNext());

        final ObjIteratorEx<Integer> failingWrapper = ObjIteratorEx.of(failing(10, 'n', 3));
        assertThrows(IllegalStateException.class, () -> failingWrapper.advanceResumably(5, left));
        assertEquals(3, left[0]); // elements 1 and 2 were skipped, the read of 3 failed
        failingWrapper.advanceResumably(left[0], left);
        assertEquals(6, failingWrapper.next().intValue());

        // a collection
        final ObjIteratorEx<Integer> collection = ObjIteratorEx.of(collectionOf(failing(10, 'h', 2)));
        collection.advanceResumably(0, left);
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> collection.advanceResumably(4, left));
        assertEquals(3, left[0]);
        collection.advanceResumably(left[0], left);
        assertEquals(5, collection.next().intValue());
        collection.advanceResumably(100, left);
        assertFalse(collection.hasNext());

        // the default walk
        final ObjIteratorEx<Integer> mapped = Stream.of(failing(10, 'n', 3)).map(x -> x * 10).iteratorEx();
        mapped.advanceResumably(-1, left);
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> mapped.advanceResumably(5, left));
        assertEquals(3, left[0]);
        mapped.advanceResumably(left[0], left);
        assertEquals(60, mapped.next().intValue());
        mapped.advanceResumably(Long.MAX_VALUE, left);
        assertFalse(mapped.hasNext());

        // a failure-atomic iterator: one advance; a failed advance consumed nothing, so all of n is left
        final ObjIteratorEx<Integer> array = ObjIteratorEx.of(0, 1, 2, 3, 4, 5);
        array.advanceResumably(0, left);
        assertEquals(0, array.next().intValue());
        array.advanceResumably(2, left);
        assertEquals(3, array.next().intValue());
        array.advanceResumably(9, left);
        assertFalse(array.hasNext());

        final TrackingIter tracking = new OptInTrackingIter(10, 0);
        tracking.failNextAdvance = true;
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> tracking.advanceResumably(4, left));
        assertEquals(4, left[0]);
        assertEquals(0, tracking.next().intValue());

        // an iterator with an advance of its own and no resumable one is skipped by that advance (advanceAsBefore): an
        // interrupted skip counts as done, unless the advance is failure-atomic (which consumed nothing)
        final ObjIteratorEx<List<Integer>> chunks = Stream.of(range(10)).split(2).iteratorEx();
        assertEquals(ObjIteratorEx.SKIP_BY_OWN_ADVANCE, ObjIteratorEx.skipKind(chunks));
        ObjIteratorEx.advanceAsBefore(chunks, 2, left);
        assertEquals(Arrays.asList(4, 5), chunks.next());

        final ObjIteratorEx<List<Integer>> failingChunks = Stream.of(failing(10, 'n', 2)).split(2).iteratorEx();
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.advanceAsBefore(failingChunks, 2, left));
        assertEquals(0, left[0]);

        final TrackingIter atomic = new TrackingIter(10, 0);
        atomic.failNextAdvance = true;
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.advanceAsBefore(atomic, 4, left));
        assertEquals(4, left[0]);

        // a deferred iterator: n <= 0 does not invoke the supplier; a failing supplier skipped nothing
        final AtomicInteger supplied = new AtomicInteger();
        final ObjIteratorEx<Integer> deferred = ObjIteratorEx.defer(() -> {
            supplied.incrementAndGet();
            return failing(10, 'n', 2);
        });
        deferred.advanceResumably(0, left);
        assertEquals(0, supplied.get());
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> deferred.advanceResumably(3, left));
        assertEquals(2, left[0]); // element 1 was skipped, the read of 2 failed
        assertEquals(1, supplied.get());
        deferred.advanceResumably(left[0], left);
        assertEquals(4, deferred.next().intValue());

        final Supplier<Iterator<Integer>> failingSupplier = () -> {
            throw new IllegalStateException("supplier failed");
        };
        final ObjIteratorEx<Integer> failingDeferred = ObjIteratorEx.defer(failingSupplier);
        left[0] = 99;
        assertThrows(IllegalStateException.class, () -> failingDeferred.advanceResumably(3, left));
        assertEquals(3, left[0]);
    }
}
