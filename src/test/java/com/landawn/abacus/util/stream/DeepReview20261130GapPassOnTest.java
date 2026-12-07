package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 15 of the deep review 2026-11-30: a gap skipped by {@code forEachPair}/{@code forEachTriple} through a
 * stage that passes the skip on to its upstream ({@code mapFirst}, {@code onFirst}, {@code peekFirst}, {@code limit},
 * {@code skip}, {@code skipRange}, {@code appendIfEmpty}, {@code defaultIfEmpty}, {@code ifEmpty}, {@code throwIfEmpty},
 * the tail of {@code splitAt(Predicate)}, {@code defer}) ends the traversal when the source reports its end inside it, as
 * without such a stage (round 14): the source is not asked again. Before, the stage skipped by its upstream's
 * {@code advance(n)}, which does not tell where it stopped, and the source was asked once more: one that reports its end
 * once and then delivers more went on after the gap ({@code mapFirst(..).forEachPair(4, ..)} over [0..7] with the end
 * reported at 3 gave (0,1)(3,4)(7,null) instead of (0,1), with 12 calls after the end). Ordinary sources give the same
 * windows and are read the same way; an upstream with an {@code advance(n)} of its own is still skipped by it.
 */
public class DeepReview20261130GapPassOnTest extends TestBase {

    /**
     * {@code 0 .. n - 1}; the first {@code hasNext()} asked at cursor {@code endAt} returns {@code false} once (a source
     * that reports its end once and then delivers more). Counts the calls made after it first answered {@code false}.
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
        public synchronized boolean hasNext() {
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
        public synchronized Integer next() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    /**
     * {@code 0 .. n - 1} with an {@code advance(n)} of its own (a cursor move), recording its calls.
     */
    static final class OwnAdvance extends ObjIteratorEx<Integer> {
        final int n;
        int cursor = 0;
        int nextCalls = 0;
        final List<Long> advanceCalls = new ArrayList<>();

        OwnAdvance(final int n) {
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

            nextCalls++;
            return cursor++;
        }

        @Override
        public void advance(final long k) {
            advanceCalls.add(k);

            if (k > 0) {
                cursor = (int) Math.min(n, cursor + k);
            }
        }
    }

    private static final Map<String, Function<Stream<Integer>, Stream<Integer>>> STAGES = new LinkedHashMap<>();

    static {
        STAGES.put("mapFirst", s -> s.mapFirst(x -> x));
        STAGES.put("onFirst", s -> s.onFirst(x -> {
        }));
        STAGES.put("peekFirst", s -> s.peekFirst(x -> {
        }));
        STAGES.put("limit", s -> s.limit(100));
        STAGES.put("skipRange", s -> s.skipRange(100, 200));
        STAGES.put("appendIfEmpty(Collection)", s -> s.appendIfEmpty(Arrays.asList(-1)));
        STAGES.put("appendIfEmpty(Supplier)", s -> s.appendIfEmpty(() -> Stream.of(-1)));
        STAGES.put("defaultIfEmpty", s -> s.defaultIfEmpty(-1));
        STAGES.put("ifEmpty", s -> s.ifEmpty(() -> {
        }));
        STAGES.put("throwIfEmpty", Stream::throwIfEmpty);
        STAGES.put("defer", s -> Stream.defer(() -> s));
        STAGES.put("map.mapFirst.limit", s -> s.map(x -> x).mapFirst(x -> x).limit(100));
        STAGES.put("mapFirst.appendIfEmpty.skipRange", s -> s.mapFirst(x -> x).appendIfEmpty(Arrays.asList(-1)).skipRange(100, 200));
    }

    private static List<String> pairs(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        s.forEachPair(increment, (a, b) -> out.add(a + "," + b));
        return out;
    }

    private static List<String> triples(final Stream<Integer> s, final int increment) {
        final List<String> out = Collections.synchronizedList(new ArrayList<>());
        s.forEachTriple(increment, (a, b, c) -> out.add(a + "," + b + "," + c));
        return out;
    }

