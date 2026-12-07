package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntList;

/**
 * Deep review 2026-11-30, group G23 (ArrayIntStream): the array-specific {@code boxed()} (presized bulk operations) and the
 * bulk terminals of the {@code filter} / {@code takeWhile} stage iterators (sibling hint S11), and the bulk advance of the
 * {@code dropWhile} stage iterator (sibling hint S17).
 */
public class DeepReview20261130G23Test extends TestBase {

    private static List<Integer> boxedList(final int[] a, final int fromIndex, final int toIndex) {
        final List<Integer> expected = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            expected.add(a[i]);
        }

        return expected;
    }

    @SuppressWarnings("unchecked")
    private static ObjIteratorEx<Integer> boxedIterator(final int[] a, final int fromIndex, final int toIndex) {
        return (ObjIteratorEx<Integer>) new ArrayIntStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    @Test
    public void testBoxed_terminalOperationsMatchTheArrayRange() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final int[] a = new int[rnd.nextInt(40)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(2000) - 1000;
            }

            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));
            final List<Integer> expected = boxedList(a, from, to);

            assertEquals(expected, new ArrayIntStream(a, from, to).boxed().toList());
            assertArrayEquals(expected.toArray(), new ArrayIntStream(a, from, to).boxed().toArray());
            assertArrayEquals(expected.toArray(new Integer[0]), new ArrayIntStream(a, from, to).boxed().toArray(Integer[]::new));
            assertEquals(expected.size(), new ArrayIntStream(a, from, to).boxed().count());

            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(6);
            final List<Integer> window = expected.subList(Math.min(skip, expected.size()), Math.min(skip + limit, expected.size()));

            assertEquals(window, new ArrayIntStream(a, from, to).boxed().skip(skip).limit(limit).toList());
            assertEquals(Math.max(0, expected.size() - skip), new ArrayIntStream(a, from, to).boxed().skip(skip).count());
            assertEquals(expected.stream().mapToLong(Integer::longValue).sum(), new ArrayIntStream(a, from, to).boxed().mapToLong(Integer::longValue).sum());
        }
    }

    @Test
    public void testBoxed_emptyStream() {
        assertTrue(IntStream.of(new int[0]).boxed().toList().isEmpty());
        assertEquals(0, IntStream.of(new int[] { 1, 2, 3 }, 2, 2).boxed().toArray().length);
        assertEquals(0, IntStream.empty().boxed().count());
        assertFalse(IntStream.of(new int[0]).boxed().first().isPresent());
    }

    @Test
    public void testBoxed_iteratorStepByStep() {
        final ObjIteratorEx<Integer> iter = boxedIterator(new int[] { 9, 1, 2, 3, 9 }, 1, 4);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(1, iter.next());
        assertEquals(2, iter.next()); // next() without hasNext()
        assertTrue(iter.hasNext());
        assertEquals(3, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testBoxed_iteratorBulkOperationsAfterPartialTraversal() {
        final int[] a = { 10, 11, 12, 13, 14, 15, 16 };

        ObjIteratorEx<Integer> iter = boxedIterator(a, 0, a.length);
        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals(10, iter.next());
        iter.advance(0);
        iter.advance(-5);
        iter.advance(2);
        assertEquals(13, iter.next());
        assertEquals(Arrays.asList(14, 15, 16), iter.toList());
        assertFalse(iter.hasNext());
        assertTrue(iter.toList().isEmpty());

        iter = boxedIterator(a, 1, 6);
        assertEquals(11, iter.next());
        assertEquals(4, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        iter = boxedIterator(a, 1, 6);
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        iter = boxedIterator(a, 2, 5);
        iter.advance(3); // exactly the remaining size
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 2, 5);
        assertEquals(12, iter.next());
        assertArrayEquals(new Object[] { 13, 14 }, iter.toArray());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testBoxed_iteratorToArrayIntoGivenArray() {
        final int[] a = { 1, 2, 3, 4 };

        // larger array: reused and null-terminated, the rest is left untouched (Collection.toArray(T[]) contract)
        final Integer[] big = { -1, -1, -1, -1, -1, -1 };
        ObjIteratorEx<Integer> iter = boxedIterator(a, 1, 4);
        assertSame(big, iter.toArray(big));
        assertArrayEquals(new Integer[] { 2, 3, 4, null, -1, -1 }, big);
        assertFalse(iter.hasNext());

        // exact size: reused
        final Integer[] exact = new Integer[3];
        assertSame(exact, boxedIterator(a, 1, 4).toArray(exact));
        assertArrayEquals(new Integer[] { 2, 3, 4 }, exact);

        // too small: a new array of the same component type
        final Number[] small = new Number[1];
        final Number[] out = boxedIterator(a, 0, 4).toArray(small);
        assertEquals(Number[].class, out.getClass());
        assertArrayEquals(new Number[] { 1, 2, 3, 4 }, out);
        assertNull(small[0]);

        // after partial traversal
        iter = boxedIterator(a, 0, 4);
        iter.next();
        assertArrayEquals(new Integer[] { 2, 3, 4 }, iter.toArray(new Integer[0]));

        // exhausted: only the terminator is written
        final Integer[] rest = { 7, 7 };
        assertSame(rest, iter.toArray(rest));
        assertArrayEquals(new Integer[] { null, 7 }, rest);

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 4).toArray((Integer[]) null));
    }

    @Test
    public void testBoxed_toArrayOfIncompatibleComponentTypeFails() {
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new int[] { 1, 2 }, 0, 2).toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new int[] { 1, 2 }, 0, 2).toArray(new String[5]));
        assertThrows(ArrayStoreException.class, () -> IntStream.of(1, 2).boxed().toArray(String[]::new));
    }

    @Test
    public void testBoxed_keepsSortedState() {
        final Stream<Integer> sorted = new ArrayIntStream(new int[] { 1, 2, 3 }, true, null).boxed();
        assertTrue(sorted.isSorted());
        assertNotNull(sorted.comparator());
        assertEquals(Arrays.asList(1, 2, 3), sorted.sorted().toList());

        final Stream<Integer> unsorted = new ArrayIntStream(new int[] { 3, 1, 2 }).boxed();
        assertFalse(unsorted.isSorted());
        assertNull(unsorted.comparator());
        assertEquals(Arrays.asList(1, 2, 3), unsorted.sorted().toList());

        assertEquals(Arrays.asList(1, 2, 3), IntStream.of(3, 1, 2).sorted().boxed().toList());
        assertEquals(3, IntStream.of(3, 1, 2).sorted().boxed().max(Integer::compare).get());
    }

    @Test
    public void testBoxed_closeReachesTheSourceOnce() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(Arrays.asList(1, 2, 3), IntStream.of(1, 2, 3).onClose(closed::incrementAndGet).boxed().toList());
        assertEquals(1, closed.get());

        closed.set(0);
        final IntStream source = IntStream.of(1, 2, 3).onClose(closed::incrementAndGet);
        final Stream<Integer> boxed = source.boxed();
        final Iterator<Integer> iter = boxed.iterator();
        assertEquals(1, iter.next());
        boxed.close();
        boxed.close();
        source.close();
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::boxed);
        assertThrows(IllegalStateException.class, boxed::toList);
    }

    @Test
    public void testBoxed_isLazyAndReadsTheBackingArray() {
        final int[] a = { 1, 2, 3 };
        final Stream<Integer> boxed = IntStream.of(a).boxed();

        a[1] = 20; // boxed() copies nothing: the array is read at traversal
        assertEquals(Arrays.asList(1, 20, 3), boxed.toList());
    }

    @Test
    public void testBoxed_onParallelStream() {
        final int[] a = new int[5000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i * 7 % 1013;
        }

        final Stream<Integer> boxed = IntStream.of(a).parallel(4).boxed();
        assertTrue(boxed.isParallel());

        final List<Integer> actual = boxed.map(x -> x + 1).toList();
        final List<Integer> expected = new ArrayList<>();

        for (final int v : a) {
            expected.add(v + 1);
        }

        assertEquals(expected.size(), actual.size());
        assertHaveSameElements(expected, actual);
        assertEquals(a.length, IntStream.of(a).parallel(4).boxed().count());
        assertEquals(boxedList(a, 0, a.length), IntStream.of(a).parallel(4).boxed().sequential().toList());
    }

    @Test
    public void testBoxed_downstreamOperations() {
        assertEquals(Arrays.asList("1", "2", "3"), IntStream.of(1, 2, 3).boxed().map(String::valueOf).toList());
        assertEquals(Arrays.asList(2, 4), IntStream.of(1, 2, 3, 4).boxed().filter(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList(3, 2, 1), IntStream.of(1, 2, 3).boxed().reversed().toList());
        assertEquals(6, IntStream.of(1, 2, 3).boxed().mapToInt(Integer::intValue).sum());
        assertEquals(Arrays.asList(1, 3), IntStream.of(1, 2, 3, 4).boxed().step(2).toList());
        assertEquals(3, IntStream.of(1, 2, 3).boxed().last().get());
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3), IntStream.of(1, 2, 3).boxed().cycled(2).toList());
        assertEquals(Integer.valueOf(Integer.MIN_VALUE), IntStream.of(Integer.MIN_VALUE, Integer.MAX_VALUE).boxed().first().get());
    }

    // Allocation of boxed().toList(): the list is presized, so it allocates about what IntStream.toList() does (the boxed
    // values plus one exact-size backing array) instead of also paying for the growth copies of an unsized ArrayList
    // (about 1.5x on the base). Thread allocation counters are exact enough for a 15% margin; kept out of the unit suite.
    @Test
    @Tag("slow-test")
    public void testBoxed_toListAndToArrayAllocation() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();
        final int[] a = new int[400_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = 1000 + i; // outside the Integer cache
        }

        long direct = 0;
        long boxedToList = 0;
        long boxedToArray = 0;

        for (int round = 0; round < 8; round++) { // the last rounds are measured with warmed-up code
            long before = mx.getThreadAllocatedBytes(tid);
            final List<Integer> list = IntStream.of(a).toList();
            direct = mx.getThreadAllocatedBytes(tid) - before;

            before = mx.getThreadAllocatedBytes(tid);
            final List<Integer> boxed = IntStream.of(a).boxed().toList();
            boxedToList = mx.getThreadAllocatedBytes(tid) - before;

            before = mx.getThreadAllocatedBytes(tid);
            final Object[] array = IntStream.of(a).boxed().toArray();
            boxedToArray = mx.getThreadAllocatedBytes(tid) - before;

            assertEquals(list, boxed);
            assertEquals(a.length, array.length);
        }

        assertTrue(boxedToList <= direct * 1.15, "boxed().toList() allocated " + boxedToList + " bytes, IntStream.toList() " + direct);
        assertTrue(boxedToArray <= direct * 1.15, "boxed().toArray() allocated " + boxedToArray + " bytes, IntStream.toList() " + direct);
    }

    // ---- filter / takeWhile bulk terminals of the array-backed stage iterators (sibling hint S11) ----

    private static final int[] SIZES = { 0, 1, 2, 3, 15, 16, 17, 31, 32, 33, 100, 1000 };

    private static int[] data(final int len, final long seed) {
        final Random rnd = new Random(seed);
        final int[] a = new int[len];

        for (int i = 0; i < len; i++) {
            a[i] = rnd.nextInt(100);
        }

        return a;
    }

    private static int[] expectedFilter(final int[] a, final int from, final int to, final IntPredicate p) {
        final IntList list = new IntList();

        for (int i = from; i < to; i++) {
            if (p.test(a[i])) {
                list.add(a[i]);
            }
        }

        return list.toArray();
    }

    private static int[] expectedTakeWhile(final int[] a, final int from, final int to, final IntPredicate p) {
        final IntList list = new IntList();

        for (int i = from; i < to && p.test(a[i]); i++) {
            list.add(a[i]);
        }

        return list.toArray();
    }

    private static IntPredicate[] predicates() {
        return new IntPredicate[] { d -> true, d -> false, d -> d < 50, d -> d < 2, d -> d >= 2, d -> d % 3 == 0 };
    }

    // Consumes 'consumed' elements one by one; with 'pending', hasNext() has then already fetched the next match.
    private static void consume(final IntIteratorEx iter, final int[] expected, final int consumed, final boolean pending) {
        for (int i = 0; i < consumed; i++) {
            assertEquals(expected[i], iter.nextInt());
        }

        if (pending) {
            assertEquals(consumed < expected.length, iter.hasNext());
        }
    }

    private static void assertExhausted(final IntIteratorEx iter) {
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextInt);
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
        assertEquals(0, iter.toList().size());
    }

    @Test
    public void testFilter_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final int[] a = data(size + 4, size);
            final int from = 2;
            final int to = size + 2;

            for (final IntPredicate p : predicates()) {
                final int[] expected = expectedFilter(a, from, to, p);

                assertEquals(expected.length, IntStream.of(a, from, to).filter(p).count());
                assertArrayEquals(expected, IntStream.of(a, from, to).filter(p).toArray());
                assertArrayEquals(expected, IntStream.of(a, from, to).filter(p).toIntList().toArray());
                assertEquals(expected.length, IntStream.of(a, from, to).filter(p).toIntList().size());

                // chained stages use the bulk paths of the stage below them
                assertEquals(Math.max(0, expected.length - 3), IntStream.of(a, from, to).filter(p).skip(3).count());
                assertArrayEquals(expectedFilter(expected, 0, expected.length, d -> d > 10), IntStream.of(a, from, to).filter(p).filter(d -> d > 10).toArray());
            }
        }

        final int[] extremes = { Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE };
        assertArrayEquals(extremes, IntStream.of(extremes).filter(d -> true).toArray());
        assertEquals(2, IntStream.of(extremes).filter(d -> d < 0).count());
    }

    @Test
    public void testFilter_bulkTerminals_afterPartialIteration() {
        final int[] a = data(200, 7);
        final IntPredicate p = d -> d < 50;
        final int[] expected = expectedFilter(a, 0, a.length, p);
        assertTrue(expected.length > 20);

        for (int consumed = 0; consumed <= 20; consumed++) {
            for (final boolean pending : new boolean[] { false, true }) {
                // count()
                IntIteratorEx iter = IntStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertEquals(expected.length - consumed, iter.count());
                assertExhausted(iter);

                // toArray()
                iter = IntStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toArray());
                assertExhausted(iter);

                // toList()
                iter = IntStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                final IntList list = iter.toList();
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), list.toArray());
                list.add(-1); // the returned list is an ordinary growable list
                assertEquals(expected.length - consumed + 1, list.size());
                assertExhausted(iter);
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_onlyPendingElementLeft() {
        final int[] a = { 9, 9, 9, 1 };
        final IntPredicate p = d -> d < 5;

        IntIteratorEx iter = IntStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext()); // the last element is now pending and the array is exhausted
        assertEquals(1, iter.count());
        assertExhausted(iter);

        iter = IntStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext());
        assertArrayEquals(new int[] { 1 }, iter.toArray());
        assertExhausted(iter);

        iter = IntStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(IntList.of(1), iter.toList());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final int[] a = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final AtomicInteger calls = new AtomicInteger();
        final List<Integer> tested = new ArrayList<>();
        final IntPredicate p = d -> {
            tested.add(d);

            if (d == 4 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return d % 2 == 0;
        };

        final IntIteratorEx iter = IntStream.of(a).filter(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::count);
        // 1..4 were tested once; the failing element is consumed, the rest is still there
        assertEquals(Arrays.asList(1, 2, 3, 4), tested);
        assertArrayEquals(new int[] { 6, 8 }, iter.toArray());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8), tested);
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkToArray_predicateFailureConsumesTheFailingElementOnly() {
        final int[] a = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final AtomicInteger calls = new AtomicInteger();
        final IntPredicate p = d -> {
            if (d == 5 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return true;
        };

        IntIteratorEx iter = IntStream.of(a).filter(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(3, iter.count());
        assertExhausted(iter);

        // with an element pending when the bulk call fails: the pending element goes with the failed call, exactly as
        // the element-wise loop had consumed it before it reached the failing element
        calls.set(0);
        iter = IntStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext());
        assertThrows(IllegalStateException.class, iter::toList);
        assertArrayEquals(new int[] { 6, 7, 8 }, iter.toArray());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_terminalFailure_closesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final IntPredicate p = d -> {
            if (d == 3) {
                throw new IllegalStateException("boom");
            }

            return true;
        };

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(p).count());
        assertEquals(1, closed.get());

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(p).toArray());
        assertEquals(2, closed.get());

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(p).toIntList());
        assertEquals(3, closed.get());

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).takeWhile(p).count());
        assertEquals(4, closed.get());

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).takeWhile(p).toIntList());
        assertEquals(5, closed.get());

        // and once on success
        assertEquals(4, IntStream.of(1, 2, 4, 5).onClose(closed::incrementAndGet).filter(p).count());
        assertEquals(6, closed.get());
    }

    @Test
    public void testTakeWhile_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final int[] a = data(size + 4, 31 + size);
            final int from = 1;
            final int to = size + 1;

            for (final IntPredicate p : predicates()) {
                final int[] expected = expectedTakeWhile(a, from, to, p);

                assertEquals(expected.length, IntStream.of(a, from, to).takeWhile(p).count());
                assertArrayEquals(expected, IntStream.of(a, from, to).takeWhile(p).toArray());
                assertArrayEquals(expected, IntStream.of(a, from, to).takeWhile(p).toIntList().toArray());
                assertEquals(Math.max(0, expected.length - 2), IntStream.of(a, from, to).takeWhile(p).skip(2).count());
            }
        }

        // a long accepted prefix followed by a rejected element and more accepted ones
        final int[] b = new int[1000];
        b[700] = 1;
        assertEquals(700, IntStream.of(b).takeWhile(d -> d == 0).count());
        assertEquals(700, IntStream.of(b).takeWhile(d -> d == 0).toArray().length);
        assertEquals(700, IntStream.of(b).takeWhile(d -> d == 0).toIntList().size());
    }

    @Test
    public void testTakeWhile_bulkTerminals_afterPartialIteration() {
        final int[] a = { 1, 2, 3, 4, 5, 6, 7, 99, 8, 9 };
        final IntPredicate p = d -> d < 50;
        final int[] expected = { 1, 2, 3, 4, 5, 6, 7 };

        for (int consumed = 0; consumed <= expected.length; consumed++) {
            for (final boolean pending : new boolean[] { false, true }) {
                IntIteratorEx iter = IntStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertEquals(expected.length - consumed, iter.count());
                assertExhausted(iter);

                iter = IntStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toArray());
                assertExhausted(iter);

                iter = IntStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toList().toArray());
                assertExhausted(iter);
            }
        }
    }

    @Test
    public void testTakeWhile_bulkTerminals_stopAtFirstRejectedElement() {
        final int[] a = { 1, 2, 99, 3, 4 };
        final List<Integer> tested = new ArrayList<>();
        final IntPredicate p = d -> {
            tested.add(d);
            return d < 50;
        };

        assertEquals(2, IntStream.of(a).takeWhile(p).count());
        assertEquals(Arrays.asList(1, 2, 99), tested); // nothing after the first rejected element is tested

        tested.clear();
        assertArrayEquals(new int[] { 1, 2 }, IntStream.of(a).takeWhile(p).toArray());
        assertEquals(Arrays.asList(1, 2, 99), tested);

        // once the predicate has failed the stage stays exhausted, also for the bulk operations
        final IntIteratorEx iter = IntStream.of(a).takeWhile(d -> d < 50).iteratorEx();
        assertEquals(1, iter.nextInt());
        assertEquals(2, iter.nextInt());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
        assertEquals(0, iter.toList().size());
        assertExhausted(iter);
    }

    @Test
    public void testTakeWhile_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final int[] a = { 1, 2, 3, 4, 5, 99, 6 };
        final AtomicInteger calls = new AtomicInteger();
        final IntPredicate p = d -> {
            if (d == 3 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return d < 50;
        };

        IntIteratorEx iter = IntStream.of(a).takeWhile(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::count);
        assertArrayEquals(new int[] { 4, 5 }, iter.toArray());
        assertExhausted(iter);

        calls.set(0);
        iter = IntStream.of(a).takeWhile(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(2, iter.count());
        assertExhausted(iter);
    }

    @Test
    public void testFilterAndTakeWhile_keepSortedState() {
        assertTrue(new ArrayIntStream(new int[] { 1, 2, 3 }, true, null).filter(d -> d > 1).isSorted());
        assertTrue(new ArrayIntStream(new int[] { 1, 2, 3 }, true, null).takeWhile(d -> d < 3).isSorted());
        assertEquals(3, new ArrayIntStream(new int[] { 1, 2, 3 }, true, null).filter(d -> d > 1).max().get());
        assertEquals(2, new ArrayIntStream(new int[] { 1, 2, 3 }, true, null).takeWhile(d -> d < 3).max().get());
    }

    // ---- dropWhile: bulk advance of the array-backed stage iterator (sibling hint S17) ----

    private static IntStream iteratorStream(final int... a) {
        // an iterator-backed reference over a plain iterator without bulk operations
        return new IteratorIntStream(new IntIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < a.length;
            }

            @Override
            public int nextInt() {
                if (cursor >= a.length) {
                    throw new NoSuchElementException();
                }

                return a[cursor++];
            }
        });
    }

    @Test
    public void testDropWhile_iteratorDeclaresBulkAdvance() {
        final IntIteratorEx iter = new ArrayIntStream(new int[] { 1, 2, 3, 4, 5 }).dropWhile(x -> x < 3).iteratorEx();

        // false on r169: skip(n)/step(n) then read every skipped element through hasNext()/nextInt()
        assertTrue(iter.supportsFailureAtomicAdvance());
    }

    @Test
    public void testDropWhile_advanceMatchesElementByElementSkipping() {
        final int[][] sources = { {}, { 1 }, { 9 }, { 1, 2 }, { 1, 9 }, { 9, 1 }, { 1, 2, 3, 9, 1, 8, 2, 7 }, { 9, 8, 7, 6, 5, 4, 3, 2, 1 }, { 1, 1, 1, 1 } };
        final long[] advances = { -3, 0, 1, 2, 3, 4, 7, 8, 9, 100, Integer.MAX_VALUE, Integer.MAX_VALUE + 5L, Long.MAX_VALUE };

        for (final int[] source : sources) {
            for (final long n : advances) {
                for (int consumedBefore = 0; consumedBefore <= 2; consumedBefore++) {
                    for (final boolean hasNextFirst : new boolean[] { false, true }) {
                        final String label = Arrays.toString(source) + " n=" + n + " consumedBefore=" + consumedBefore + " hasNextFirst=" + hasNextFirst;
                        final IntIteratorEx actual = new ArrayIntStream(source).dropWhile(x -> x < 3).iteratorEx();
                        final IntIteratorEx expected = iteratorStream(source).dropWhile(x -> x < 3).iteratorEx();

                        for (int i = 0; i < consumedBefore; i++) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);

                            if (expected.hasNext()) {
                                assertEquals(expected.nextInt(), actual.nextInt(), label);
                            }
                        }

                        if (hasNextFirst) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);
                        }

                        actual.advance(n);

                        // the reference skips element by element
                        for (long i = 0; i < n && expected.hasNext(); i++) {
                            expected.nextInt();
                        }

                        assertEquals(expected.hasNext(), actual.hasNext(), label);
                        assertArrayEquals(expected.toArray(), actual.toArray(), label);
                        assertFalse(actual.hasNext(), label);
                        assertEquals(0, actual.count(), label);
                        assertThrows(NoSuchElementException.class, actual::nextInt, label);
                    }
                }
            }
        }
    }

    @Test
    public void testDropWhile_advanceThenBulkOperations() {
        final int[] source = { 1, 2, 5, 1, 6, 7, 8 };

        IntIteratorEx iter = new ArrayIntStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(2);
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        iter = new ArrayIntStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(1);
        assertEquals(IntList.of(1, 6, 7, 8), iter.toList());

        iter = new ArrayIntStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(4);
        assertEquals(8, iter.nextInt());
        iter.advance(1);
        assertFalse(iter.hasNext());

        // advancing an exhausted iterator, or one whose elements were all dropped, is a no-op
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = new ArrayIntStream(source).dropWhile(x -> true).iteratorEx();
        iter.advance(1);
        assertFalse(iter.hasNext());
        assertArrayEquals(new int[0], iter.toArray());

        // a sub-range of the backing array: the advance stops at the range end, not at the array end
        iter = new ArrayIntStream(new int[] { 9, 1, 2, 5, 6, 7, 9, 9 }, 1, 6).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(1);
        assertArrayEquals(new int[] { 6, 7 }, iter.toArray());

        iter = new ArrayIntStream(new int[] { 9, 1, 2, 5, 6, 7, 9, 9 }, 1, 6).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(3);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
    }

    @Test
    public void testDropWhile_skipDoesNotTestSkippedElements() {
        final AtomicInteger tested = new AtomicInteger();
        final IntPredicate predicate = x -> {
            tested.incrementAndGet();
            return x < 3;
        };

        assertArrayEquals(new int[] { 1, 8 }, IntStream.of(1, 2, 5, 9, 4, 1, 8).dropWhile(predicate).skip(3).toArray());
        // the two dropped elements and the first kept one, as before the change
        assertEquals(3, tested.get());

        assertEquals(0, IntStream.of(1, 2, 5, 9).dropWhile(x -> x < 3).skip(2).count());
        assertEquals(0, IntStream.of(1, 2, 5, 9).dropWhile(x -> x < 3).skip(Long.MAX_VALUE).count());
        assertArrayEquals(new int[] { 5, 9 }, IntStream.of(1, 2, 5, 9).dropWhile(x -> x < 3).skip(0).toArray());
        assertArrayEquals(new int[] { 9, 1 }, IntStream.of(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).skip(1).limit(2).toArray());
        assertArrayEquals(new int[] { 9 }, IntStream.of(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).limit(2).skip(1).toArray());
        assertArrayEquals(new int[] { 5, 1, 4 }, IntStream.of(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(2).toArray());
        assertArrayEquals(new int[] { 5, 7 }, IntStream.of(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(3).toArray());
        assertEquals(2, IntStream.of(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(4).count());
        assertEquals(Arrays.asList(9, 1), IntStream.of(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).boxed().skip(1).limit(2).toList());
    }

    @Test
    public void testDropWhile_advanceIsFailureAtomic() {
        final int[] source = { 1, 2, 3, 4, 5, 6 };

        for (final boolean array : new boolean[] { true, false }) {
            final AtomicInteger failures = new AtomicInteger();
            final IntPredicate failingOnce = x -> {
                if (x == 2 && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed at 2");
                }

                return x < 3;
            };

            // directly on the iterator
            final IntIteratorEx iter = (array ? new ArrayIntStream(source) : iteratorStream(source)).dropWhile(failingOnce).iteratorEx();
            assertThrows(IllegalStateException.class, () -> iter.advance(2));
            // nothing of the output was skipped by the failed call: the retry skips 3 and 4
            iter.advance(2);
            assertEquals(5, iter.nextInt(), "array=" + array);
            assertEquals(6, iter.nextInt(), "array=" + array);
            assertFalse(iter.hasNext());

            // through a downstream skip(n)
            failures.set(0);
            final IntIteratorEx skipped = (array ? new ArrayIntStream(source) : iteratorStream(source)).dropWhile(failingOnce).skip(2).iteratorEx();
            assertThrows(IllegalStateException.class, skipped::hasNext);
            assertTrue(skipped.hasNext(), "array=" + array);
            assertArrayEquals(new int[] { 5, 6 }, skipped.toArray(), "array=" + array);
        }
    }

    @Test
    public void testDropWhile_terminalFailureAfterSkip_closesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).dropWhile(x -> {
            throw new IllegalStateException("boom");
        }).skip(1).count());
        assertEquals(1, closed.get());

        assertEquals(1, IntStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).dropWhile(x -> x < 3).skip(1).count());
        assertEquals(2, closed.get());
    }

    @Test
    public void testDropWhile_onParallelArrayStreamStillSkipsCorrectly() {
        final int[] source = new int[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        // maxThreadNum 1 takes ArrayIntStream.dropWhile (the sequential iterator) inside a parallel stream
        assertArrayEquals(new int[] { 990, 991, 992, 993, 994, 995, 996, 997, 998, 999 },
                IntStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).sorted().toArray());
        assertEquals(10, IntStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).count());
        assertEquals(10, IntStream.of(source).parallel(4).dropWhile(x -> x < 10).skip(980).count());
    }

    // Timing of dropWhile(..).skip(n): O(1) after the dropped prefix instead of reading every skipped element. Printed only.
    @Test
    @Tag("slow-test")
    public void testDropWhile_skipTiming() {
        final int[] source = new int[4_000_000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i % 1000 + (i < 10 ? 0 : 10);
        }

        long best = Long.MAX_VALUE;
        long result = 0;

        for (int round = 0; round < 20; round++) {
            final long start = System.nanoTime();
            result = IntStream.of(source).dropWhile(x -> x < 10).skip(source.length - 20).sum();
            best = Math.min(best, System.nanoTime() - start);
        }

        long expected = 0;

        for (int i = source.length - 10; i < source.length; i++) {
            expected += source[i];
        }

        assertEquals(expected, result);
        System.out.println("dropWhile(..).skip(3_999_980).sum() on a 4M-element int array: best " + best / 1000 + " us");
    }
}
