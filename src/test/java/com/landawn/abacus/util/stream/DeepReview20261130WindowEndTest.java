package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;

/**
 * Tests for round 14 of the deep review 2026-11-30 (window ends), stream package:
 * <ul>
 * <li>H4: the sequential iterator-backed {@code Stream.slidingMap} (pair and triple forms) latches the end of its source,
 * as {@code Seq.slidingMap} does: over a source that reports its end once and then delivers more it gives the windows of
 * Seq, never asks the source again after the end, and its {@code hasNext()}/{@code next()} agree.</li>
 * <li>H5: a gap skip ({@code increment} larger than the window) that runs into the end of the source ends the traversal
 * of {@code forEachPair}/{@code forEachTriple} (sequential and parallel), {@code sliding} and {@code slidingMap}; the
 * source is not asked again. Ordinary sources are read as before.</li>
 * </ul>
 */
public class DeepReview20261130WindowEndTest extends TestBase {

    /**
     * {@code 0 .. n - 1}; the first {@code hasNext()} asked at cursor {@code endAt} returns {@code false} once (a source
     * that reports its end once and then delivers more). Counts the calls made after it first answered {@code false} and
     * records every call ('t'/'f' for hasNext(), 'n' for next()).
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
        public synchronized boolean hasNext() {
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
        public synchronized Integer next() {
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

    private static List<String> pairs(final Stream<Integer> s, final int increment, final boolean ignoreNotPaired) {
        return s.slidingMap(increment, ignoreNotPaired, (a, b) -> w(a, b)).toList();
    }

    private static List<String> triples(final Stream<Integer> s, final int increment, final boolean ignoreNotPaired) {
        return s.slidingMap(increment, ignoreNotPaired, (a, b, c) -> w(a, b, c)).toList();
    }

    private static List<String> seqPairs(final Iterator<Integer> it, final int increment, final boolean ignoreNotPaired) {
        return Seq.<Integer, RuntimeException> of(it).slidingMap(increment, ignoreNotPaired, (a, b) -> w(a, b)).toList();
    }

    private static List<String> seqTriples(final Iterator<Integer> it, final int increment, final boolean ignoreNotPaired) {
        return Seq.<Integer, RuntimeException> of(it).slidingMap(increment, ignoreNotPaired, (a, b, c) -> w(a, b, c)).toList();
    }

    // ---------------------------------------------------------------- H4

    @Test
    public void testSlidingMapPairEndsAtTheReportedEnd() {
        // The example of round 13: the window that could not be filled is the last one.
        final Src src = new Src(6, 1);
        assertEquals(List.of("[0, null]"), pairs(Stream.of(src), 1, false));
        assertEquals(0, src.callsAfterEnd);
    }

    @Test
    public void testSlidingMapTripleWithIgnoreNotPairedNoLongerStartsAWindowAfterTheEnd() {
        // The end was reported to the read-ahead; an element read after it started a reordered window (1, 0, 2).
        for (final int increment : new int[] { 1, 2, 3, 5 }) {
            final Src src = new Src(3, 0);
            assertEquals(List.of(), triples(Stream.of(src), increment, true), "increment " + increment);
            assertEquals(0, src.callsAfterEnd, "increment " + increment);
        }
    }

    @Test
    public void testSlidingMapHasNextAndNextAgreeAfterTheEnd() {
        // ignoreNotPaired, two elements, the end reported after the first: hasNext() said true and next() then threw.
        try (Stream<String> s = Stream.of(new Src(2, 1)).slidingMap(1, true, (a, b, c) -> w(a, b, c))) {
            final Iterator<String> it = s.iterator();
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }

        // ... and the pair form answered true to a second hasNext() after false.
        final Src src = new Src(2, 1);

        try (Stream<String> s = Stream.of(src).slidingMap(1, true, (a, b) -> w(a, b))) {
            final Iterator<String> it = s.iterator();
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }

        assertEquals(0, src.callsAfterEnd);
    }

    @Test
    public void testSlidingMapGivesTheWindowsOfSeqForEverySourceThatReportsItsEndOnce() {
        for (int total = 0; total <= 8; total++) {
            for (int endAt = 0; endAt <= total; endAt++) {
                for (final int increment : new int[] { 1, 2, 3, 4, 5, 7 }) {
                    for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                        final String message = "total " + total + ", end at " + endAt + ", increment " + increment + ", ignoreNotPaired " + ignoreNotPaired;

                        final Src p = new Src(total, endAt);
                        final List<String> streamPairs = pairs(Stream.of(p), increment, ignoreNotPaired);
                        assertEquals(seqPairs(new Src(total, endAt), increment, ignoreNotPaired), streamPairs, message);
                        // the windows of an ordinary source that ends there
                        assertEquals(pairs(Stream.of(Src.ordinary(endAt)), increment, ignoreNotPaired), streamPairs, message);
                        assertEquals(0, p.callsAfterEnd, message);

                        final Src t = new Src(total, endAt);
                        final List<String> streamTriples = triples(Stream.of(t), increment, ignoreNotPaired);
                        assertEquals(seqTriples(new Src(total, endAt), increment, ignoreNotPaired), streamTriples, message);
                        assertEquals(triples(Stream.of(Src.ordinary(endAt)), increment, ignoreNotPaired), streamTriples, message);
                        assertEquals(0, t.callsAfterEnd, message);

                        // through a stage whose skip is the inherited next() loop
                        final Src m = new Src(total, endAt);
                        assertEquals(streamPairs, pairs(Stream.of(m).map(Function.identity()), increment, ignoreNotPaired), message);
                        assertEquals(0, m.callsAfterEnd, message);
                    }
                }
            }
        }
    }

    @Test
    public void testSlidingMapManualIterationStaysEnded() {
        for (int total = 0; total <= 6; total++) {
            for (int endAt = 0; endAt <= total; endAt++) {
                for (final int increment : new int[] { 1, 2, 3, 5 }) {
                    for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                        for (final boolean triple : new boolean[] { false, true }) {
                            final String message = "total " + total + ", end at " + endAt + ", increment " + increment + ", ignoreNotPaired " + ignoreNotPaired
                                    + ", triple " + triple;
                            final Src src = new Src(total, endAt);
                            final Stream<String> s = triple ? Stream.of(src).slidingMap(increment, ignoreNotPaired, (a, b, c) -> w(a, b, c))
                                    : Stream.of(src).slidingMap(increment, ignoreNotPaired, (a, b) -> w(a, b));

                            try {
                                final Iterator<String> it = s.iterator();
                                final List<String> got = new ArrayList<>();

                                while (it.hasNext()) {
                                    got.add(it.next());
                                }

                                assertFalse(it.hasNext(), message);
                                assertThrows(NoSuchElementException.class, it::next, message);
                                assertEquals(triple ? triples(Stream.of(Src.ordinary(endAt)), increment, ignoreNotPaired)
                                        : pairs(Stream.of(Src.ordinary(endAt)), increment, ignoreNotPaired), got, message);
                                assertEquals(0, src.callsAfterEnd, message);
                            } finally {
                                s.close();
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testSlidingMapOrdinarySourcesReadTheSameElements() {
        // The windows of ordinary sources, and the elements read for them, are unchanged; only hasNext() calls after the
        // end (which answered false) are no longer made.
        for (int n = 0; n <= 9; n++) {
            for (final int increment : new int[] { 1, 2, 3, 4, 6 }) {
                for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                    final String message = "n " + n + ", increment " + increment + ", ignoreNotPaired " + ignoreNotPaired;
                    final Integer[] a = new Integer[n];

                    for (int i = 0; i < n; i++) {
                        a[i] = i;
                    }

                    final Src p = Src.ordinary(n);
                    assertEquals(seqPairs(Arrays.asList(a).iterator(), increment, ignoreNotPaired), pairs(Stream.of(p), increment, ignoreNotPaired), message);
                    assertEquals(n, p.cursor, message);
                    assertEquals(p.trace.length() - 1, p.trace.indexOf("f"), message + ": " + p.trace);

                    final Src t = Src.ordinary(n);
                    assertEquals(seqTriples(Arrays.asList(a).iterator(), increment, ignoreNotPaired), triples(Stream.of(t), increment, ignoreNotPaired),
                            message);
                    assertEquals(n, t.cursor, message);
                    assertEquals(t.trace.length() - 1, t.trace.indexOf("f"), message + ": " + t.trace);
                }
            }
        }
    }

    @Test
    public void testSlidingMapLongGapThatRunsIntoTheEnd() {
        // A gap longer than GAP_CLOSED_CHECK_INTERVAL (1024) is skipped in chunks: an end inside it ends the traversal too.
        for (final int endAt : new int[] { 2, 500, 1100, 2100, 3001 }) {
            final Src p = new Src(10_000, endAt);
            assertEquals(pairs(Stream.of(Src.ordinary(endAt)), 3000, false), pairs(Stream.of(p), 3000, false), "end at " + endAt);
            assertEquals(0, p.callsAfterEnd, "end at " + endAt);

            final Src t = new Src(10_000, endAt);
            assertEquals(triples(Stream.of(Src.ordinary(endAt)), 3000, true), triples(Stream.of(t), 3000, true), "end at " + endAt);
            assertEquals(0, t.callsAfterEnd, "end at " + endAt);
        }

        assertEquals(List.of("[0, 1]", "[3000, 3001]"), pairs(Stream.of(new Src(10_000, 3500)), 3000, false));
    }

    @Test
    public void testSlidingMapStillEndsOnClose() {
        final Src src = Src.ordinary(10);
        final Stream<String> s = Stream.of(src).slidingMap(1, false, (a, b) -> w(a, b));
        final Iterator<String> it = s.iterator();
        assertEquals("[0, 1]", it.next());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    // ---------------------------------------------------------------- H5: forEachPair / forEachTriple

    private static List<String> forEachPair(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        s.forEachPair(increment, (a, b) -> out.add(w(a, b)));
        final List<String> result = new ArrayList<>(out);
        Collections.sort(result);
        return result;
    }

    private static List<String> forEachTriple(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        s.forEachTriple(increment, (a, b, c) -> out.add(w(a, b, c)));
        final List<String> result = new ArrayList<>(out);
        Collections.sort(result);
        return result;
    }

    @Test
    public void testForEachPairGapThatRunsIntoTheEndEndsTheLoop() {
        // The example of round 13: [0..4] with the end reported at 3, increment 4 gave (0,1)(3,4).
        final Src src = new Src(5, 3);
        assertEquals(List.of("[0, 1]"), forEachPair(Stream.of(src), 4));
        assertEquals(0, src.callsAfterEnd);

        final Src triple = new Src(7, 4);
        assertEquals(List.of("[0, 1, 2]"), forEachTriple(Stream.of(triple), 5));
        assertEquals(0, triple.callsAfterEnd);
    }

    @Test
    public void testForEachPairAndTripleForEverySourceThatReportsItsEndOnce() {
        for (int n = 1; n <= 9; n++) {
            for (int endAt = 0; endAt < n; endAt++) {
                for (int increment = 1; increment <= 8; increment++) {
                    final String message = "n " + n + ", end at " + endAt + ", increment " + increment;

                    // the wrapper of a plain iterator (it tells the end), a stage with the inherited next() loop (walked
                    // by forEachPair itself), and the parallel form
                    final List<Function<Src, Stream<Integer>>> shapes = List.of(Stream::of, s -> Stream.of(s).map(Function.identity()),
                            s -> Stream.of(s).filter(x -> true), s -> Stream.of(s).parallel(2), s -> Stream.of(s).map(Function.identity()).parallel(3));

                    for (int i = 0; i < shapes.size(); i++) {
                        final Src p = new Src(n, endAt);
                        assertEquals(forEachPair(shapes.get(i).apply(Src.ordinary(endAt)), increment), forEachPair(shapes.get(i).apply(p), increment),
                                message + ", shape " + i);
                        assertEquals(0, p.callsAfterEnd, message + ", shape " + i);

                        final Src t = new Src(n, endAt);
                        assertEquals(forEachTriple(shapes.get(i).apply(Src.ordinary(endAt)), increment), forEachTriple(shapes.get(i).apply(t), increment),
                                message + ", shape " + i);
                        assertEquals(0, t.callsAfterEnd, message + ", shape " + i);
                    }
                }
            }
        }
    }

    @Test
    public void testForEachPairLongGapThatRunsIntoTheEnd() {
        // Longer than the parallel skip chunk (1024).
        for (final int endAt : new int[] { 1, 2, 700, 1500, 2600, 3001 }) {
            for (final boolean parallel : new boolean[] { false, true }) {
                final Src p = new Src(10_000, endAt);
                final Stream<Integer> s = parallel ? Stream.of(p).parallel(2) : Stream.of(p);
                final Stream<Integer> expected = parallel ? Stream.of(Src.ordinary(endAt)).parallel(2) : Stream.of(Src.ordinary(endAt));
                assertEquals(forEachPair(expected, 3000), forEachPair(s, 3000), "end at " + endAt + ", parallel " + parallel);
                assertEquals(0, p.callsAfterEnd, "end at " + endAt + ", parallel " + parallel);
            }
        }
    }

    /**
     * An iterator with an advance(n) of its own that counts its calls (an upstream that skips without reading, such as
     * an array): it is still skipped by one advance(n) per gap.
     */
    static final class CountingAdvance extends ObjIteratorEx<Integer> {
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
        assertEquals(List.of("[0, 1]", "[10, 11]", "[5, 6]"), forEachPair(Stream.of(pairs), 5));
        assertEquals(List.of(3L, 3L), pairs.advances);

