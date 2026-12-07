package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BiIterator;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.TriIterator;
import com.landawn.abacus.util.Triple;

// Review 2026-11-26 nits I4g / I5e: window `next` release, flatten exact-size toList, ObjIteratorEx ObjListIterator
// count delegation, BiIterator.skip bulk terminals and TriIterator EMPTY short-circuits. Results must be unchanged.
public class ReviewFixes20261126fStreamPerfTest extends TestBase {

    // ---------------------------------------------------------------- window (custom splitter)

    @Test
    public void testWindowCustomSplitterResultsUnchanged() {
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5));

        assertEquals(expected, Stream.of(1, 2, 3, 4, 5).window((f, c, n, cnt) -> cnt < 2).toList());
        assertEquals(expected, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).window((f, c, n, cnt) -> cnt < 2).toList());
        // the timed overload on a non-array source (buffered path)
        assertEquals(expected, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).window((f, c, cnt) -> 60_000L, (f, c, n, cnt) -> cnt < 2).toList());
        // and on an array source (delegates to the plain splitter overload)
        assertEquals(expected, Stream.of(1, 2, 3, 4, 5).window((f, c, cnt) -> 60_000L, (f, c, n, cnt) -> cnt < 2).toList());

        // one element, empty, nulls
        assertEquals(Arrays.asList(Arrays.asList(7)), Stream.of(7).window((f, c, n, cnt) -> true).toList());
        assertEquals(new ArrayList<>(), Stream.<Integer> empty().window((f, c, n, cnt) -> true).toList());
        assertEquals(Arrays.asList(Arrays.asList(null, null), Arrays.asList((Object) null)),
                Stream.of(null, null, null).window((f, c, n, cnt) -> cnt < 2).toList());

        // a start time in the future rejects every element: no window
        assertEquals(new ArrayList<>(), Stream.of(1, 2, 3).window((f, c, n, cnt) -> true, () -> Long.MAX_VALUE, ArrayList::new).toList());
        assertEquals(new ArrayList<>(),
                Stream.of(Arrays.asList(1, 2, 3).iterator())
                        .window((f, c, cnt) -> 60_000L, (f, c, n, cnt) -> true, () -> Long.MAX_VALUE, java.util.stream.Collectors.toList())
                        .toList());

        // hasNext() repeated and next() after exhaustion
        final Iterator<List<Integer>> it = Stream.of(1, 2, 3).window((f, c, n, cnt) -> cnt < 2).iterator();
        assertTrue(it.hasNext());
        assertTrue(it.hasNext());
        assertEquals(Arrays.asList(1, 2), it.next());
        assertEquals(Arrays.asList(3), it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    /** A source that creates a fresh element on each next() and remembers only a weak reference to the last one. */
    private static final class FreshSource extends ObjIterator<Object> {
        private int remaining;
        WeakReference<Object> last;

        FreshSource(final int n) {
            remaining = n;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public Object next() {
            if (remaining <= 0) {
                throw new NoSuchElementException();
            }

            remaining--;
            final Object e = new byte[1024];
            last = new WeakReference<>(e);
            return e;
        }
    }

    private static boolean collected(final WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 50 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        return ref.get() == null;
    }

    @Tag("slow-test")
    @Test
    public void testWindowRejectedElementReleased() throws Exception {
        final FreshSource src = new FreshSource(3);
        final Stream<List<Object>> s = Stream.of(src).window((f, c, n, cnt) -> true, () -> Long.MAX_VALUE, ArrayList::new);
        final Iterator<List<Object>> it = s.iterator();

        assertFalse(it.hasNext());
        assertTrue(collected(src.last), "the last rejected element must not stay reachable from the window iterator");
        assertFalse(it.hasNext());
        s.close();
    }

    @Tag("slow-test")
    @Test
    public void testTimedWindowRejectedElementReleased() throws Exception {
        final FreshSource src = new FreshSource(3);
        final Stream<List<Object>> s = Stream.of(src)
                .window((f, c, cnt) -> 60_000L, (f, c, n, cnt) -> true, () -> Long.MAX_VALUE, java.util.stream.Collectors.toList());
        final Iterator<List<Object>> it = s.iterator();

        assertFalse(it.hasNext());
        assertTrue(collected(src.last), "the last rejected element must not stay reachable from the window iterator");
        s.close();
    }

    // ---------------------------------------------------------------- flatten

    private static Integer[][] grid(final int... rowLens) {
        final Integer[][] a = new Integer[rowLens.length][];
        int v = 0;

        for (int i = 0; i < rowLens.length; i++) {
            if (rowLens[i] < 0) {
                a[i] = null;
            } else {
                a[i] = new Integer[rowLens[i]];

                for (int j = 0; j < rowLens[i]; j++) {
                    a[i][j] = (v % 7 == 3) ? null : v; // some null elements too
                    v++;
                }
            }
        }

        return a;
    }

    private static List<Integer> expectedVertical(final Integer[][] a) {
        int maxLen = 0;

        for (final Integer[] r : a) {
            maxLen = Math.max(maxLen, r == null ? 0 : r.length);
        }

        final List<Integer> ret = new ArrayList<>();

        for (int c = 0; c < maxLen; c++) {
            for (final Integer[] r : a) {
                if (r != null && c < r.length) {
                    ret.add(r[c]);
                }
            }
        }

        return ret;
    }

    private static List<Integer> expectedPadded(final Integer[][] a, final Integer pad, final boolean vertically) {
        int maxLen = 0;

        for (final Integer[] r : a) {
            maxLen = Math.max(maxLen, r == null ? 0 : r.length);
        }

        final List<Integer> ret = new ArrayList<>();

        if (vertically) {
            for (int c = 0; c < maxLen; c++) {
                for (final Integer[] r : a) {
                    ret.add(r != null && c < r.length ? r[c] : pad);
                }
            }
        } else {
            for (final Integer[] r : a) {
                for (int c = 0; c < maxLen; c++) {
                    ret.add(r != null && c < r.length ? r[c] : pad);
                }
            }
        }

        return ret;
    }

    private static final int[][] SHAPES = { { 3, 3, 3 }, { 1, 2, 3 }, { 3, -1, 0, 2 }, { 0, 5 }, { 5, 0 }, { 1, 1, 1, 1, 40 },
            { 40, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, { -1, -1, 2 }, { 2, -1 } };

    @Test
    public void testFlattenVerticalToListUnchanged() {
        for (final int[] shape : SHAPES) {
            final Integer[][] a = grid(shape);
            final List<Integer> expected = expectedVertical(a);

            assertEquals(expected, Stream.flatten(a, true).toList(), Arrays.toString(shape));
            assertArrayEquals(expected.toArray(), Stream.flatten(a, true).toArray(), Arrays.toString(shape));
            assertArrayEquals(expected.toArray(new Integer[0]), Stream.flatten(a, true).toArray(Integer[]::new), Arrays.toString(shape));

            for (int k = 0; k <= expected.size() + 1; k++) {
                // after next() calls
                final ObjIteratorEx<Integer> iter = Stream.flatten(a, true).iteratorEx();

                for (int i = 0; i < k && iter.hasNext(); i++) {
                    iter.next();
                }

                final List<Integer> rest = iter.toList();
                assertEquals(expected.subList(Math.min(k, expected.size()), expected.size()), rest, Arrays.toString(shape) + " k=" + k);
                assertEquals(ArrayList.class, rest.getClass());
                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(new ArrayList<>(), iter.toList());

                // after skip
                assertEquals(expected.subList(Math.min(k, expected.size()), expected.size()), Stream.flatten(a, true).skip(k).toList());
            }
        }
    }

    @Test
    public void testFlattenPaddedToListUnchanged() {
        for (final boolean vertically : new boolean[] { true, false }) {
            for (final Integer pad : new Integer[] { -9, null }) {
                for (final int[] shape : SHAPES) {
                    final Integer[][] a = grid(shape);
                    final String msg = Arrays.toString(shape) + " v=" + vertically + " pad=" + pad;
                    final List<Integer> expected = expectedPadded(a, pad, vertically);

                    if (a.length == 1 || expectedVertical(a).isEmpty()) {
                        continue; // handled by of(a[0]) / empty(), not the iterators changed here
                    }

                    assertEquals(expected, Stream.flatten(a, pad, vertically).toList(), msg);
                    assertArrayEquals(expected.toArray(), Stream.flatten(a, pad, vertically).toArray(), msg);
                    assertArrayEquals(expected.toArray(new Integer[0]), Stream.flatten(a, pad, vertically).toArray(Integer[]::new), msg);

                    for (int k = 0; k <= expected.size() + 1; k++) {
                        final List<Integer> tail = expected.subList(Math.min(k, expected.size()), expected.size());

                        // after next() calls (leaves colNum == cols at a row end for the horizontal walk)
                        final ObjIteratorEx<Integer> iter = Stream.flatten(a, pad, vertically).iteratorEx();

                        for (int i = 0; i < k && iter.hasNext(); i++) {
                            iter.next();
                        }

                        final List<Integer> rest = iter.toList();
                        assertEquals(tail, rest, msg + " k=" + k);
                        assertEquals(ArrayList.class, rest.getClass());
                        assertFalse(iter.hasNext());
                        assertEquals(0, iter.count());
                        assertEquals(new ArrayList<>(), iter.toList());
                        assertThrows(NoSuchElementException.class, iter::next);

                        // after advance()
                        final ObjIteratorEx<Integer> iter2 = Stream.flatten(a, pad, vertically).iteratorEx();
                        iter2.advance(k);
                        assertEquals(tail, iter2.toList(), msg + " advance k=" + k);
                        assertFalse(iter2.hasNext());

                        assertEquals(tail, Stream.flatten(a, pad, vertically).skip(k).toList(), msg + " skip k=" + k);

                        // mixed: toList after next() and advance()
                        if (k >= 1) {
                            final ObjIteratorEx<Integer> iter3 = Stream.flatten(a, pad, vertically).iteratorEx();
                            iter3.next();
                            iter3.advance(k - 1);
                            assertEquals(tail, iter3.toList(), msg + " mixed k=" + k);
                        }
                    }
                }
            }
        }
    }

    @Tag("slow-test")
    @Test
    public void testFlattenToListAllocation() {
        final int rows = 1000;
        final int cols = 1000;
        final Integer[][] a = new Integer[rows][cols];
        final Integer one = 1;

        for (final Integer[] r : a) {
            Arrays.fill(r, one);
        }

        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

        for (int warm = 0; warm < 5; warm++) {
            Stream.flatten(a, true).toList();
            Stream.flatten(a, one, false).toList();
        }

        final long b0 = mx.getCurrentThreadAllocatedBytes();
        final List<Integer> v = Stream.flatten(a, true).toList();
        final long b1 = mx.getCurrentThreadAllocatedBytes();
        final List<Integer> h = Stream.flatten(a, one, false).toList();
        final long b2 = mx.getCurrentThreadAllocatedBytes();

        assertEquals(rows * cols, v.size());
        assertEquals(rows * cols, h.size());

        // one exactly sized backing array (~4 MB with compressed oops), not the ~1.5x growth chain of a default ArrayList
        assertTrue(b1 - b0 < 6L * rows * cols, "vertical toList allocated " + (b1 - b0));
        assertTrue(b2 - b1 < 6L * rows * cols, "padded toList allocated " + (b2 - b1));
    }

    @Test
    public void testRepeatUnchanged() {
        assertEquals(Arrays.asList("x", "x", "x"), Stream.repeat("x", 3).toList());
        assertArrayEquals(new Object[] { null, null }, Stream.repeat(null, 2).toArray());
        assertEquals(0, Stream.repeat("x", 0).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.repeat("x", -1));
    }

    // ---------------------------------------------------------------- ObjIteratorEx.of / defer with an ObjListIterator

    /** An ObjListIterator over an array that records whether its own count() was used. */
    private static final class CountingListIterator extends ObjListIterator<String> {
        private final String[] a;
        private int cursor;
        int nextCalls;
        boolean countCalled;

        CountingListIterator(final String... a) {
            this.a = a;
        }

        @Override
        public boolean hasNext() {
            return cursor < a.length;
        }

        @Override
        public String next() {
            if (cursor >= a.length) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return a[cursor++];
        }

        @Override
        public boolean hasPrevious() {
            return cursor > 0;
        }

        @Override
        public String previous() {
            if (cursor <= 0) {
                throw new NoSuchElementException();
            }

            return a[--cursor];
        }

        @Override
        public int nextIndex() {
            return cursor;
        }

        @Override
        public int previousIndex() {
            return cursor - 1;
        }

        @Override
        public void set(final String e) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void add(final String e) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long count() {
            countCalled = true;
            final long ret = a.length - cursor;
            cursor = a.length;
            return ret;
        }
    }

    @Test
    public void testObjIteratorExOfObjListIteratorCount() {
        for (int k = 0; k <= 4; k++) {
            final ObjListIterator<String> src = ObjListIterator.of("a", null, "c", "d");
            final ObjIteratorEx<String> it = ObjIteratorEx.of(src);

            for (int i = 0; i < k && it.hasNext(); i++) {
                it.next();
            }

            assertEquals(4 - Math.min(k, 4), it.count());
            assertFalse(it.hasNext());
            assertFalse(src.hasNext());
            assertEquals(0, it.count());
        }

        assertEquals(0, ObjIteratorEx.of(ObjListIterator.empty()).count());
        assertEquals(3, ObjIteratorEx.of(ObjListIterator.of(Arrays.asList(1, 2, 3))).count());
        assertEquals(3, Stream.of(ObjListIterator.of("a", "b", "c")).count());

        final CountingListIterator counting = new CountingListIterator("a", "b", "c");
        final ObjIteratorEx<String> it = ObjIteratorEx.of(counting);
        assertEquals("a", it.next());
        assertEquals(2, it.count());
        assertTrue(counting.countCalled, "count() delegates to the ObjListIterator");
        assertEquals(1, counting.nextCalls);
        assertFalse(it.hasNext());
    }

    @Test
    public void testObjIteratorExDeferObjListIteratorCount() {
        assertEquals(4, ObjIteratorEx.defer(() -> ObjListIterator.of("a", null, "c", "d")).count());
        assertEquals(0, ObjIteratorEx.defer(ObjListIterator::empty).count());

        final CountingListIterator counting = new CountingListIterator("a", "b", "c");
        final ObjIteratorEx<String> it = ObjIteratorEx.defer(() -> counting);
        assertEquals("a", it.next());
        assertEquals(2, it.count());
        assertTrue(counting.countCalled, "count() delegates to the ObjListIterator");
        assertEquals(1, counting.nextCalls);
        assertFalse(it.hasNext());

        // supplier failures are unchanged
        final ObjIteratorEx<String> bad = ObjIteratorEx.defer(() -> null);
        assertThrows(IllegalStateException.class, bad::count);
        assertThrows(IllegalStateException.class, bad::count);
    }

    // ---------------------------------------------------------------- BiIterator.skip bulk terminals

    @Test
    @SuppressWarnings("deprecation")
    public void testBiIteratorSkipBulkTerminalsUnchanged() {
        final String[] x = { "a", "b", null, "d" };
        final Integer[] y = { 1, 2, 3, 4 };
        final List<Pair<String, Integer>> all = new ArrayList<>();

        for (int i = 0; i < x.length; i++) {
            all.add(Pair.of(x[i], y[i]));
        }

        for (int k = 0; k <= 6; k++) {
            final List<Pair<String, Integer>> tail = all.subList(Math.min(k, all.size()), all.size());

            assertEquals(tail.size(), BiIterator.zip(x, y).skip(k).count());
            assertEquals(tail, BiIterator.zip(x, y).skip(k).toList());
            assertArrayEquals(tail.toArray(), BiIterator.zip(x, y).skip(k).toArray());
            assertArrayEquals(tail.toArray(), BiIterator.zip(x, y).skip(k).toArray(new Pair[0]));
            assertEquals(tail, BiIterator.zip(Arrays.asList(x), Arrays.asList(y)).skip(k).toList());
            assertEquals(tail.size(), BiIterator.zip(Arrays.asList(x), Arrays.asList(y)).skip(k).count());

            // padded zip and skip-after-next
            final BiIterator<String, Integer> it = BiIterator.zip(x, y).skip(k);
            if (it.hasNext()) {
                assertEquals(tail.get(0), it.next());
                assertEquals(tail.subList(1, tail.size()), it.toList());
            } else {
                assertEquals(0, it.count());
            }
            assertFalse(it.hasNext());
            assertEquals(0, it.count());
            assertEquals(new ArrayList<>(), it.toList());

            // nested skip
            assertEquals(all.subList(Math.min(k + 1, all.size()), all.size()), BiIterator.zip(x, y).skip(1).skip(k).toList());
        }

        // laziness: skip consumes nothing until a terminal or traversal call
        final int[] pulled = { 0 };
        final BiIterator<Integer, Integer> gen = BiIterator.generate(0, 5, (i, p) -> {
            pulled[0]++;
            p.set(i, i * 10);
        });
        final BiIterator<Integer, Integer> skipped = gen.skip(2);
        assertEquals(0, pulled[0]);
        assertEquals(Arrays.asList(Pair.of(2, 20), Pair.of(3, 30), Pair.of(4, 40)), skipped.toList());

        assertEquals(0, BiIterator.<String, Integer> empty().skip(3).count());
        assertThrows(IllegalArgumentException.class, () -> BiIterator.zip(x, y).skip(-1));
    }

    // ---------------------------------------------------------------- TriIterator EMPTY short-circuits

    @Test
    public void testTriIteratorEmptyShortCircuits() {
        final TriIterator<String, Integer, Long> empty = TriIterator.empty();

        assertSame(empty, empty.skip(3));
        assertSame(empty, empty.limit(3));
        assertSame(empty, empty.filter((a, b, c) -> true));
        assertSame(empty, empty.skip(0));
        assertSame(empty, empty.limit(0));

        assertFalse(empty.skip(3).hasNext());
        assertEquals(0, empty.limit(3).count());
        assertEquals(new ArrayList<>(), empty.filter((a, b, c) -> true).toList());
        assertThrows(NoSuchElementException.class, () -> empty.skip(1).next());

        // argument checks still come first
        assertThrows(IllegalArgumentException.class, () -> empty.skip(-1));
        assertThrows(IllegalArgumentException.class, () -> empty.limit(-1));
        assertThrows(IllegalArgumentException.class, () -> empty.filter(null));

        // non-empty iterators are unchanged
        final String[] a = { "a", "b", "c" };
        final Integer[] b = { 1, 2, 3 };
        final Long[] c = { 1L, 2L, 3L };
        assertEquals(Arrays.asList(Triple.of("b", 2, 2L), Triple.of("c", 3, 3L)), TriIterator.zip(a, b, c).skip(1).toList());
        assertEquals(Arrays.asList(Triple.of("a", 1, 1L)), TriIterator.zip(a, b, c).limit(1).toList());
        assertEquals(Arrays.asList(Triple.of("c", 3, 3L)), TriIterator.zip(a, b, c).filter((x, y, z) -> y > 2).toList());
    }
}
