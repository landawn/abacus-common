package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 15 of the deep review 2026-11-30, Seq side: a gap skipped by {@code Seq.forEachPair}/
 * {@code forEachTriple} through a stage that passes the skip on to its upstream ({@code mapFirst}, {@code onFirst},
 * {@code peekFirst}, {@code limit}, {@code skip}, {@code appendIfEmpty}, {@code defaultIfEmpty}, {@code ifEmpty},
 * {@code throwIfEmpty}, the tail of {@code splitAt(Predicate)}, {@code defer}) ends the traversal when the source reports
 * its end inside it, as without such a stage (round 14): the source is not asked again (r169 and round 14: it was asked
 * once more, and {@code onFirst(..).forEachPair(4, ..)} over [0..7] with the end reported at 3 gave (0,1)(3,4)(7,null)).
 * Ordinary sources give the same windows.
 */
public class DeepReview20261130GapPassOnSeqTest extends TestBase {

    /**
     * {@code 0 .. n - 1}; the first {@code hasNext()} asked at cursor {@code endAt} returns {@code false} once. Counts the
     * calls made after it first answered {@code false}.
     */
    static final class Src implements Iterator<Integer> {
        final int n;
        final int endAt;
        int cursor = 0;
        boolean endReported = false;
        boolean saidFalse = false;
        int callsAfterEnd = 0;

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
                return false;
            }

            final boolean result = cursor < n;
            saidFalse |= !result;
            return result;
        }

        @Override
        public Integer next() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private static final Map<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> STAGES = new LinkedHashMap<>();

    static {
        STAGES.put("mapFirst", s -> s.mapFirst(x -> x));
        STAGES.put("onFirst", s -> s.onFirst(x -> {
        }));
        STAGES.put("peekFirst", s -> s.peekFirst(x -> {
        }));
        STAGES.put("limit", s -> s.limit(100));
        STAGES.put("appendIfEmpty(Collection)", s -> s.appendIfEmpty(Arrays.asList(-1)));
        STAGES.put("appendIfEmpty(Supplier)", s -> s.appendIfEmpty(() -> Seq.of(-1)));
        STAGES.put("defaultIfEmpty", s -> s.defaultIfEmpty(-1));
        STAGES.put("ifEmpty", s -> s.ifEmpty(() -> {
        }));
        STAGES.put("throwIfEmpty", Seq::throwIfEmpty);
        STAGES.put("defer", s -> Seq.defer(() -> s));
        STAGES.put("map.mapFirst.limit", s -> s.map(x -> x).mapFirst(x -> x).limit(100));
        STAGES.put("onFirst.appendIfEmpty.limit", s -> s.onFirst(x -> {
        }).appendIfEmpty(Arrays.asList(-1)).limit(100));
    }

    private static List<String> pairs(final Seq<Integer, RuntimeException> s, final int increment) {
        final List<String> out = new ArrayList<>();
        s.forEachPair(increment, (a, b) -> out.add(a + "," + b));
        return out;
    }

    private static List<String> triples(final Seq<Integer, RuntimeException> s, final int increment) {
        final List<String> out = new ArrayList<>();
        s.forEachTriple(increment, (a, b, c) -> out.add(a + "," + b + "," + c));
        return out;
    }

    private static Seq<Integer, RuntimeException> of(final Iterator<Integer> it) {
        return Seq.of(it);
    }

    @Test
    public void testForEachPairEndsAtAnEndReportedInsideAGapPassedOn() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : STAGES.entrySet()) {
            // [0..7], the end reported at 3: the gap after (0,1) is 2, 3, and the end is reported while it is skipped.
            final Src src = new Src(8, 3);
            assertEquals(List.of("0,1"), pairs(e.getValue().apply(of(src)), 4), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());
        }
    }

    @Test
    public void testForEachTripleEndsAtAnEndReportedInsideAGapPassedOn() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : STAGES.entrySet()) {
            // [0..9], the end reported at 4: the gap after (0,1,2) is 3, 4.
            final Src src = new Src(10, 4);
            assertEquals(List.of("0,1,2"), triples(e.getValue().apply(of(src)), 5), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());
        }
    }

    @Test
    public void testSkipPassesTheGapOnToo() {
        // skip(1) skips 0 first (its own skip, not a gap); the gap after (1,2) is 3, 4 and the end is reported at 4.
        final Src src = new Src(9, 4);
        assertEquals(List.of("1,2"), pairs(of(src).skip(1), 4));
        assertEquals(0, src.callsAfterEnd);

        final Src src3 = new Src(11, 5);
        assertEquals(List.of("1,2,3"), triples(of(src3).skip(1), 5));
        assertEquals(0, src3.callsAfterEnd);
    }

    @Test
    public void testTailOfSplitAtPredicatePassesTheGapOnToo() {
        // The first element satisfies the predicate: the first part is empty and the tail is the whole source.
        final Src src = new Src(8, 3);
        final Seq<Integer, RuntimeException> tail = of(src).splitAt(x -> true).skip(1).first().orElseThrow();
        assertEquals(List.of("0,1"), pairs(tail, 4));
        assertEquals(0, src.callsAfterEnd);
    }

    @Test
    public void testOrdinarySourcesGiveTheSameWindowsAndAreNotAskedAgainAfterTheirEnd() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : STAGES.entrySet()) {
            // [0..10]: the last gap (10 and one more) runs into the end, which is then not asked again.
            final Src src = Src.ordinary(11);
            assertEquals(List.of("0,1", "4,5", "8,9"), pairs(e.getValue().apply(of(src)), 4), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());

            final Src src3 = Src.ordinary(13);
            assertEquals(List.of("0,1,2", "5,6,7", "10,11,12"), triples(e.getValue().apply(of(src3)), 5), e.getKey());
        }

        // a window that cannot be filled is the last one, as before; arrays (skipped by a cursor move) as before
        assertEquals(List.of("0,1", "4,null"), pairs(of(Src.ordinary(5)).mapFirst(x -> x), 4));
        assertEquals(List.of("0,1,2", "5,null,null"), triples(of(Src.ordinary(6)).limit(100), 5));
        assertEquals(List.of("0,1", "4,5", "8,9"), pairs(Seq.<Integer, RuntimeException> of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10).mapFirst(x -> x), 4));
        assertEquals(List.of("1,2", "5,6", "9,10"), pairs(Seq.<Integer, RuntimeException> of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10).skip(1).limit(100), 4));
    }
}