        final CountingAdvance triples = new CountingAdvance(13);
        assertEquals(List.of("[0, 1, 2]", "[12, null, null]", "[6, 7, 8]"), forEachTriple(Stream.of(triples), 6));
        assertEquals(List.of(3L, 3L), triples.advances);

        final CountingAdvance parallel = new CountingAdvance(12);
        assertEquals(List.of("[0, 1]", "[10, 11]", "[5, 6]"), forEachPair(Stream.of(parallel).parallel(2), 5));
        assertEquals(List.of(3L, 3L), parallel.advances);
    }

    @Test
    public void testForEachPairOrdinarySourcesReadTheSameElements() {
        for (int n = 0; n <= 10; n++) {
            for (int increment = 1; increment <= 7; increment++) {
                final String message = "n " + n + ", increment " + increment;
                final Integer[] a = new Integer[n];

                for (int i = 0; i < n; i++) {
                    a[i] = i;
                }

                final Src p = Src.ordinary(n);
                assertEquals(forEachPair(Stream.of(a), increment), forEachPair(Stream.of(p), increment), message);
                assertEquals(p.trace.length() - 1, p.trace.indexOf("f") < 0 ? p.trace.length() - 1 : p.trace.indexOf("f"), message + ": " + p.trace);

                final Src t = Src.ordinary(n);
                assertEquals(forEachTriple(Stream.of(a), increment), forEachTriple(Stream.of(t), increment), message);
                assertEquals(t.trace.length() - 1, t.trace.indexOf("f") < 0 ? t.trace.length() - 1 : t.trace.indexOf("f"), message + ": " + t.trace);
            }
        }

        // The calls made for an ordinary source, as before: the gap (2, 3) is walked by hasNext()/next().
        final Src src = Src.ordinary(6);
        assertEquals(List.of("[0, 1]", "[4, 5]"), forEachPair(Stream.of(src), 4));
        assertEquals("tntnttntntntnf", src.trace.toString());

        // ... and without the hasNext() after a gap that ran into the end (it was "tntnttnff").
        final Src endInGap = Src.ordinary(3);
        assertEquals(List.of("[0, 1]"), forEachPair(Stream.of(endInGap), 4));
        assertEquals("tntnttnf", endInGap.trace.toString());
    }