    private static List<String> sorted(final List<String> list) {
        final List<String> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    @Test
    public void testForEachPairEndsAtAnEndReportedInsideAGapPassedOn() {
        for (final Map.Entry<String, Function<Stream<Integer>, Stream<Integer>>> e : STAGES.entrySet()) {
            // [0..7], the end reported at 3: the gap after (0,1) is 2, 3, and the end is reported while it is skipped.
            final Src src = new Src(8, 3);
            assertEquals(List.of("0,1"), pairs(e.getValue().apply(Stream.of(src)), 4), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());
        }
    }

    @Test
    public void testArrayAppendIfEmptyPassesOnEndInsidePairGap() {
        final Src fallback = Src.ordinary(3);
        final Stream<Integer> stream = Stream.of(new Integer[0]).appendIfEmpty(() -> Stream.of(fallback));

        assertEquals(List.of("0,1"), pairs(stream, 4));
        assertEquals(0, fallback.callsAfterEnd);
    }

    @Test
    public void testForEachTripleEndsAtAnEndReportedInsideAGapPassedOn() {
        for (final Map.Entry<String, Function<Stream<Integer>, Stream<Integer>>> e : STAGES.entrySet()) {
            // [0..9], the end reported at 4: the gap after (0,1,2) is 3, 4.
            final Src src = new Src(10, 4);
            assertEquals(List.of("0,1,2"), triples(e.getValue().apply(Stream.of(src)), 5), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());
        }
    }

    @Test
    public void testParallelForEachPairAndTripleEndAtAnEndReportedInsideAGapPassedOn() {
        for (final Map.Entry<String, Function<Stream<Integer>, Stream<Integer>>> e : STAGES.entrySet()) {
            final Src src = new Src(8, 3);
            assertEquals(List.of("0,1"), pairs(e.getValue().apply(Stream.of(src)).parallel(2), 4), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());

            final Src src3 = new Src(10, 4);
            assertEquals(List.of("0,1,2"), triples(e.getValue().apply(Stream.of(src3)).parallel(2), 5), e.getKey());
            assertEquals(0, src3.callsAfterEnd, e.getKey());
        }

        // the stage added to a parallel stream
        final Src src = new Src(8, 3);
        assertEquals(List.of("0,1"), pairs(Stream.of(src).parallel(2).mapFirst(x -> x), 4));
        assertEquals(0, src.callsAfterEnd);
    }

    @Test
    public void testSkipPassesTheGapOnToo() {
        // skip(1) skips 0 first (its own skip, not a gap); the gap after (1,2) is 3, 4 and the end is reported at 4.
        final Src src = new Src(9, 4);
        assertEquals(List.of("1,2"), pairs(Stream.of(src).skip(1), 4));
        assertEquals(0, src.callsAfterEnd);

        final Src src3 = new Src(11, 5);
        assertEquals(List.of("1,2,3"), triples(Stream.of(src3).skip(1), 5));
        assertEquals(0, src3.callsAfterEnd);
    }

    @Test
    public void testTailOfSplitAtPredicatePassesTheGapOnToo() {
        // The first element satisfies the predicate: the first part is empty and the tail is the whole source.
        final Src src = new Src(8, 3);
        final Iterator<Stream<Integer>> parts = Stream.of(src).splitAt(x -> true).iterator();
        parts.next();
        assertEquals(List.of("0,1"), pairs(parts.next(), 4));
        assertEquals(0, src.callsAfterEnd);
    }

    @Test
    public void testOrdinarySourcesGiveTheSameWindowsAndAreNotAskedAgainAfterTheirEnd() {
        for (final Map.Entry<String, Function<Stream<Integer>, Stream<Integer>>> e : STAGES.entrySet()) {
            // [0..10]: the last gap (10 and one more) runs into the end, which is then not asked again (r169 asked once
            // more; an ordinary source answers false again, so only the call is saved).
            final Src src = Src.ordinary(11);
            assertEquals(List.of("0,1", "4,5", "8,9"), pairs(e.getValue().apply(Stream.of(src)), 4), e.getKey());
            assertEquals(0, src.callsAfterEnd, e.getKey());

            final Src src3 = Src.ordinary(13);
            assertEquals(List.of("0,1,2", "5,6,7", "10,11,12"), triples(e.getValue().apply(Stream.of(src3)), 5), e.getKey());

            final Src par = Src.ordinary(11);
            assertEquals(List.of("0,1", "4,5", "8,9"), sorted(pairs(e.getValue().apply(Stream.of(par)).parallel(2), 4)), e.getKey());
        }

        // a window that cannot be filled is the last one, as before
        assertEquals(List.of("0,1", "4,null"), pairs(Stream.of(Src.ordinary(5)).mapFirst(x -> x), 4));
        assertEquals(List.of("0,1,2", "5,null,null"), triples(Stream.of(Src.ordinary(6)).limit(100), 5));
    }

    @Test
    public void testAnUpstreamWithItsOwnAdvanceIsStillSkippedByIt() {
        // mapFirst, skip and appendIfEmpty pass the gap on to the upstream's own advance(n), as before: the skipped
        // elements are not read.
        final OwnAdvance first = new OwnAdvance(12);
        assertEquals(List.of("0,1", "4,5", "8,9"), pairs(Stream.of(first).mapFirst(x -> x), 4));
        assertEquals(List.of(2L, 2L, 2L), first.advanceCalls);
        assertEquals(6, first.nextCalls);

        // skip(1) reads its own prefix (0) by next(): the upstream is not failure-atomic
        final OwnAdvance skipped = new OwnAdvance(13);
        assertEquals(List.of("1,2", "5,6", "9,10"), pairs(Stream.of(skipped).skip(1), 4));
        assertEquals(List.of(2L, 2L, 2L), skipped.advanceCalls);
        assertEquals(7, skipped.nextCalls);

        final OwnAdvance appended = new OwnAdvance(12);
        assertEquals(List.of("0,1,2", "5,6,7", "10,11,null"), triples(Stream.of(appended).appendIfEmpty(Arrays.asList(-1)), 5));
        assertEquals(List.of(2L, 2L), appended.advanceCalls);
        assertEquals(8, appended.nextCalls);
    }
}
