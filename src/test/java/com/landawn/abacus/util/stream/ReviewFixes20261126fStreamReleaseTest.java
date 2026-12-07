package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Review 2026-11-26 nits I4g (AbstractStream reversed/rotated/cycled iterators release the source and the loaded array)
 * and I4d (ArrayIntStream/ArrayLongStream.distinct() release the seen set on exhaustion): results are unchanged, and
 * (slow-test) the memory is released.
 */
public class ReviewFixes20261126fStreamReleaseTest extends TestBase {

    private static List<String> source(final int size, final boolean withNull) {
        final List<String> l = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            l.add(withNull && i == 1 ? null : String.valueOf((char) ('a' + i)));
        }

        return l;
    }

    // An iterator source makes the stream an IteratorStream, so the AbstractStream implementations are used.
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Stream<String> iterStream(final List<String> l) {
        return Stream.of((Iterator) l.iterator());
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

    private static List<String> drain(final Iterator<String> it) {
        final List<String> r = new ArrayList<>();

        while (it.hasNext()) {
            r.add(it.next());
        }

        return r;
    }

    private static void assertExhausted(final Iterator<?> it) {
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertFalse(it.hasNext());
    }

    @Test
    public void testReversedResultsUnchanged() {
        for (int size = 0; size <= 4; size++) {
            for (final boolean withNull : new boolean[] { false, true }) {
                final List<String> l = source(size, withNull);
                final List<String> expected = new ArrayList<>(l);
                Collections.reverse(expected);

                final ObjIteratorEx<String> it = iterStream(l).reversed().iteratorEx();
                assertEquals(expected, drain(it));
                assertExhausted(it);
                assertEquals(0, it.count());
                assertEquals(0, it.toArray().length);

                assertEquals(expected, iterStream(l).reversed().toList());
                assertEquals(size, iterStream(l).reversed().count());
                assertEquals(expected.subList(Math.min(1, size), size), iterStream(l).reversed().skip(1).toList());

                // count / advance / toArray(A[]) on a partially consumed iterator.
                final ObjIteratorEx<String> it2 = iterStream(l).reversed().iteratorEx();
                if (size > 0) {
                    assertEquals(expected.get(0), it2.next());
                }
                assertEquals(Math.max(0, size - 1), it2.count());
                assertExhausted(it2);

                final ObjIteratorEx<String> it3 = iterStream(l).reversed().iteratorEx();
                it3.advance(2);
                final String[] dest = new String[6];
                Arrays.fill(dest, "x");
                final String[] r = it3.toArray(dest);
                assertSame(dest, r);
                final List<String> rest = expected.subList(Math.min(2, size), size);
                for (int i = 0; i < rest.size(); i++) {
                    assertEquals(rest.get(i), r[i]);
                }
                assertNull(r[rest.size()]);
                assertExhausted(it3);

                final ObjIteratorEx<String> it4 = iterStream(l).reversed().iteratorEx();
                it4.advance(9);
                assertExhausted(it4);
                assertArrayEquals(new String[0], it4.toArray(new String[0]));
            }
        }
    }

    @Test
    public void testRotatedResultsUnchanged() {
        for (int size = 0; size <= 4; size++) {
            for (int d = -5; d <= 5; d++) {
                final List<String> l = source(size, true);
                final List<String> expected = new ArrayList<>(l);
                Collections.rotate(expected, d);

                final ObjIteratorEx<String> it = iterStream(l).rotated(d).iteratorEx();
                assertEquals(expected, drain(it), "size=" + size + " d=" + d);
                assertExhausted(it);

                assertEquals(expected, iterStream(l).rotated(d).toList());
                assertEquals(size, iterStream(l).rotated(d).count());
                assertArrayEquals(expected.toArray(new String[0]), iterStream(l).rotated(d).toArray(String[]::new));

                final ObjIteratorEx<String> it2 = iterStream(l).rotated(d).iteratorEx();
                it2.advance(1);
                assertEquals(expected.subList(Math.min(1, size), size), Arrays.asList(it2.toArray(new String[0])));
                assertExhausted(it2);

                final ObjIteratorEx<String> it3 = iterStream(l).rotated(d).iteratorEx();
                if (size > 0) {
                    assertEquals(expected.get(0), it3.next());
                }
                assertEquals(Math.max(0, size - 1), it3.count());
                assertExhausted(it3);
            }
        }
    }

    @Test
    public void testCycledResultsUnchanged() {
        assertEquals(Arrays.asList("a", null, "c", "a", null, "c", "a"), iterStream(source(3, true)).cycled().limit(7).toList());
        assertEquals(0, iterStream(source(0, false)).cycled().count());
        assertExhausted(iterStream(source(0, false)).cycled().iteratorEx());

        for (int size = 0; size <= 3; size++) {
            for (final long rounds : new long[] { 0, 1, 2, 3, 5 }) {
                final List<String> l = source(size, true);
                final List<String> expected = new ArrayList<>();

                for (int r = 0; r < rounds; r++) {
                    expected.addAll(l);
                }

                final ObjIteratorEx<String> it = iterStream(l).cycled(rounds).iteratorEx();
                assertEquals(expected, drain(it), "size=" + size + " rounds=" + rounds);
                assertExhausted(it);

                // next() alone, without hasNext() between the calls.
                final ObjIteratorEx<String> it2 = iterStream(l).cycled(rounds).iteratorEx();
                final List<String> viaNext = new ArrayList<>();
                for (int i = 0; i < expected.size(); i++) {
                    viaNext.add(it2.next());
                }
                assertEquals(expected, viaNext);
                assertThrows(NoSuchElementException.class, it2::next);
                assertFalse(it2.hasNext());

                assertEquals(expected.size(), iterStream(l).cycled(rounds).count());
                assertEquals(expected.subList(Math.min(2, expected.size()), expected.size()), iterStream(l).cycled(rounds).skip(2).toList());
            }
        }
    }

    @Test
    public void testLazyLoadResultsUnchanged() {
        final Comparator<String> cmp = Comparator.nullsFirst(Comparator.naturalOrder());
        final List<String> l = Arrays.asList("c", null, "a", "b");
        assertEquals(Arrays.asList(null, "a", "b", "c"), iterStream(l).sorted(cmp).toList());
        assertEquals(Arrays.asList("c", "b", "a", null), iterStream(l).reverseSorted(cmp).toList());
        assertEquals(4, iterStream(l).shuffled(new java.util.Random(7)).count());
    }

    @Test
    public void testUpstreamFailureUnchanged() {
        final List<String> l = source(4, false);

        // reversed/rotated: the load fails, and a retry reports the closed upstream, as before.
        for (final Function<Stream<String>, Stream<String>> op : List.<Function<Stream<String>, Stream<String>>> of(Stream::reversed, s -> s.rotated(1))) {
            final ObjIteratorEx<String> it = op.apply(Stream.of(failingAt(l, 2))).iteratorEx();
            assertEquals("boom", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
            // deep review 2026-11-30 (round 11, E4): the message was "This stream is already terminated."
            assertEquals("This stream is already closed.", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
            // deep review 2026-11-30 (round 11, E4): the message was "This stream is already terminated."
            assertEquals("This stream is already closed.", assertThrows(IllegalStateException.class, it::next).getMessage());
        }

        // cycled(3): the failure surfaces on that element; iteration goes on with the rest.
        final ObjIteratorEx<String> it = Stream.of(failingAt(source(3, false), 1)).cycled(3).iteratorEx();
        assertEquals("a", it.next());
        assertThrows(IllegalStateException.class, it::next);
        assertEquals(Arrays.asList("c", "a", "c", "a", "c"), drain(it));
        assertExhausted(it);
    }

    @Test
    public void testIntLongDistinctResultsUnchanged() {
        final int[][] inputs = { {}, { 5 }, { 3, 3 }, { 1, 2, 2, 3 }, { 4, 1, 4, 1, 9 }, { 2, 2, 2 }, { 7, 1, 7 } };

        for (final int[] a : inputs) {
            final int[] expected = Arrays.stream(a).distinct().toArray();
            final long[] la = Arrays.stream(a).asLongStream().toArray();
            final long[] lexpected = Arrays.stream(expected).asLongStream().toArray();

            final IntIteratorEx it = IntStream.of(a).distinct().iteratorEx();
            final int[] got = new int[expected.length];
            for (int i = 0; i < expected.length; i++) {
                assertTrue(it.hasNext());
                got[i] = it.nextInt();
            }
            assertArrayEquals(expected, got);
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextInt);
            assertEquals(0, it.count());

            final LongIteratorEx lit = LongStream.of(la).distinct().iteratorEx();
            final long[] lgot = new long[lexpected.length];
            for (int i = 0; i < lexpected.length; i++) {
                lgot[i] = lit.nextLong(); // nextLong() without hasNext()
            }
            assertArrayEquals(lexpected, lgot);
            assertFalse(lit.hasNext());
            assertThrows(NoSuchElementException.class, lit::nextLong);

            assertArrayEquals(expected, IntStream.of(a).distinct().toArray());
            assertArrayEquals(lexpected, LongStream.of(la).distinct().toArray());
            assertEquals(expected.length, IntStream.of(a).distinct().count());
            assertEquals(lexpected.length, LongStream.of(la).distinct().skip(1).count() + Math.min(1, lexpected.length));
        }
    }

    @Test
    public void testIntLongDistinctClosedFlagUnchanged() {
        final IntStream s = IntStream.of(4, 1, 4, 1, 9).distinct();
        final IntIteratorEx it = s.iteratorEx();
        assertEquals(4, it.nextInt());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextInt);

        final LongStream ls = LongStream.of(4, 1, 4, 1, 9).distinct();
        final LongIteratorEx lit = ls.iteratorEx();
        assertTrue(lit.hasNext());
        ls.close();
        assertFalse(lit.hasNext());
        assertThrows(NoSuchElementException.class, lit::nextLong);
    }

    // ---- memory release (slow-test) ----

    private static boolean collected(final WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 20 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        return ref.get() == null;
    }

    private static Object held;

    private static Iterator<Object> exhaustedIterator(final Function<Stream<Object>, Stream<Object>> op, final int pulls, final WeakReference<?>[] refs) {
        final List<Object> l = new ArrayList<>();
        final Object element = new Object();
        l.add(element);
        l.add(new Object());
        l.add(new Object());
        final Stream<Object> src = Stream.of(l.iterator());
        refs[0] = new WeakReference<>(element);
        refs[1] = new WeakReference<>(src);
        final Iterator<Object> it = op.apply(src).iterator();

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

    private static void assertReleased(final String name, final Function<Stream<Object>, Stream<Object>> op, final int pulls, final boolean elementKept)
            throws InterruptedException {
        final WeakReference<?>[] refs = new WeakReference[2];
        final Iterator<Object> it = exhaustedIterator(op, pulls, refs);
        held = it; // the iterator stays reachable

        assertEquals(!elementKept, collected(refs[0]), name + ": element");
        assertTrue(collected(refs[1]), name + ": source stream");
        held = null;
    }

    @Test
    @Tag("slow-test")
    public void testExhaustedIteratorsReleaseSourceAndArray() throws InterruptedException {
        assertReleased("reversed", Stream::reversed, -1, false);
        assertReleased("rotated", s -> s.rotated(1), -1, false);
        assertReleased("cycled(3)", s -> s.cycled(3), -1, false);
        assertReleased("sorted", s -> s.sorted((a, b) -> 0), -1, false);
        assertReleased("shuffled", Stream::shuffled, -1, false);
        // Infinite cycle: the cached round must stay, but the source is released once the first round is cached.
        assertReleased("cycled()", Stream::cycled, 4, true);
    }

    private static Object findField(final Object root, final String name) throws IllegalAccessException {
        final ArrayDeque<Object> queue = new ArrayDeque<>();
        final Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        queue.add(root);

        while (!queue.isEmpty()) {
            final Object o = queue.poll();

            if (!visited.add(o) || o.getClass().isArray() || o.getClass().getName().startsWith("java.")) {
                continue;
            }

            for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (final Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                        continue;
                    }

                    f.setAccessible(true);
                    final Object v = f.get(o);

                    if (v != null) {
                        if (f.getName().equals(name)) {
                            return v;
                        }

                        queue.add(v);
                    }
                }
            }
        }

        throw new AssertionError("no field " + name);
    }

    @Test
    @Tag("slow-test")
    public void testIntLongDistinctReleaseSeenOnExhaustion() throws Exception {
        final IntIteratorEx it = IntStream.of(1, 2, 2, 3).distinct().iteratorEx();
        assertTrue(it.hasNext());
        final WeakReference<Object> seen = new WeakReference<>(findField(it, "seen"));

        while (it.hasNext()) {
            it.nextInt();
        }

        held = it;
        assertTrue(collected(seen), "IntStream.distinct seen");

        final LongIteratorEx lit = LongStream.of(1, 2, 2, 3).distinct().iteratorEx();
        assertTrue(lit.hasNext());
        final WeakReference<Object> lseen = new WeakReference<>(findField(lit, "seen"));

        while (lit.hasNext()) {
            lit.nextLong();
        }

        held = lit;
        assertTrue(collected(lseen), "LongStream.distinct seen");
        held = null;
    }
}