    // ---------------------------------------------------------------- H5: sliding

    @Test
    public void testSlidingGapThatRunsIntoTheEndEndsTheStream() {
        for (int n = 1; n <= 9; n++) {
            for (int endAt = 0; endAt < n; endAt++) {
                for (int windowSize = 1; windowSize <= 3; windowSize++) {
                    for (int increment = windowSize + 1; increment <= 7; increment++) {
                        if (endAt % increment > 0 && endAt % increment < windowSize) {
                            continue; // the end reported inside a window: sliding asks again after a short window, as before
                        }

                        final String message = "n " + n + ", end at " + endAt + ", window " + windowSize + ", increment " + increment;
                        final List<List<Integer>> expected = Stream.of(Src.ordinary(endAt)).sliding(windowSize, increment).toList();

                        final Src a = new Src(n, endAt);
                        assertEquals(expected, Stream.of(a).sliding(windowSize, increment).toList(), message);
                        assertEquals(0, a.callsAfterEnd, message);

                        final Src b = new Src(n, endAt);
                        assertEquals(expected, Stream.of(b).sliding(windowSize, increment, java.util.stream.Collectors.toList()).toList(), message);
                        assertEquals(0, b.callsAfterEnd, message);
                    }
                }
            }
        }

        // a long gap (skipped in chunks of 1024)
        final Src longGap = new Src(10_000, 2000);
        assertEquals(List.of(List.of(0, 1)), Stream.of(longGap).sliding(2, 3000).toList());
        assertEquals(0, longGap.callsAfterEnd);
    }

