package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Review 2026-11-26 nit I4g: Seq reversed/rotated/lazyLoad (sorted, shuffled, ...)/cycled iterators release the source
 * and the loaded array. Results are unchanged, and (slow-test) the memory is released.
 */
public class ReviewFixes20261126fSeqReleaseTest extends TestBase {

    private static List<String> source(final int size, final boolean withNull) {
        final List<String> l = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            l.add(withNull && i == 1 ? null : String.valueOf((char) ('a' + i)));
        }

        return l;
    }

    private static Seq<String, RuntimeException> seq(final List<String> l) {
        return Seq.of(l.iterator());
    }

    private static Iterator<String> failingAt(final List<String> l, final int failAt) {
        return new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < l.size();
            }

            @Override
            public String next() {
                if (i == failAt) {
                    i++;
                    throw new IllegalStateException("boom");
                }

                return l.get(i++);
            }
        };
    }

    private static List<String> drain(final Throwables.Iterator<String, RuntimeException> it) {
        final List<String> r = new ArrayList<>();

        while (it.hasNext()) {
            r.add(it.next());
        }

        return r;
    }

    private static void assertExhausted(final Throwables.Iterator<String, RuntimeException> it) {
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertFalse(it.hasNext());
        assertEquals(0, it.count());
    }

    private static void check(final String name, final Function<Seq<String, RuntimeException>, Seq<String, RuntimeException>> op, final List<String> l,
            final List<String> expected) {
        final Throwables.Iterator<String, RuntimeException> it = op.apply(seq(l)).iteratorEx();
        assertEquals(expected, drain(it), name);
        assertExhausted(it);

        assertEquals(expected, op.apply(seq(l)).toList(), name);
        assertEquals(expected.size(), op.apply(seq(l)).count(), name);

        // count() before the first read (the upstream count shortcut of reversed/rotated) and after a partial read.
        assertEquals(expected.size(), op.apply(seq(l)).iteratorEx().count(), name);

        final Throwables.Iterator<String, RuntimeException> it2 = op.apply(seq(l)).iteratorEx();
        if (!expected.isEmpty()) {
            assertEquals(expected.get(0), it2.next());
        }
        assertEquals(Math.max(0, expected.size() - 1), it2.count(), name);
        assertExhausted(it2);

        for (int k = 0; k <= expected.size() + 1; k++) {
            final Throwables.Iterator<String, RuntimeException> it3 = op.apply(seq(l)).iteratorEx();
            it3.advance(k);
            assertEquals(expected.subList(Math.min(k, expected.size()), expected.size()), drain(it3), name + " advance " + k);
            assertExhausted(it3);
            assertEquals(expected.subList(Math.min(k, expected.size()), expected.size()), op.apply(seq(l)).skip(k).toList(), name + " skip " + k);
        }
    }

    @Test
    public void testReversedRotatedResultsUnchanged() {
        for (int size = 0; size <= 4; size++) {
            final List<String> l = source(size, true);
            final List<String> reversed = new ArrayList<>(l);
            Collections.reverse(reversed);
            check("reversed size=" + size, Seq::reversed, l, reversed);

            for (int d = -5; d <= 5; d++) {
                final List<String> rotated = new ArrayList<>(l);
                Collections.rotate(rotated, d);
                final int dd = d;
                check("rotated(" + d + ") size=" + size, s -> s.rotated(dd), l, rotated);
            }
        }
    }

    @Test
    public void testLazyLoadResultsUnchanged() {
        final Comparator<String> cmp = Comparator.nullsFirst(Comparator.naturalOrder());

        for (int size = 0; size <= 4; size++) {
            final List<String> l = source(size, true);
            final List<String> sorted = new ArrayList<>(l);
            sorted.sort(cmp);
            check("sorted size=" + size, s -> s.sorted(cmp), l, sorted);

            final List<String> reverseSorted = new ArrayList<>(sorted);
            Collections.reverse(reverseSorted);
            check("reverseSorted size=" + size, s -> s.reverseSorted(cmp), l, reverseSorted);

            assertEquals(size, seq(l).shuffled(new Random(7)).count());
            assertEquals(new ArrayList<>(l).stream().sorted(cmp).toList(), seq(l).shuffled(new Random(7)).sorted(cmp).toList());
        }
    }

    @Test
    public void testCycledResultsUnchanged() {
        assertEquals(Arrays.asList("a", null, "c", "a", null, "c", "a"), seq(source(3, true)).cycled().limit(7).toList());
        assertEquals(0, seq(source(0, false)).cycled().count());

        for (int size = 0; size <= 3; size++) {
            for (final long rounds : new long[] { 0, 1, 2, 3, 5 }) {
                final List<String> l = source(size, true);
                final List<String> expected = new ArrayList<>();

                for (int r = 0; r < rounds; r++) {
                    expected.addAll(l);
                }

                check("cycled(" + rounds + ") size=" + size, s -> s.cycled(rounds), l, expected);

                // next() alone, without hasNext() between the calls.
                final Throwables.Iterator<String, RuntimeException> it = seq(l).cycled(rounds).iteratorEx();
                final List<String> viaNext = new ArrayList<>();
                for (int i = 0; i < expected.size(); i++) {
                    viaNext.add(it.next());
                }
                assertEquals(expected, viaNext);
                assertThrows(NoSuchElementException.class, it::next);
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    public void testUpstreamFailureUnchanged() {
        final List<String> l = source(4, false);

        for (final Function<Seq<String, RuntimeException>, Seq<String, RuntimeException>> op : List
                .<Function<Seq<String, RuntimeException>, Seq<String, RuntimeException>>> of(Seq::reversed, s -> s.rotated(1),
                        s -> s.sorted(Comparator.naturalOrder()))) {
            final Throwables.Iterator<String, RuntimeException> it = op.apply(Seq.of(failingAt(l, 2))).iteratorEx();
            assertEquals("boom", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
            // The retry reaches the closed upstream, as before.
            assertThrows(IllegalStateException.class, it::hasNext);

            final Throwables.Iterator<String, RuntimeException> it2 = op.apply(Seq.of(failingAt(l, 2))).iteratorEx();
            assertEquals("boom", assertThrows(IllegalStateException.class, it2::count).getMessage());
        }

        final Throwables.Iterator<String, RuntimeException> it = Seq.<String, RuntimeException> of(failingAt(source(3, false), 1)).cycled(3).iteratorEx();
        assertEquals("a", it.next());
        assertThrows(IllegalStateException.class, it::next);
        assertEquals(Arrays.asList("c", "a", "c", "a", "c"), drain(it));
        assertExhausted(it);
    }

    // ---- memory release (slow-test) ----

    private static Object held;

    private static boolean collected(final WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 20 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        return ref.get() == null;
    }

    private static Throwables.Iterator<Object, RuntimeException> exhaustedIterator(
            final Function<Seq<Object, RuntimeException>, Seq<Object, RuntimeException>> op, final int pulls, final WeakReference<?>[] refs) {
        final List<Object> l = new ArrayList<>();
        final Object element = new Object();
        l.add(element);
        l.add(new Object());
        l.add(new Object());
        final Seq<Object, RuntimeException> src = Seq.of(l.iterator());
        refs[0] = new WeakReference<>(element);
        refs[1] = new WeakReference<>(src);
        final Throwables.Iterator<Object, RuntimeException> it = op.apply(src).iteratorEx();

        if (pulls < 0) {
            while (it.hasNext()) {
                it.next();
            }
        } else {
            for (int i = 0; i < pulls; i++) {
                it.next();
            }
        }

        return it;
    }

    private static void assertReleased(final String name, final Function<Seq<Object, RuntimeException>, Seq<Object, RuntimeException>> op, final int pulls,
            final boolean elementKept) throws InterruptedException {
        final WeakReference<?>[] refs = new WeakReference[2];
        held = exhaustedIterator(op, pulls, refs); // the iterator stays reachable

        assertEquals(!elementKept, collected(refs[0]), name + ": element");
        assertTrue(collected(refs[1]), name + ": source seq");
        held = null;
    }

    @Test
    @Tag("slow-test")
    public void testExhaustedIteratorsReleaseSourceAndArray() throws InterruptedException {
        assertReleased("reversed", Seq::reversed, -1, false);
        assertReleased("rotated", s -> s.rotated(1), -1, false);
        assertReleased("sorted", s -> s.sorted((a, b) -> 0), -1, false);
        assertReleased("shuffled", s -> s.shuffled(new Random(1)), -1, false);
        assertReleased("cycled(3)", s -> s.cycled(3), -1, false);
        // Infinite cycle: the cached round must stay, but the source is released once the first round is cached.
        assertReleased("cycled()", Seq::cycled, 4, true);
    }
}
