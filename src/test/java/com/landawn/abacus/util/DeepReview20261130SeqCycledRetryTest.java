package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * Deep review 2026-11-30, round 8, item Q-3: {@code Seq.cycled(rounds)} keeps the first-round elements that a failed
 * bulk drain ({@code count()}, {@code toArray()}, {@code toList()}) had read but not handed out, as
 * {@code Stream.cycled(rounds)} since G13: a retry or a continued iteration delivers what element-by-element traversal
 * would have delivered. {@code Seq.cycled()} (no rounds) has no bulk drain; its skip after a failure is pinned too.
 */
public class DeepReview20261130SeqCycledRetryTest extends TestBase {

    /** 1..n; hasNext() throws once for each listed position, when the next element would be that one. */
    private static Iterator<Integer> failingHasNextAt(final int n, final int... failAt) {
        return new Iterator<>() {
            private int next = 1;
            private final boolean[] failed = new boolean[failAt.length];

            @Override
            public boolean hasNext() {
                for (int i = 0; i < failAt.length; i++) {
                    if (next == failAt[i] && !failed[i]) {
                        failed[i] = true;
                        throw new IllegalStateException("source failed before " + failAt[i]);
                    }
                }

                return next <= n;
            }

            @Override
            public Integer next() {
                return next++;
            }
        };
    }

