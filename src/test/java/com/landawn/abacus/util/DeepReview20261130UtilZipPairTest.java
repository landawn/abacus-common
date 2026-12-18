package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 13 of the deep review 2026-11-30 (utility methods aligned with fixes already made in the stream
 * classes):
 * <ul>
 * <li>F2: padded iterator zips retain earlier values when a later input throws.</li>
 * <li>F3: {@code N.forEachPair} / {@code N.forEachTriple} (Iterator and Iterable forms) end after a partial window and do
 * not ask the iterator again after it reported its end within a window, as {@code Seq.forEachPair} /
 * {@code Seq.forEachTriple}; the windows are those of {@code Seq} for every increment, also for an iterator that
 * reports its end once and then delivers more. The array forms were already equal to {@code Seq} and are unchanged.</li>
 * </ul>
 */
public class DeepReview20261130UtilZipPairTest extends TestBase {

    // ---------------------------------------------------------------------------------------------------------------
    // F2
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The values {@code prefix + 0 .. prefix + (n - 1)}; the first {@code hasNext()} (or {@code next()}) asked at
     * position {@code failAt} throws once without consuming anything. Counts the calls.
     */
    private static final class FailingSource implements Iterator<String> {
        private final String prefix;
        private final int n;
        private final int failAt;
        private final boolean inHasNext;
        private int cursor = 0;
        private boolean failed = false;
        int hasNextCalls = 0;
        int nextCalls = 0;

        FailingSource(final String prefix, final int n, final int failAt, final boolean inHasNext) {
            this.prefix = prefix;
            this.n = n;
            this.failAt = failAt;
            this.inHasNext = inHasNext;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;

            if (inHasNext && !failed && cursor == failAt) {
                failed = true;
                throw new IllegalStateException("input failure");
            }

            return cursor < n;
        }

        @Override
        public String next() {
            nextCalls++;

            if (!inHasNext && !failed && cursor == failAt) {
                failed = true;
                throw new IllegalStateException("input failure");
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return prefix + cursor++;
        }
    }

    /** Drains the iterator, recording "X" for each IllegalStateException and retrying. */
    private static List<String> drainWithRetries(final Iterator<String> it) {
        final List<String> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    return out;
                }

