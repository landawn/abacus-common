package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 14 of the deep review 2026-11-30 (H5, window ends), util package: a gap skip ({@code increment} larger
 * than the window) that runs into the end of the source ends the traversal of {@code N.forEachPair/forEachTriple(Iterator)},
 * {@code Seq.forEachPair/forEachTriple}, {@code Seq.sliding} and {@code Seq.step}: the source is not asked again (it was
 * asked once more, so a source that reports its end once and then delivers more went on after the gap). Ordinary sources
 * are read as before; an upstream with an {@code advance(n)} of its own is still skipped by it.
 */
public class DeepReview20261130WindowEndSeqTest extends TestBase {

    /**
     * {@code 0 .. n - 1}; the first {@code hasNext()} asked at cursor {@code endAt} returns {@code false} once. Counts the
     * calls made after it first answered {@code false} and records every call ('t'/'f' for hasNext(), 'n' for next()).
     */
    static final class Src implements Iterator<Integer> {
        final int n;
        final int endAt;
        int cursor = 0;
        boolean endReported = false;
        boolean saidFalse = false;
        int callsAfterEnd = 0;
        final StringBuilder trace = new StringBuilder();

        Src(final int n, final int endAt) {
            this.n = n;
            this.endAt = endAt;
        }

        static Src ordinary(final int n) {
            return new Src(n, -1);
        }

        @Override
        public boolean hasNext() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (!endReported && cursor == endAt) {
                endReported = true;
                saidFalse = true;
                trace.append('f');
                return false;
            }

            final boolean result = cursor < n;
            saidFalse |= !result;
            trace.append(result ? 't' : 'f');
            return result;
        }

        @Override
        public Integer next() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            trace.append('n');

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private static String w(final Object... values) {
        return Arrays.toString(values);
    }

    private static Integer[] array(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private interface Run {
        List<String> apply(Iterator<Integer> it, int increment);
    }

    private static final Run N_PAIR = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        N.forEachPair(it, inc, (a, b) -> out.add(w(a, b)));
        return out;
    };