    /** 1..n; next() throws once, without consuming the element, when it would return failAt. */
    private static Iterator<Integer> failingNextAt(final int n, final int failAt) {
        return new Iterator<>() {
            private int next = 1;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return next <= n;
            }

            @Override
            public Integer next() {
                if (next == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failed at " + failAt);
                }

                return next++;
            }
        };
    }

    private static List<Integer> rounds(final int n, final int rounds) {
        final List<Integer> ret = new ArrayList<>();

        for (int r = 0; r < rounds; r++) {
            for (int i = 1; i <= n; i++) {
                ret.add(i);
            }
        }

        return ret;
    }

    private static List<Integer> walk(final Throwables.Iterator<Integer, RuntimeException> iter) {
        final List<Integer> ret = new ArrayList<>();

        while (iter.hasNext()) {
            ret.add(iter.next());
        }

        return ret;
    }

    private enum Drain {
        COUNT, TO_ARRAY, TO_ARRAY_TARGET, TO_LIST
    }

    private enum Retry {
        TO_LIST, WALK, COUNT, TO_ARRAY
    }

    private static void drain(final Throwables.Iterator<Integer, RuntimeException> iter, final Drain drain) {
        switch (drain) {
            case COUNT:
                iter.count();
                break;
            case TO_ARRAY:
                iter.toArray();
                break;
            case TO_ARRAY_TARGET:
                iter.toArray(new Integer[0]);
                break;
            default:
                iter.toList();
        }
    }

    private static List<Integer> retry(final Throwables.Iterator<Integer, RuntimeException> iter, final Retry retry, final List<Integer> expected,
            final String label) {
        switch (retry) {
            case TO_LIST:
                return iter.toList();
            case WALK:
                return walk(iter);
            case COUNT:
                // count() returns no elements: compare the number, then report the expected list.
                assertEquals(expected.size(), iter.count(), label);
                return expected;
            default:
                return new ArrayList<>(Arrays.asList(iter.toArray(new Integer[0])));
        }
    }

    // Was: every failed drain followed by a retry gave [4, 5, 1, 2, 3, 4, 5] - the elements the drain had read before the
    // failure (and not handed out) were missing from round one, whatever had been emitted before.
    @Test
    public void testRetryAfterAFailedDrainDeliversTheRestOfTheFirstRound() {
        for (int emitted = 0; emitted <= 3; emitted++) {
            for (final Drain drain : Drain.values()) {
                for (final Retry retry : Retry.values()) {
                    final String label = "emitted=" + emitted + " drain=" + drain + " retry=" + retry;
                    final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(failingHasNextAt(5, 4))
                            .cycled(2)
                            .iteratorEx();

                    for (int i = 1; i <= emitted; i++) {
                        assertEquals(i, iter.next(), label);
                    }

                    final IllegalStateException e = assertThrows(IllegalStateException.class, () -> drain(iter, drain), label);
                    assertEquals("source failed before 4", e.getMessage(), label);

                    final List<Integer> expected = rounds(5, 2).subList(emitted, 10);
                    assertEquals(expected, retry(iter, retry, expected, label), label);
                }
            }
        }
    }

    @Test
    public void testTheRound5ProbeScenario() {
        // $SC/rv5/q1/probe/Q1Extra.java: cycled(2) over 1..5, the source fails once before 4 during count(), then toList().
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(failingHasNextAt(5, 4)).cycled(2).iteratorEx();
        assertEquals(1, iter.next());
        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(Arrays.asList(2, 3, 4, 5, 1, 2, 3, 4, 5), iter.toList()); // was [4, 5, 1, 2, 3, 4, 5]

        // Stream gives the same since G13.
        final Iterator<Integer> streamIter = Stream.of(failingHasNextAt(5, 4)).cycled(2).skip(0).iterator();
        assertEquals(1, streamIter.next());
        assertThrows(IllegalStateException.class, () -> ((ObjIterator<Integer>) streamIter).count());
        final List<Integer> rest = new ArrayList<>();
        streamIter.forEachRemaining(rest::add);
        assertEquals(Arrays.asList(2, 3, 4, 5, 1, 2, 3, 4, 5), rest);
    }

    @Test
    public void testMoreRoundsAndAFailingNext() {
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(failingHasNextAt(5, 4)).cycled(3).iteratorEx();
        assertEquals(1, iter.next());
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(rounds(5, 3).subList(1, 15), iter.toList()); // was [4, 5, 1, 2, 3, 4, 5, 1, 2, 3, 4, 5]

        // A next() that fails without consuming its element: the element is read by the retry.
        final Throwables.Iterator<Integer, RuntimeException> iter2 = Seq.<Integer, RuntimeException> of(failingNextAt(5, 4)).cycled(2).iteratorEx();
        assertEquals(1, iter2.next());
        assertThrows(IllegalStateException.class, iter2::count);
        assertEquals(9, iter2.count()); // was 7
    }

    @Test
    public void testTwoFailuresAndElementsTakenBetweenThem() {
        // Fails before 3, then before 5: the elements put back after the first failure are read again by the second
        // drain and put back again.
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(failingHasNextAt(6, 3, 5)).cycled(2).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toList);
        assertEquals(1, iter.next());
        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2, iter.next());
        assertEquals(3, iter.next());
        assertArrayEquals(new Object[] { 4, 5, 6, 1, 2, 3, 4, 5, 6 }, iter.toArray());
        assertEquals(0, iter.count());
    }

    // Seq.cycled() has no bulk drain: its advance(n) walks the first round, and an element it has read counts as skipped
    // (it is cached for the later rounds), so a retry after a failed skip continues behind it - as element-by-element
    // traversal and Stream.cycled(). Pinned here: it needed no change.
    @Test
    public void testCycledWithoutRoundsAfterAFailedSkip() {
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(failingHasNextAt(5, 4)).cycled().iteratorEx();
        assertEquals(1, iter.next());
        assertThrows(IllegalStateException.class, () -> iter.advance(5));

        final List<Integer> next8 = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            next8.add(iter.next());
        }

        assertEquals(Arrays.asList(4, 5, 1, 2, 3, 4, 5, 1), next8);

        final ObjIteratorEx<Integer> streamIter = (ObjIteratorEx<Integer>) Stream.of(failingHasNextAt(5, 4)).cycled().iterator();
        assertEquals(1, streamIter.next());
        assertThrows(IllegalStateException.class, () -> streamIter.advance(5));

        final List<Integer> streamNext8 = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            streamNext8.add(streamIter.next());
        }

        assertEquals(next8, streamNext8);

        // cycled(rounds): the same for a skip inside the first round.
        final Throwables.Iterator<Integer, RuntimeException> iter2 = Seq.<Integer, RuntimeException> of(failingHasNextAt(5, 4)).cycled(2).iteratorEx();
        assertEquals(1, iter2.next());
        assertThrows(IllegalStateException.class, () -> iter2.advance(5));
        assertEquals(Arrays.asList(4, 5, 1, 2, 3, 4, 5), walk(iter2));
    }
}