                out.add(it.next());
            } catch (final IllegalStateException e) {
                out.add("X");
            }
        }

        throw new AssertionError("no end: " + out);
    }

    @Test
    public void testF2_twoInputs_aFailureOfTheSecondInputPreservesTheFirstValue() {
        // a = [a0, a1], b = [b0, b1]; b.next() fails once at b0, after a0 was read for the first pair
        Iterator<String> it = Iterators.zip(new FailingSource("a", 2, -1, false), new FailingSource("b", 2, 0, false), "A", "B", (x, y) -> x + y);
        assertEquals(Arrays.asList("X", "a0b0", "a1b1"), drainWithRetries(it));

        // the same with a failing b.hasNext()
        it = Iterators.zip(new FailingSource("a", 2, -1, false), new FailingSource("b", 2, 1, true), "A", "B", (x, y) -> x + y);
        assertEquals(Arrays.asList("a0b0", "X", "a1b1"), drainWithRetries(it));

        // b runs out: its default fills in, also after a failure at its end
        it = Iterators.zip(new FailingSource("a", 3, -1, false), new FailingSource("b", 1, 1, true), "A", "B", (x, y) -> x + y);
        assertEquals(Arrays.asList("a0b0", "X", "a1B", "a2B"), drainWithRetries(it));

        // Iterable form
        final List<String> la = Arrays.asList("a0", "a1");
        final Iterable<String> lb = () -> new FailingSource("b", 2, 0, true);
        assertEquals(Arrays.asList("X", "a0b0", "a1b1"), drainWithRetries(Iterators.zip(la, lb, "A", "B", (x, y) -> x + y)));
    }

    @Test
    public void testF2_threeInputs_aFailureOfALaterInputPreservesEarlierValues() {
        // c.next() fails after a0 and b0 were read
        Iterator<String> it = Iterators.zip(new FailingSource("a", 2, -1, false), new FailingSource("b", 2, -1, false), new FailingSource("c", 2, 0, false),
                "A", "B", "C", (x, y, z) -> x + y + z);
        assertEquals(Arrays.asList("X", "a0b0c0", "a1b1c1"), drainWithRetries(it));

        // b.hasNext() fails after a1 was read
        it = Iterators.zip(new FailingSource("a", 2, -1, false), new FailingSource("b", 2, 1, true), new FailingSource("c", 2, -1, false), "A", "B", "C",
                (x, y, z) -> x + y + z);
        assertEquals(Arrays.asList("a0b0c0", "X", "a1b1c1"), drainWithRetries(it));

        // The first input is exhausted. The second input's value survives the third input's failure.
        it = Iterators.zip(new FailingSource("a", 1, -1, false), new FailingSource("b", 2, -1, false), new FailingSource("c", 2, 1, false), "A", "B", "C",
                (x, y, z) -> x + y + z);
        assertEquals(Arrays.asList("a0b0c0", "X", "Ab1c1"), drainWithRetries(it));

        // Iterable form
        final List<String> la = Arrays.asList("a0", "a1");
        final List<String> lb = Arrays.asList("b0");
        final Iterable<String> lc = () -> new FailingSource("c", 3, 1, false);
        assertEquals(Arrays.asList("a0b0c0", "X", "a1Bc1", "ABc2"), drainWithRetries(Iterators.zip(la, lb, lc, "A", "B", "C", (x, y, z) -> x + y + z)));
    }

    @Test
    public void testF2_retryDoesNotProbeOrReadTheEarlierInputAgain() {
        final FailingSource a = new FailingSource("a", 3, -1, false);
        final FailingSource b = new FailingSource("b", 3, 1, false);
        assertEquals(Arrays.asList("a0b0", "X", "a1b1", "a2b2"), drainWithRetries(Iterators.zip(a, b, "A", "B", (x, y) -> x + y)));

        final FailingSource a2 = new FailingSource("a", 3, -1, false);
        final FailingSource b2 = new FailingSource("b", 3, -1, false);
        assertEquals(Arrays.asList("a0b0", "a1b1", "a2b2"), drainWithRetries(Iterators.zip(a2, b2, "A", "B", (x, y) -> x + y)));

        assertEquals(a2.hasNextCalls, a.hasNextCalls);
        assertEquals(a2.nextCalls, a.nextCalls);
        assertEquals(b2.nextCalls + 1, b.nextCalls); // the failed call
    }

    @Test
    public void testF2_ordinaryInputs_unchanged() {
        assertEquals(Arrays.asList("a1", "empty2"),
                drainWithRetries(Iterators.zip(Arrays.asList("a").iterator(), Arrays.asList("1", "2").iterator(), "empty", "0", (s, i) -> s + i)));
        assertEquals(Arrays.asList("Alice,30,NYC", "Unknown,25,N/A"), drainWithRetries(Iterators.zip(Arrays.asList("Alice"), Arrays.asList("30", "25"),
                Arrays.asList("NYC"), "Unknown", "0", "N/A", (n, g, c) -> n + "," + g + "," + c)));
        assertEquals(Arrays.asList("xB"), drainWithRetries(Iterators.zip(Arrays.asList("x").iterator(), (Iterator<String>) null, "A", "B", (x, y) -> x + y)));
        assertEquals(List.of(), drainWithRetries(Iterators.zip((Iterator<String>) null, (Iterator<String>) null, "A", "B", (x, y) -> x + y)));

        // an exhausted input is not asked again (the latch is kept)
        final FailingSource shortOne = new FailingSource("a", 1, -1, false);
        assertEquals(Arrays.asList("a0b0", "Ab1", "Ab2"),
                drainWithRetries(Iterators.zip(shortOne, new FailingSource("b", 3, -1, false), "A", "B", (x, y) -> x + y)));
        assertEquals(2, shortOne.hasNextCalls);

        // the zip function's failure drops that tuple (round 12), as before
        final Iterator<String> it = Iterators.zip(Arrays.asList("a0", "a1").iterator(), Arrays.asList("b0", "b1").iterator(), "A", "B", (x, y) -> {
            if (x.equals("a0")) {
                throw new IllegalStateException("zip function");
            }

            return x + y;
        });
        assertEquals(Arrays.asList("X", "a1b1"), drainWithRetries(it));
        assertThrows(NoSuchElementException.class, it::next);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // F3
    // ---------------------------------------------------------------------------------------------------------------

    /** 0 .. n - 1; the first hasNext() asked at position {@code endAt} reports the end once. Counts the later asks. */
    private static final class GlitchSource implements Iterator<Integer> {
        private final int n;
        private final int endAt;
        private int cursor = 0;
        private boolean endReported = false;
        int asksAfterEnd = 0;
        final StringBuilder calls = new StringBuilder();

        GlitchSource(final int n, final int endAt) {
            this.n = n;
            this.endAt = endAt;
        }

        @Override
        public boolean hasNext() {
            if (endReported) {
                asksAfterEnd++;
            }

            if (cursor >= n || cursor == endAt && !endReported) {
                endReported = true;
                calls.append('f');
                return false;
            }

            calls.append('t');
            return true;
        }

        @Override
        public Integer next() {
            calls.append('n');

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private static String pairs(final int kind, final Iterator<Integer> source, final int increment) {
        final StringBuilder sb = new StringBuilder();

        if (kind == 0) {
            N.forEachPair(source, increment, (a, b) -> sb.append('(').append(a).append(',').append(b).append(')'));
        } else {
            Seq.<Integer, RuntimeException> of(source).forEachPair(increment, (a, b) -> sb.append('(').append(a).append(',').append(b).append(')'));
        }

        return sb.toString();
    }

    private static String triples(final int kind, final Iterator<Integer> source, final int increment) {
        final StringBuilder sb = new StringBuilder();

        if (kind == 0) {
            N.forEachTriple(source, increment, (a, b, c) -> sb.append('(').append(a).append(',').append(b).append(',').append(c).append(')'));
        } else {
            Seq.<Integer, RuntimeException> of(source)
                    .forEachTriple(increment, (a, b, c) -> sb.append('(').append(a).append(',').append(b).append(',').append(c).append(')'));
        }

        return sb.toString();
    }

    private static Integer[] range(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testF3_endAfterAPartialWindow_iteratorNotAskedAgain() {
        // a source that reports its end once (at position 1) and then delivers more
        GlitchSource src = new GlitchSource(5, 1);
        assertEquals("(0,null)", pairs(0, src, 1)); // was (0,null)(null,1)(1,2)(2,3)(3,4)
        assertEquals(0, src.asksAfterEnd);

        src = new GlitchSource(5, 1);
        assertEquals("(0,null)", pairs(0, src, 2)); // was (0,null)(1,2)(3,4)
        assertEquals(0, src.asksAfterEnd);

        src = new GlitchSource(7, 4);
        assertEquals("(0,1,2)(2,3,null)", triples(0, src, 2)); // was (0,1,2)(2,3,null)(null,4,5)(5,6,null)
        assertEquals(0, src.asksAfterEnd);

        src = new GlitchSource(5, 1);
        assertEquals("(0,null,null)", triples(0, src, 1));
        assertEquals(0, src.asksAfterEnd);

        // an ordinary source is not asked again after its end either
        src = new GlitchSource(1, -1);
        assertEquals("(0,null,null)", triples(0, src, 1));
        assertEquals("tnf", src.calls.toString()); // was tnfff: asked twice more after its end
        src = new GlitchSource(3, -1);
        assertEquals("(0,1)(2,null)", pairs(0, src, 2));
        assertEquals("tntntnf", src.calls.toString()); // was tntntnff

        // Iterable form
        final StringBuilder sb = new StringBuilder();
        N.forEachPair(() -> new GlitchSource(5, 1), 1, (a, b) -> sb.append('(').append(a).append(',').append(b).append(')'));
        assertEquals("(0,null)", sb.toString());
        sb.setLength(0);
        N.forEachTriple(() -> new GlitchSource(5, 2), 1, (a, b, c) -> sb.append('(').append(a).append(',').append(b).append(',').append(c).append(')'));
        assertEquals("(0,1,null)", sb.toString());
    }

    /**
     * For every source size, increment and position of a once-reported end, N gives the windows of Seq and calls the
     * iterator's hasNext()/next() in the same order. (After a gap that reached the reported end, both ask once more:
     * Seq's elements.advance(..) is followed by a hasNext() check.)
     */
    @Test
    public void testF3_sameWindowsAndCallsAsSeq_everyIncrement() {
        int cases = 0;

        for (int n = 0; n <= 8; n++) {
            for (int endAt = -1; endAt < n; endAt++) {
                for (int inc = 1; inc <= 7; inc++) {
                    final String c = "n=" + n + " endAt=" + endAt + " inc=" + inc;
                    GlitchSource s1 = new GlitchSource(n, endAt);
                    GlitchSource s2 = new GlitchSource(n, endAt);
                    assertEquals(pairs(1, s2, inc), pairs(0, s1, inc), c);
                    assertEquals(s2.calls.toString(), s1.calls.toString(), c);

                    s1 = new GlitchSource(n, endAt);
                    s2 = new GlitchSource(n, endAt);
                    assertEquals(triples(1, s2, inc), triples(0, s1, inc), c);
                    assertEquals(s2.calls.toString(), s1.calls.toString(), c);
                    cases++;
                }
            }
        }

        assertEquals(315, cases);
    }

    /** Ordinary sources: the Iterator, Iterable and array forms give the windows they gave before (those of Seq). */
    @Test
    public void testF3_ordinarySources_unchanged() {
        assertEquals("(0,1)(1,2)(2,3)", pairs(0, Arrays.asList(range(4)).iterator(), 1));
        assertEquals("(0,1)(2,3)(4,5)", pairs(0, Arrays.asList(range(6)).iterator(), 2));
        assertEquals("(0,1)(3,4)", pairs(0, Arrays.asList(range(5)).iterator(), 3));
        assertEquals("(0,1)(3,null)", pairs(0, Arrays.asList(range(4)).iterator(), 3));
        assertEquals("(0,null)", pairs(0, Arrays.asList(range(1)).iterator(), 1));
        assertEquals("", pairs(0, Arrays.asList(range(0)).iterator(), 1));
        assertEquals("(0,1,2)(1,2,3)(2,3,4)", triples(0, Arrays.asList(range(5)).iterator(), 1));
        assertEquals("(0,1,2)(2,3,4)(4,5,null)", triples(0, Arrays.asList(range(6)).iterator(), 2));
        assertEquals("(0,1,2)(3,4,5)", triples(0, Arrays.asList(range(6)).iterator(), 3));
        assertEquals("(0,1,2)(5,6,null)", triples(0, Arrays.asList(range(7)).iterator(), 5));
        assertEquals("(0,1,null)", triples(0, Arrays.asList(range(2)).iterator(), 4));

        for (int n = 0; n <= 10; n++) {
            for (int inc = 1; inc <= 7; inc++) {
                final String c = "n=" + n + " inc=" + inc;
                final Integer[] a = range(n);
                final String seqPairs = pairs(1, Arrays.asList(a).iterator(), inc);
                final String seqTriples = triples(1, Arrays.asList(a).iterator(), inc);
                assertEquals(seqPairs, pairs(0, Arrays.asList(a).iterator(), inc), c);
                assertEquals(seqTriples, triples(0, Arrays.asList(a).iterator(), inc), c);

                final StringBuilder sb = new StringBuilder();
                N.forEachPair(a, inc, (x, y) -> sb.append('(').append(x).append(',').append(y).append(')'));
                assertEquals(seqPairs, sb.toString(), c);
                sb.setLength(0);
                N.forEachPair(Arrays.asList(a), inc, (x, y) -> sb.append('(').append(x).append(',').append(y).append(')'));
                assertEquals(seqPairs, sb.toString(), c);
                sb.setLength(0);
                N.forEachTriple(a, inc, (x, y, z) -> sb.append('(').append(x).append(',').append(y).append(',').append(z).append(')'));
                assertEquals(seqTriples, sb.toString(), c);
                sb.setLength(0);
                N.forEachTriple(Arrays.asList(a), inc, (x, y, z) -> sb.append('(').append(x).append(',').append(y).append(',').append(z).append(')'));
                assertEquals(seqTriples, sb.toString(), c);
                sb.setLength(0);
                Stream.of(a).forEachPair(inc, (x, y) -> sb.append('(').append(x).append(',').append(y).append(')'));
                assertEquals(seqPairs, sb.toString(), c);
            }
        }

        N.forEachPair((Iterator<Integer>) null, 1, (x, y) -> {
            throw new AssertionError();
        });
        assertThrows(IllegalArgumentException.class, () -> N.forEachPair(Arrays.asList(1).iterator(), 0, (x, y) -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> N.forEachTriple(Arrays.asList(1).iterator(), 1, null));
    }
}