    private static final Run N_TRIPLE = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        N.forEachTriple(it, inc, (a, b, c) -> out.add(w(a, b, c)));
        return out;
    };

    private static final Run N_PAIR_ITERABLE = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        final Iterable<Integer> iterable = () -> it;
        N.forEachPair(iterable, inc, (a, b) -> out.add(w(a, b)));
        return out;
    };

    private static final Run SEQ_PAIR = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(it).forEachPair(inc, (a, b) -> out.add(w(a, b)));
        return out;
    };

    private static final Run SEQ_TRIPLE = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(it).forEachTriple(inc, (a, b, c) -> out.add(w(a, b, c)));
        return out;
    };

    private static final Run SEQ_MAP_PAIR = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(it).map(x -> x).forEachPair(inc, (a, b) -> out.add(w(a, b)));
        return out;
    };

    private static final Run SEQ_FILTER_TRIPLE = (it, inc) -> {
        final List<String> out = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(it).filter(x -> true).forEachTriple(inc, (a, b, c) -> out.add(w(a, b, c)));
        return out;
    };

    private static final Run SEQ_SLIDING_2 = (it, inc) -> Seq.<Integer, RuntimeException> of(it).sliding(2, inc).map(String::valueOf).toList();

    private static final Run SEQ_SLIDING_1_COLLECTOR = (it,
            inc) -> Seq.<Integer, RuntimeException> of(it).sliding(1, inc, java.util.stream.Collectors.toList()).map(String::valueOf).toList();

    private static final Run SEQ_SLIDING_3 = (it, inc) -> Seq.<Integer, RuntimeException> of(it).sliding(3, inc).map(String::valueOf).toList();

    private static final Run SEQ_STEP = (it, inc) -> Seq.<Integer, RuntimeException> of(it).step(inc).map(String::valueOf).toList();

    private static final Run SEQ_SLIDING_MAP_PAIR = (it, inc) -> Seq.<Integer, RuntimeException> of(it).slidingMap(inc, false, (a, b) -> w(a, b)).toList();

    private static final Run SEQ_SLIDING_MAP_TRIPLE = (it,
            inc) -> Seq.<Integer, RuntimeException> of(it).slidingMap(inc, true, (a, b, c) -> w(a, b, c)).toList();

    /**
     * The sliding forms ask the source again after an end reported inside a short window, as before: round 14 changes only
     * the gap skip. Without a gap ({@code increment <= windowSize}) every end is met inside a window.
     */
    private static boolean endInsideASlidingWindow(final Run run, final int endAt, final int increment) {
        final int windowSize = run == SEQ_SLIDING_2 ? 2 : run == SEQ_SLIDING_3 ? 3 : run == SEQ_SLIDING_1_COLLECTOR ? 1 : 0;
        return windowSize > 0 && (increment <= windowSize || (endAt % increment > 0 && endAt % increment < windowSize));
    }

    private static final List<Run> RUNS = List.of(N_PAIR, N_TRIPLE, N_PAIR_ITERABLE, SEQ_PAIR, SEQ_TRIPLE, SEQ_MAP_PAIR, SEQ_FILTER_TRIPLE, SEQ_SLIDING_2,
            SEQ_SLIDING_1_COLLECTOR, SEQ_SLIDING_3, SEQ_STEP, SEQ_SLIDING_MAP_PAIR, SEQ_SLIDING_MAP_TRIPLE);

    @Test
    public void testTheExampleOfRound13() {
        // [0..4] with the end reported at 3, increment 4: (0,1)(3,4) before.
        for (final Run run : List.of(N_PAIR, N_PAIR_ITERABLE, SEQ_PAIR, SEQ_MAP_PAIR)) {
            final Src src = new Src(5, 3);
            assertEquals(List.of("[0, 1]"), run.apply(src, 4));
            assertEquals(0, src.callsAfterEnd);
        }

        final Src triple = new Src(7, 4);
        assertEquals(List.of("[0, 1, 2]"), SEQ_TRIPLE.apply(triple, 5));
        assertEquals(0, triple.callsAfterEnd);

        final Src sliding = new Src(10, 3);
        assertEquals(List.of("[0, 1]"), SEQ_SLIDING_2.apply(sliding, 4));
        assertEquals(0, sliding.callsAfterEnd);

        final Src step = new Src(10, 2);
        assertEquals(List.of("0"), SEQ_STEP.apply(step, 3));
        assertEquals(0, step.callsAfterEnd);
    }

    @Test
    public void testAGapThatRunsIntoTheEndEndsTheTraversal() {
        for (int r = 0; r < RUNS.size(); r++) {
            final Run run = RUNS.get(r);

            for (int n = 1; n <= 9; n++) {
                for (int endAt = 0; endAt < n; endAt++) {
                    for (int increment = 2; increment <= 8; increment++) {
                        if (endInsideASlidingWindow(run, endAt, increment)) {
                            continue;
                        }

                        final String message = "run " + r + ", n " + n + ", end at " + endAt + ", increment " + increment;
                        final Src src = new Src(n, endAt);
                        assertEquals(run.apply(Src.ordinary(endAt), increment), run.apply(src, increment), message);
                        assertEquals(0, src.callsAfterEnd, message);
                    }
                }
            }
        }
    }

    @Test
    public void testLongGapsThatRunIntoTheEnd() {
        // Longer than GAP_CLOSED_CHECK_INTERVAL (1024): sliding skips such a gap in chunks.
        for (final int endAt : new int[] { 1, 2, 1000, 1500, 2600, 3001 }) {
            for (final Run run : List.of(N_PAIR, SEQ_PAIR, SEQ_TRIPLE, SEQ_SLIDING_2, SEQ_SLIDING_1_COLLECTOR, SEQ_STEP, SEQ_SLIDING_MAP_PAIR)) {
                if (endInsideASlidingWindow(run, endAt, 3000)) {
                    continue;
                }

                final Src src = new Src(10_000, endAt);
                assertEquals(run.apply(Src.ordinary(endAt), 3000), run.apply(src, 3000), "end at " + endAt);
                assertEquals(0, src.callsAfterEnd, "end at " + endAt);
            }
        }
    }

    @Test
    public void testOrdinarySourcesReadTheSameElements() {
        for (int r = 0; r < RUNS.size(); r++) {
            final Run run = RUNS.get(r);

            for (int n = 0; n <= 10; n++) {
                for (int increment = 1; increment <= 7; increment++) {
                    final String message = "run " + r + ", n " + n + ", increment " + increment;
                    final Src src = Src.ordinary(n);
                    // the same windows as over a list, the same elements read, and nothing asked after the end - except
                    // after an end inside a short window of sliding(..), as before
                    assertEquals(run.apply(Arrays.asList(array(n)).iterator(), increment), run.apply(src, increment), message);
                    assertEquals(n, src.cursor, message);

                    if (!endInsideASlidingWindow(run, n, increment)) {
                        assertEquals(0, src.callsAfterEnd, message + ": " + src.trace);
                    }
                }
            }
        }

        // The calls made for an ordinary source, as before: the gap (2, 3) is walked by hasNext()/next() ...
        for (final Run run : List.of(N_PAIR, SEQ_PAIR, SEQ_MAP_PAIR)) {
            final Src pair = Src.ordinary(6);
            assertEquals(List.of("[0, 1]", "[4, 5]"), run.apply(pair, 4));
            assertEquals("tntnttntntntnf", pair.trace.toString());

            // ... without the hasNext() after a gap that ran into the end (it was "tntnttnff")
            final Src endInGap = Src.ordinary(3);
            assertEquals(List.of("[0, 1]"), run.apply(endInGap, 4));
            assertEquals("tntnttnf", endInGap.trace.toString());
        }
    }

    @Test
    public void testArraySourcesAreUnchanged() {
        for (int n = 0; n <= 10; n++) {
            for (int increment = 1; increment <= 7; increment++) {
                final Integer[] a = array(n);
                final List<String> pairs = new ArrayList<>();
                N.forEachPair(a, increment, (x, y) -> pairs.add(w(x, y)));
                final List<String> seqPairs = new ArrayList<>();
                Seq.<Integer, RuntimeException> of(a).forEachPair(increment, (x, y) -> seqPairs.add(w(x, y)));
                assertEquals(pairs, seqPairs, "n " + n + ", increment " + increment);
                // Seq.of(ObjIteratorEx.of(array)) keeps the array's own skip
                final List<String> viaIterator = new ArrayList<>();
                Seq.<Integer, RuntimeException> of(com.landawn.abacus.util.stream.ObjIteratorEx.of(a))
                        .forEachPair(increment, (x, y) -> viaIterator.add(w(x, y)));
                assertEquals(pairs, viaIterator, "n " + n + ", increment " + increment);
            }
        }
    }

    /** A Throwables.Iterator with an advance(n) of its own that counts its calls: it is still skipped by it. */
    static final class CountingAdvance extends Throwables.Iterator<Integer, RuntimeException> {
        final int n;
        int cursor = 0;
        final List<Long> advances = new ArrayList<>();

        CountingAdvance(final int n) {
            this.n = n;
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

            return cursor++;
        }

        @Override
        public void advance(final long k) {
            advances.add(k);
            cursor = (int) Math.min(n, cursor + Math.max(0, k));
        }
    }

    @Test
    public void testAnUpstreamWithItsOwnAdvanceIsStillSkippedByIt() {
        final CountingAdvance pairs = new CountingAdvance(12);
        final List<String> out = new ArrayList<>();
        Seq.of(pairs).forEachPair(5, (a, b) -> out.add(w(a, b)));
        assertEquals(List.of("[0, 1]", "[5, 6]", "[10, 11]"), out);
        assertEquals(List.of(3L, 3L), pairs.advances);

        final CountingAdvance triples = new CountingAdvance(13);
        final List<String> out3 = new ArrayList<>();
        Seq.of(triples).forEachTriple(6, (a, b, c) -> out3.add(w(a, b, c)));
        assertEquals(List.of("[0, 1, 2]", "[6, 7, 8]", "[12, null, null]"), out3);
        assertEquals(List.of(3L, 3L), triples.advances);
    }

    @Test
    public void testAThrowablesIteratorWithTheInheritedAdvanceIsWalked() {
        // Seq.of(Throwables.Iterator) whose advance(n) is the inherited loop: walked by forEachPair itself, so the end
        // inside a gap is seen.
        final Src src = new Src(5, 3);
        final Throwables.Iterator<Integer, RuntimeException> it = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return src.hasNext();
            }

            @Override
            public Integer next() {
                return src.next();
            }
        };

        final List<String> out = new ArrayList<>();
        Seq.of(it).forEachPair(4, (a, b) -> out.add(w(a, b)));
        assertEquals(List.of("[0, 1]"), out);
        assertEquals(0, src.callsAfterEnd);
        assertEquals(true, Throwables.Iterator.advancesByNext(it));
        assertEquals(false, Throwables.Iterator.advancesByNext(new CountingAdvance(1)));
    }

    @Test
    public void testSlidingIteratorStaysEndedAfterAGapRanIntoTheEnd() throws Exception {
        for (final boolean collector : new boolean[] { false, true }) {
            final Src src = new Src(10, 3);
            final Seq<List<Integer>, RuntimeException> seq = collector
                    ? Seq.<Integer, RuntimeException> of(src).sliding(2, 4, java.util.stream.Collectors.toList())
                    : Seq.<Integer, RuntimeException> of(src).sliding(2, 4);
            final Throwables.Iterator<List<Integer>, RuntimeException> it = seq.iteratorEx();
            assertEquals(List.of(0, 1), it.next());
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(0, it.count());
            it.advance(2);
            assertFalse(it.hasNext());
            seq.close();
            assertEquals(0, src.callsAfterEnd, "collector " + collector);

            // count() right after the window, with the gap still pending: the gap runs into the end
            final Src forCount = new Src(10, 3);
            final Seq<List<Integer>, RuntimeException> seq2 = collector
                    ? Seq.<Integer, RuntimeException> of(forCount).sliding(2, 4, java.util.stream.Collectors.toList())
                    : Seq.<Integer, RuntimeException> of(forCount).sliding(2, 4);
            final Throwables.Iterator<List<Integer>, RuntimeException> it2 = seq2.iteratorEx();
            assertEquals(List.of(0, 1), it2.next());
            assertFalse(it2.hasNext());
            assertEquals(0, it2.count());
            seq2.close();
            assertEquals(0, forCount.callsAfterEnd, "collector " + collector);
        }
    }

    @Test
    public void testStepIteratorStaysEndedAfterAGapRanIntoTheEnd() {
        final Src src = new Src(10, 2);
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(src).step(3);
        final Throwables.Iterator<Integer, RuntimeException> it = seq.iteratorEx();
        assertEquals(0, it.next());
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        // round 14 (H5): next() no longer reads the source after the gap ran into its end
        final NoSuchElementException e = assertThrows(NoSuchElementException.class, it::next);
        assertEquals("Target object/value does not exist or is not found", e.getMessage());
        assertEquals(0, it.count());
        seq.close();
        assertEquals(0, src.callsAfterEnd);

        // next() without hasNext(), and count() with the gap still pending
        final Src direct = new Src(10, 2);
        final Throwables.Iterator<Integer, RuntimeException> it2 = Seq.<Integer, RuntimeException> of(direct).step(3).iteratorEx();
        assertEquals(0, it2.next());
        assertThrows(NoSuchElementException.class, it2::next);
        assertEquals(0, direct.callsAfterEnd);

        final Src counted = new Src(10, 2);
        final Throwables.Iterator<Integer, RuntimeException> it3 = Seq.<Integer, RuntimeException> of(counted).step(3).iteratorEx();
        assertEquals(0, it3.next());
        assertFalse(it3.hasNext());
        assertEquals(0, it3.count());
        assertEquals(0, counted.callsAfterEnd);

        // an ordinary source: unchanged
        assertEquals(List.of(0, 3, 6, 9), Seq.<Integer, RuntimeException> of(Src.ordinary(10)).step(3).toList());
        assertEquals(4, Seq.<Integer, RuntimeException> of(Src.ordinary(10)).step(3).count());
        assertEquals(3, Seq.<Integer, RuntimeException> of(Src.ordinary(9)).step(3).count());
    }
}