    @Test
    public void testSlidingIteratorStaysEndedAfterAGapRanIntoTheEnd() {
        final Src src = new Src(10, 3);

        try (Stream<List<Integer>> s = Stream.of(src).sliding(2, 4)) {
            final ObjIteratorEx<List<Integer>> it = (ObjIteratorEx<List<Integer>>) s.iterator();
            assertEquals(List.of(0, 1), it.next());
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(0, it.count());
            it.advance(3);
            assertFalse(it.hasNext());
        }

        assertEquals(0, src.callsAfterEnd);

        // count() and advance(n) right after the window, with the gap still pending
        final Src forCount = new Src(10, 3);

        try (Stream<List<Integer>> s = Stream.of(forCount).sliding(2, 4)) {
            final ObjIteratorEx<List<Integer>> it = (ObjIteratorEx<List<Integer>>) s.iterator();
            assertEquals(List.of(0, 1), it.next());
            assertEquals(0, it.count());
            assertEquals(0, it.count());
        }

        assertEquals(0, forCount.callsAfterEnd);
    }

    @Test
    public void testSlidingOrdinarySourcesReadTheSameElements() {
        for (int n = 0; n <= 10; n++) {
            for (int windowSize = 1; windowSize <= 3; windowSize++) {
                for (int increment = 1; increment <= 7; increment++) {
                    final String message = "n " + n + ", window " + windowSize + ", increment " + increment;
                    final Integer[] a = new Integer[n];

                    for (int i = 0; i < n; i++) {
                        a[i] = i;
                    }

                    final Src src = Src.ordinary(n);
                    assertEquals(Stream.of(a).sliding(windowSize, increment).toList(), Stream.of(src).sliding(windowSize, increment).toList(), message);
                    assertEquals(n, src.cursor, message);

                    // a gap that ran into the end: the source is not asked again
                    if (increment > windowSize && n % increment >= windowSize) {
                        assertEquals(0, src.callsAfterEnd, message);
                    }

                    final Src counted = Src.ordinary(n);
                    assertEquals(Stream.of(a).sliding(windowSize, increment).count(), Stream.of(counted).sliding(windowSize, increment).count(), message);
                }
            }
        }
    }
}
