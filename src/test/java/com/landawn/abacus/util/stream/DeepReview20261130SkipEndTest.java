package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;

/**
 * Tests for round 16 of the deep review 2026-11-30, stream side:
 * <ul>
 * <li>{@code Stream.skip(n)}: when its own skip of the first {@code n} elements runs into the end of the source, the
 * stream has ended and the source is not asked again (it was asked once more, so a source that reports its end once and
 * then delivers more went on after it).</li>
 * <li>{@code Seq.stream()}: {@code forEachPair}/{@code forEachTriple} end where the source has reported its end inside
 * a gap, as over the sequence itself (the bridge iterator skipped the gap by an {@code advance(n)} that does not tell
 * where it stopped, and the source was asked once more).</li>
 * </ul>
 */
public class DeepReview20261130SkipEndTest extends TestBase {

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

    private static List<String> pairs(final Stream<Integer> s, final int increment) {
        final List<String> out = new ArrayList<>();
        s.forEachPair(increment, (a, b) -> out.add(a + "," + b));
        return out;
    }

    @Test
    public void testSkipEndsWhereItsOwnSkipRanIntoTheEnd() {
        // [0..7], the end reported at 2 while skip(3) skips 0, 1, 2
        final Src src = new Src(8, 2);
        assertEquals(List.of(), Stream.of(src).skip(3).toList());
        assertEquals(0, src.callsAfterEnd);

        final Src counted = new Src(8, 2);
        assertEquals(0, Stream.of(counted).skip(3).count());
        assertEquals(0, counted.callsAfterEnd);

        final Src paired = new Src(8, 0);
        assertEquals(List.of(), pairs(Stream.of(paired).skip(1), 4));
        assertEquals(0, paired.callsAfterEnd);

        final Src parallel = new Src(8, 0);
        assertEquals(List.of(), pairs(Stream.of(parallel).skip(1).parallel(2), 4));
        assertEquals(0, parallel.callsAfterEnd);
    }

    @Test
    public void testSkipIteratorStaysEnded() {
        final Iterator<Integer> it = Stream.of(new Src(8, 1)).skip(3).iterator();
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testSkipOverOrdinarySourcesIsUnchanged() {
        assertEquals(List.of(3, 4, 5), Stream.of(new Src(6, -1)).skip(3).toList());
        assertEquals(List.of(), Stream.of(new Src(2, -1)).skip(3).toList());
        assertEquals(3, Stream.of(new Src(6, -1)).skip(3).count());
        assertEquals(List.of("1,2", "5,6"), pairs(Stream.of(new Src(8, -1)).skip(1), 4));
        assertEquals(List.of(3, 4), Stream.of(List.of(1, 2, 3, 4).iterator()).skip(2).toList());
        assertEquals(List.of(), Stream.of(List.of(1, 2).iterator()).skip(5).toList());
    }

    @Test
    public void testForEachPairOverSeqStreamEndsAtAnEndReportedInsideAGap() {
        // [0..7], the end reported at 3: the gap after (0,1) is 2, 3
        final Src src = new Src(8, 3);
        assertEquals(List.of("0,1"), pairs(Seq.<Integer, RuntimeException> of(src).stream(), 4));
        assertEquals(0, src.callsAfterEnd);

        final Src mapped = new Src(8, 3);
        assertEquals(List.of("0,1"), pairs(Seq.<Integer, RuntimeException> of(mapped).mapFirst(x -> x).stream(), 4));
        assertEquals(0, mapped.callsAfterEnd);

        final Src tripled = new Src(10, 4);
        final List<String> triples = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(tripled).stream().forEachTriple(5, (a, b, c) -> triples.add(a + "," + b + "," + c));
        assertEquals(List.of("0,1,2"), triples);
        assertEquals(0, tripled.callsAfterEnd);

        // a stage of the stream that passes the skip on to the bridge
        final Src limited = new Src(8, 3);
        assertEquals(List.of("0,1"), pairs(Seq.<Integer, RuntimeException> of(limited).stream().mapFirst(x -> x), 4));
        assertEquals(0, limited.callsAfterEnd);

        // ordinary sources: as before
        assertEquals(List.of("0,1", "4,5", "8,9"), pairs(Seq.<Integer, RuntimeException> of(new Src(11, -1)).stream(), 4));
        assertEquals(List.of("0,1", "4,null"), pairs(Seq.<Integer, RuntimeException> of(0, 1, 2, 3, 4).stream(), 4));
    }
}
