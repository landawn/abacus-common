package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoublePredicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-11-30, group G32 (ArrayDoubleStream): the bulk {@code count()} / {@code toArray()} / {@code toList()}
 * paths of the array-backed {@code filter} and {@code takeWhile} stages must give exactly the element-by-element result;
 * the array-specific {@code boxed()} (presized bulk operations) must behave like the inherited one; {@code toSet()} and
 * {@code toMultiset()} of a sorted stream (one add per run of equal values) must give what the element-by-element path gives.
 */
public class DeepReview20261130G32Test extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 15, 16, 17, 31, 32, 33, 100, 1000, 4097 };

    private static double[] data(final int len, final long seed) {
        final Random rnd = new Random(seed);
        final double[] a = new double[len];

        for (int i = 0; i < len; i++) {
            a[i] = rnd.nextInt(100);
        }

        return a;
    }

    private static double[] expectedFilter(final double[] a, final int from, final int to, final DoublePredicate p) {
        final DoubleList list = new DoubleList();

        for (int i = from; i < to; i++) {
            if (p.test(a[i])) {
                list.add(a[i]);
            }
        }

        return list.toArray();
    }

    private static double[] expectedTakeWhile(final double[] a, final int from, final int to, final DoublePredicate p) {
        final DoubleList list = new DoubleList();

        for (int i = from; i < to && p.test(a[i]); i++) {
            list.add(a[i]);
        }

        return list.toArray();
    }

    private static DoublePredicate[] predicates() {
        return new DoublePredicate[] { d -> true, d -> false, d -> d < 50, d -> d < 2, d -> d >= 2, d -> ((int) d) % 3 == 0 };
    }

    @Test
    public void testFilter_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final double[] a = data(size + 4, size);
            final int from = 2;
            final int to = size + 2;

            for (final DoublePredicate p : predicates()) {
                final double[] expected = expectedFilter(a, from, to, p);

                assertEquals(expected.length, DoubleStream.of(a, from, to).filter(p).count());
                assertArrayEquals(expected, DoubleStream.of(a, from, to).filter(p).toArray(), 0d);
                assertArrayEquals(expected, DoubleStream.of(a, from, to).filter(p).toDoubleList().toArray(), 0d);
                assertEquals(expected.length, DoubleStream.of(a, from, to).filter(p).toDoubleList().size());

                // chained stages use the bulk paths of the stage below them
                assertEquals(Math.max(0, expected.length - 3), DoubleStream.of(a, from, to).filter(p).skip(3).count());
                assertArrayEquals(expectedFilter(expected, 0, expected.length, d -> d > 10),
                        DoubleStream.of(a, from, to).filter(p).filter(d -> d > 10).toArray(), 0d);
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_afterPartialIteration() {
        final double[] a = data(200, 7);
        final DoublePredicate p = d -> d < 50;
        final double[] expected = expectedFilter(a, 0, a.length, p);
        assertTrue(expected.length > 20);

        for (int consumed = 0; consumed <= 20; consumed++) {
            for (final boolean pending : new boolean[] { false, true }) {
                // count()
                DoubleIteratorEx iter = DoubleStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertEquals(expected.length - consumed, iter.count());
                assertExhausted(iter);

                // toArray()
                iter = DoubleStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toArray(), 0d);
                assertExhausted(iter);

                // toList()
                iter = DoubleStream.of(a).filter(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                final DoubleList list = iter.toList();
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), list.toArray(), 0d);
                list.add(-1d); // the returned list is an ordinary growable list
                assertEquals(expected.length - consumed + 1, list.size());
                assertExhausted(iter);
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_onlyPendingElementLeft() {
        final double[] a = { 9, 9, 9, 1 };
        final DoublePredicate p = d -> d < 5;

        DoubleIteratorEx iter = DoubleStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext()); // the last element is now pending and the array is exhausted
        assertEquals(1, iter.count());
        assertExhausted(iter);

        iter = DoubleStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext());
        assertArrayEquals(new double[] { 1 }, iter.toArray(), 0d);
        assertExhausted(iter);

        iter = DoubleStream.of(a).filter(p).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(DoubleList.of(1d), iter.toList());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final double[] a = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final AtomicInteger calls = new AtomicInteger();
        final List<Double> tested = new ArrayList<>();
        final DoublePredicate p = d -> {
            tested.add(d);

            if (d == 4 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return d % 2 == 0;
        };

        final DoubleIteratorEx iter = DoubleStream.of(a).filter(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::count);
        // 1..4 were tested once; the failing element is consumed, the rest is still there
        assertEquals(List.of(1d, 2d, 3d, 4d), tested);
        assertArrayEquals(new double[] { 6, 8 }, iter.toArray(), 0d);
        assertEquals(List.of(1d, 2d, 3d, 4d, 5d, 6d, 7d, 8d), tested);
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkToArray_predicateFailureConsumesTheFailingElementOnly() {
        final double[] a = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final AtomicInteger calls = new AtomicInteger();
        final DoublePredicate p = d -> {
            if (d == 5 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return true;
        };

        final DoubleIteratorEx iter = DoubleStream.of(a).filter(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(3, iter.count());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_terminalFailure_closesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final DoublePredicate p = d -> {
            if (d == 3) {
                throw new IllegalStateException("boom");
            }

            return true;
        };

        assertThrows(IllegalStateException.class, () -> DoubleStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(p).count());
        assertEquals(1, closed.get());

        assertThrows(IllegalStateException.class, () -> DoubleStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(p).toArray());
        assertEquals(2, closed.get());

        assertThrows(IllegalStateException.class, () -> DoubleStream.of(1, 2, 3, 4).onClose(closed::incrementAndGet).takeWhile(p).toDoubleList());
        assertEquals(3, closed.get());
    }

    @Test
    public void testFilter_keepsSpecialValues() {
        final double[] a = { Double.NaN, -0.0, 0.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE, -Double.MAX_VALUE };
        final double[] result = DoubleStream.of(a).filter(d -> true).toArray();

        assertEquals(a.length, result.length);

        for (int i = 0; i < a.length; i++) {
            assertEquals(Double.doubleToRawLongBits(a[i]), Double.doubleToRawLongBits(result[i]));
        }

        assertEquals(1, DoubleStream.of(a).filter(Double::isNaN).count());
        assertEquals(2, DoubleStream.of(a).filter(d -> d == 0).count());
    }

    @Test
    public void testTakeWhile_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final double[] a = data(size + 4, 31 + size);
            final int from = 1;
            final int to = size + 1;

            for (final DoublePredicate p : predicates()) {
                final double[] expected = expectedTakeWhile(a, from, to, p);

                assertEquals(expected.length, DoubleStream.of(a, from, to).takeWhile(p).count());
                assertArrayEquals(expected, DoubleStream.of(a, from, to).takeWhile(p).toArray(), 0d);
                assertArrayEquals(expected, DoubleStream.of(a, from, to).takeWhile(p).toDoubleList().toArray(), 0d);
                assertEquals(Math.max(0, expected.length - 2), DoubleStream.of(a, from, to).takeWhile(p).skip(2).count());
            }
        }

        // a long accepted prefix followed by a rejected element and more accepted ones
        final double[] b = new double[1000];
        b[700] = 1;
        assertEquals(700, DoubleStream.of(b).takeWhile(d -> d == 0).count());
        assertEquals(700, DoubleStream.of(b).takeWhile(d -> d == 0).toArray().length);
        assertEquals(700, DoubleStream.of(b).takeWhile(d -> d == 0).toDoubleList().size());
    }

    @Test
    public void testTakeWhile_bulkTerminals_afterPartialIteration() {
        final double[] a = { 1, 2, 3, 4, 5, 6, 7, 99, 8, 9 };
        final DoublePredicate p = d -> d < 50;
        final double[] expected = { 1, 2, 3, 4, 5, 6, 7 };

        for (int consumed = 0; consumed <= expected.length; consumed++) {
            for (final boolean pending : new boolean[] { false, true }) {
                if (pending && consumed == expected.length) {
                    continue;
                }

                DoubleIteratorEx iter = DoubleStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertEquals(expected.length - consumed, iter.count());
                assertExhausted(iter);

                iter = DoubleStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toArray(), 0d);
                assertExhausted(iter);

                iter = DoubleStream.of(a).takeWhile(p).iteratorEx();
                consume(iter, expected, consumed, pending);
                assertArrayEquals(Arrays.copyOfRange(expected, consumed, expected.length), iter.toList().toArray(), 0d);
                assertExhausted(iter);
            }
        }
    }

    @Test
    public void testTakeWhile_bulkTerminals_stopAtFirstRejectedElement() {
        final double[] a = { 1, 2, 99, 3, 4 };
        final List<Double> tested = new ArrayList<>();
        final DoublePredicate p = d -> {
            tested.add(d);
            return d < 50;
        };

        assertEquals(2, DoubleStream.of(a).takeWhile(p).count());
        assertEquals(List.of(1d, 2d, 99d), tested); // nothing after the first rejected element is tested

        tested.clear();
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.of(a).takeWhile(p).toArray(), 0d);
        assertEquals(List.of(1d, 2d, 99d), tested);

        // once the predicate has failed the stage stays exhausted, also for the bulk operations
        final DoubleIteratorEx iter = DoubleStream.of(a).takeWhile(d -> d < 50).iteratorEx();
        assertEquals(1d, iter.nextDouble(), 0d);
        assertEquals(2d, iter.nextDouble(), 0d);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
        assertEquals(0, iter.toList().size());
        assertExhausted(iter);
    }

    @Test
    public void testTakeWhile_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final double[] a = { 1, 2, 3, 4, 5, 99, 6 };
        final AtomicInteger calls = new AtomicInteger();
        final DoublePredicate p = d -> {
            if (d == 3 && calls.getAndIncrement() == 0) {
                throw new IllegalStateException("boom");
            }

            return d < 50;
        };

        final DoubleIteratorEx iter = DoubleStream.of(a).takeWhile(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::count);
        assertArrayEquals(new double[] { 4, 5 }, iter.toArray(), 0d);
        assertExhausted(iter);
    }

    // ---- boxed() of the array-backed stream (sibling hint S7) ----

    private static final double[] SPECIAL = { Double.NaN, Double.longBitsToDouble(0x7ff8000000000123L), -0.0, 0.0, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.MIN_VALUE, -Double.MAX_VALUE, 1.5 };

    private static List<Double> boxedList(final double[] a, final int fromIndex, final int toIndex) {
        final List<Double> expected = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            expected.add(a[i]);
        }

        return expected;
    }

    @SuppressWarnings("unchecked")
    private static ObjIteratorEx<Double> boxedIterator(final double[] a, final int fromIndex, final int toIndex) {
        return (ObjIteratorEx<Double>) new ArrayDoubleStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    private static void assertSameBits(final double[] expected, final int fromIndex, final List<?> actual) {
        for (int i = 0; i < actual.size(); i++) {
            assertEquals(Double.doubleToRawLongBits(expected[fromIndex + i]), Double.doubleToRawLongBits((Double) actual.get(i)), "index " + i);
        }
    }

    @Test
    public void testBoxed_terminalOperationsMatchTheArrayRange() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final int len = rnd.nextInt(40);
            final int pre = rnd.nextInt(3);
            final double[] a = new double[pre + len + rnd.nextInt(3)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(4) == 0 ? SPECIAL[rnd.nextInt(SPECIAL.length)] : rnd.nextInt(1000) / 8d;
            }

            final int from = pre;
            final int to = pre + len;
            final List<Double> expected = boxedList(a, from, to);

            final List<Double> list = DoubleStream.of(a, from, to).boxed().toList();
            assertEquals(expected, list);
            assertSameBits(a, from, list);
            list.add(1d); // an ordinary mutable list

            final Object[] objects = DoubleStream.of(a, from, to).boxed().toArray();
            assertEquals(Object[].class, objects.getClass());
            assertEquals(expected, Arrays.asList(objects));
            assertSameBits(a, from, Arrays.asList(objects));

            final Double[] doubles = DoubleStream.of(a, from, to).boxed().toArray(Double[]::new);
            assertEquals(expected, Arrays.asList(doubles));
            assertSameBits(a, from, Arrays.asList(doubles));

            assertEquals(len, DoubleStream.of(a, from, to).boxed().count());

            final int skip = rnd.nextInt(len + 3);
            final int limit = rnd.nextInt(len + 3);
            assertEquals(expected.subList(Math.min(skip, len), len), DoubleStream.of(a, from, to).boxed().skip(skip).toList());
            assertEquals(expected.subList(0, Math.min(limit, len)), DoubleStream.of(a, from, to).boxed().limit(limit).toList());
            assertEquals(Math.max(0, len - skip), DoubleStream.of(a, from, to).boxed().skip(skip).count());
            assertEquals(new HashSet<>(expected), DoubleStream.of(a, from, to).boxed().toSet());
        }
    }

    @Test
    public void testBoxed_emptyStream() {
        assertTrue(DoubleStream.of(new double[0]).boxed().toList().isEmpty());
        assertEquals(0, DoubleStream.of(new double[] { 1, 2, 3 }, 2, 2).boxed().toArray().length);
        assertEquals(0, DoubleStream.empty().boxed().count());
        assertFalse(DoubleStream.of(new double[0]).boxed().first().isPresent());

        final ObjIteratorEx<Double> iter = boxedIterator(new double[] { 1, 2, 3 }, 1, 1);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());

        final Double[] target = { 7d, 8d };
        assertSame(target, iter.toArray(target));
        assertNull(target[0]);
        assertEquals(8d, target[1]);
    }

    @Test
    public void testBoxed_iteratorStepByStep() {
        final ObjIteratorEx<Double> iter = boxedIterator(new double[] { 9, 1, 2, 3, 9 }, 1, 4);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(1d, iter.next());
        assertEquals(2d, iter.next()); // next() without hasNext()
        assertTrue(iter.hasNext());
        assertEquals(3d, iter.next());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testBoxed_iteratorBulkOperationsAfterPartialTraversal() {
        final double[] a = { 10, 11, 12, 13, 14, 15, 16 };

        ObjIteratorEx<Double> iter = boxedIterator(a, 0, a.length);
        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals(10d, iter.next());
        iter.advance(0);
        iter.advance(-5);
        iter.advance(2);
        assertEquals(13d, iter.next());
        assertEquals(Arrays.asList(14d, 15d, 16d), iter.toList());
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        assertEquals(11d, iter.next());
        assertEquals(4, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        iter = boxedIterator(a, 1, 6);
        iter.advance(3);
        assertArrayEquals(new Object[] { 14d, 15d }, iter.toArray());
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        iter = boxedIterator(a, 1, 6);
        iter.advance(4);
        assertTrue(iter.hasNext());
        assertEquals(15d, iter.next());
        iter.advance(1); // already exhausted
        assertFalse(iter.hasNext());
    }

    @Test
    public void testBoxed_iteratorToArrayIntoGivenArray() {
        final double[] a = { 1, 2, 3, 4 };

        // larger array: reused and null-terminated, the rest is left untouched (Collection.toArray(T[]) contract)
        final Double[] large = { 9d, 9d, 9d, 9d, 9d, 9d };
        assertSame(large, boxedIterator(a, 0, 4).toArray(large));
        assertArrayEquals(new Double[] { 1d, 2d, 3d, 4d, null, 9d }, large);

        // exact size: reused
        final Number[] exact = new Number[4];
        assertSame(exact, boxedIterator(a, 0, 4).toArray(exact));
        assertArrayEquals(new Number[] { 1d, 2d, 3d, 4d }, exact);

        // too small: a new array of the same runtime type
        final Comparable<?>[] small = new Comparable<?>[1];
        final Comparable<?>[] result = boxedIterator(a, 1, 4).toArray(small);
        assertEquals(Comparable[].class, result.getClass());
        assertArrayEquals(new Object[] { 2d, 3d, 4d }, result);
        assertNull(small[0]);

        // after a partial traversal only the rest is copied
        final ObjIteratorEx<Double> iter = boxedIterator(a, 0, 4);
        iter.next();
        assertArrayEquals(new Double[] { 2d, 3d, 4d }, iter.toArray(new Double[0]));
        assertFalse(iter.hasNext());

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 4).toArray((Object[]) null));
    }

    @Test
    public void testBoxed_toArrayOfIncompatibleComponentTypeFails() {
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new double[] { 1, 2 }, 0, 2).toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new double[] { 1, 2 }, 0, 2).toArray(new String[5]));
        assertThrows(ArrayStoreException.class, () -> DoubleStream.of(1, 2).boxed().toArray(String[]::new));
    }

    @Test
    public void testBoxed_keepsSortedStateAndComparator() {
        final Stream<Double> sorted = new ArrayDoubleStream(new double[] { -0.0, 0.0, 1, Double.NaN }, true, null).boxed();
        assertTrue(sorted.isSorted());
        assertSame(StreamBase.DOUBLE_COMPARATOR, sorted.comparator());
        sorted.close();

        final Stream<Double> unsorted = new ArrayDoubleStream(new double[] { 3, 1, 2 }).boxed();
        assertFalse(unsorted.isSorted());
        assertNull(unsorted.comparator());
        assertEquals(Arrays.asList(1d, 2d, 3d), unsorted.sorted().toList());

        // Double.compare order survives boxing: -0.0 before 0.0, NaN last
        final List<Double> list = DoubleStream.of(Double.NaN, 0.0, 3, -0.0, 1).sorted().boxed().toList();
        assertEquals(5, list.size());
        assertSameBits(new double[] { -0.0, 0.0, 1, 3, Double.NaN }, 0, list);
        assertEquals(list, DoubleStream.of(Double.NaN, 0.0, 3, -0.0, 1).sorted().boxed().sorted().toList());
        assertTrue(DoubleStream.of(Double.NaN, 0.0, 3).sorted().boxed().max(Double::compare).get().isNaN());
        assertEquals(Arrays.asList(1d, 3d), DoubleStream.of(3, 1, 2, 0).sorted().boxed().skip(1).step(2).toList());
    }

    @Test
    public void testBoxed_preservesSpecialValuesBitForBit() {
        final List<Double> list = DoubleStream.of(SPECIAL).boxed().toList();
        assertEquals(SPECIAL.length, list.size());
        assertSameBits(SPECIAL, 0, list);

        final Object[] array = DoubleStream.of(SPECIAL).boxed().toArray();
        assertEquals(SPECIAL.length, array.length);
        assertSameBits(SPECIAL, 0, Arrays.asList(array));

        final List<Double> viaIterator = new ArrayList<>();
        final Iterator<Double> iter = DoubleStream.of(SPECIAL).boxed().iterator();

        while (iter.hasNext()) {
            viaIterator.add(iter.next());
        }

        assertEquals(SPECIAL.length, viaIterator.size());
        assertSameBits(SPECIAL, 0, viaIterator);

        // -0.0 and 0.0 stay different keys, all NaNs are one key (Double.equals)
        assertEquals(2, DoubleStream.of(-0.0, 0.0, 0.0).boxed().distinct().count());
        assertEquals(1, DoubleStream.of(Double.NaN, Double.longBitsToDouble(0x7ff8000000000123L)).boxed().distinct().count());
    }

    @Test
    public void testBoxed_closeReachesTheSourceOnce() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(Arrays.asList(1d, 2d, 3d), DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet).boxed().toList());
        assertEquals(1, closed.get());

        closed.set(0);
        final DoubleStream source = DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet);
        final Stream<Double> boxed = source.boxed();
        final Iterator<Double> iter = boxed.iterator();
        assertEquals(1d, iter.next());
        boxed.close();
        boxed.close();
        source.close();
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::boxed);
        assertThrows(IllegalStateException.class, boxed::toList);

        // both the handler of the source and the one added after boxed() run, once each
        final List<String> order = new ArrayList<>();
        DoubleStream.of(1, 2).onClose(() -> order.add("source")).boxed().onClose(() -> order.add("boxed")).count();
        assertEquals(2, order.size());
        assertTrue(order.contains("source") && order.contains("boxed"));
    }

    @Test
    public void testBoxed_isLazyAndReadsTheBackingArray() {
        final double[] a = { 1, 2, 3 };
        final Stream<Double> boxed = DoubleStream.of(a).boxed();

        a[1] = 20; // boxed() copies nothing: the array is read at traversal
        assertEquals(Arrays.asList(1d, 20d, 3d), boxed.toList());
    }

    @Test
    public void testBoxed_onParallelStream() {
        final double[] a = new double[5000];

        for (int i = 0; i < a.length; i++) {
            a[i] = (i * 7 % 1013) / 4d;
        }

        final Stream<Double> boxed = DoubleStream.of(a).parallel(4).boxed();
        assertTrue(boxed.isParallel());

        final List<Double> actual = boxed.map(x -> x + 1).toList();
        final List<Double> expected = new ArrayList<>();

        for (final double v : a) {
            expected.add(v + 1);
        }

        assertEquals(expected.size(), actual.size());
        assertHaveSameElements(expected, actual);
        assertEquals(a.length, DoubleStream.of(a).parallel(4).boxed().count());
        assertEquals(boxedList(a, 0, a.length), DoubleStream.of(a).parallel(4).boxed().sequential().toList());
        assertEquals(boxedList(a, 0, a.length), DoubleStream.of(a).parallel(4).boxed().toList());
    }

    @Test
    public void testBoxed_downstreamOperations() {
        assertEquals(Arrays.asList("1.0", "2.0", "3.0"), DoubleStream.of(1, 2, 3).boxed().map(String::valueOf).toList());
        assertEquals(Arrays.asList(2d, 4d), DoubleStream.of(1, 2, 3, 4).boxed().filter(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList(3d, 2d, 1d), DoubleStream.of(1, 2, 3).boxed().reversed().toList());
        assertEquals(6d, DoubleStream.of(1, 2, 3).boxed().mapToDouble(Double::doubleValue).sum(), 0d);
        assertEquals(Arrays.asList(1d, 3d), DoubleStream.of(1, 2, 3, 4).boxed().step(2).toList());
        assertEquals(3d, DoubleStream.of(1, 2, 3).boxed().last().get());
        assertEquals(Arrays.asList(1d, 2d, 3d, 1d, 2d, 3d), DoubleStream.of(1, 2, 3).boxed().cycled(2).toList());
        assertEquals(Double.valueOf(-Double.MAX_VALUE), DoubleStream.of(-Double.MAX_VALUE, Double.MAX_VALUE).boxed().first().get());
        assertEquals(Arrays.asList(4d, 5d), DoubleStream.of(1, 2, 3, 4, 5).skip(1).limit(4).boxed().skip(2).toList());
    }

    // Allocation of boxed().toList()/toArray(): the result is presized, so it allocates about what DoubleStream.toList()
    // does (the boxed values plus one exact-size backing array) instead of also paying for the growth copies of an unsized
    // ArrayList (1.38x / 1.52x of DoubleStream.toList() on the base). Thread allocation counters are exact enough for a
    // 15% margin; kept out of the unit suite.
    @Test
    @Tag("slow-test")
    public void testBoxed_toListAndToArrayAllocation() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();
        final double[] a = new double[400_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = 1000 + i;
        }

        long direct = 0;
        long boxedToList = 0;
        long boxedToArray = 0;

        for (int round = 0; round < 8; round++) { // the last rounds are measured with warmed-up code
            long before = mx.getThreadAllocatedBytes(tid);
            final List<Double> list = DoubleStream.of(a).toList();
            direct = mx.getThreadAllocatedBytes(tid) - before;

            before = mx.getThreadAllocatedBytes(tid);
            final List<Double> boxed = DoubleStream.of(a).boxed().toList();
            boxedToList = mx.getThreadAllocatedBytes(tid) - before;

            before = mx.getThreadAllocatedBytes(tid);
            final Object[] array = DoubleStream.of(a).boxed().toArray();
            boxedToArray = mx.getThreadAllocatedBytes(tid) - before;

            assertEquals(list, boxed);
            assertEquals(a.length, array.length);
        }

        assertTrue(boxedToList <= direct * 1.15, "boxed().toList() allocated " + boxedToList + " bytes, DoubleStream.toList() " + direct);
        assertTrue(boxedToArray <= direct * 1.15, "boxed().toArray() allocated " + boxedToArray + " bytes, DoubleStream.toList() " + direct);
    }

    // ---- toSet() / toMultiset() of a sorted array-backed stream (sibling hint S16) ----

    private static final double NAN_2 = Double.longBitsToDouble(0x7ff8000000000001L);

    /** A sorted range with runs of equal values, both zeros and two different NaN bit patterns. */
    private static double[] sortedSample() {
        final double[] a = { 3, 0.0, -0.0, 1, Double.NaN, 1, -0.0, 3, NAN_2, 3, Double.NEGATIVE_INFINITY, 0.0, 2.5, 1, Double.POSITIVE_INFINITY, Double.NaN };
        Arrays.sort(a);
        return a;
    }

    private static ArrayDoubleStream sortedArrayStream(final double[] sorted, final int fromIndex, final int toIndex) {
        return new ArrayDoubleStream(sorted, fromIndex, toIndex, true, null);
    }

    private static long[] rawBits(final Iterable<Double> c) {
        final List<Long> bits = new ArrayList<>();

        for (final Double d : c) {
            bits.add(Double.doubleToRawLongBits(d));
        }

        return bits.stream().mapToLong(Long::longValue).toArray();
    }

    private static double[] randomSortedRuns(final Random rnd) {
        final double[] a = new double[rnd.nextInt(60)];

        for (int i = 0; i < a.length; i++) {
            final int k = rnd.nextInt(13);
            a[i] = k == 0 ? Double.NaN : (k == 1 ? -0.0 : (k == 2 ? 0.0 : (k == 3 ? NAN_2 : k / 2)));
        }

        Arrays.sort(a);
        return a;
    }

    @Test
    public void testToSet_sortedArrayStream_sameContentAsElementByElement() {
        final double[] a = sortedSample();

        final Set<Double> expected = new HashSet<>();
        for (final double d : a) {
            expected.add(d);
        }

        final Set<Double> actual = sortedArrayStream(a, 0, a.length).toSet();

        assertEquals(expected, actual);
        assertEquals(8, actual.size()); // -Inf, -0.0, 0.0, 1, 2.5, 3, +Inf, NaN
        assertTrue(actual.contains(-0.0));
        assertTrue(actual.contains(0.0));
        assertTrue(actual.contains(Double.NaN));

        // a sub-range that starts and ends inside runs
        assertEquals(Set.of(-0.0, 0.0, 1d), sortedArrayStream(a, 2, 7).toSet());
    }

    @Test
    public void testToSet_sortedArrayStream_sameIterationOrderAndInstancesAsUnsortedPath() {
        final double[] a = sortedSample();

        // The same sorted data through the stream that is not flagged as sorted (element-by-element path).
        final Set<Double> unsortedPath = new ArrayDoubleStream(a.clone(), 0, a.length, false, null).toSet();
        final Set<Double> sortedPath = sortedArrayStream(a, 0, a.length).toSet();

        // raw bits: also the NaN payload that is kept (the first of the run) must be the same
        assertArrayEquals(rawBits(unsortedPath), rawBits(sortedPath));

        // more distinct values than the 1024 initial-capacity cap: still the same table, so the same iteration order
        final double[] big = new double[6000];

        for (int i = 0; i < big.length; i++) {
            big[i] = (i / 2) * 0.37 - 400;
        }

        assertArrayEquals(rawBits(new ArrayDoubleStream(big.clone(), 0, big.length, false, null).toSet()),
                rawBits(sortedArrayStream(big, 0, big.length).toSet()));
    }

    @Test
    public void testToSet_sortedArrayStream_randomRuns_matchIteratorStream() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final double[] a = randomSortedRuns(rnd);
            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length);
            final int to = from + rnd.nextInt(a.length - from + 1);

            final Set<Double> viaIterator = DoubleStream.of(DoubleIterator.of(a, from, to)).toSet();
            final Set<Double> viaSortedIterator = new IteratorDoubleStream(DoubleIterator.of(a, from, to), true, null).toSet();
            final Set<Double> viaArray = sortedArrayStream(a, from, to).toSet();

            assertEquals(viaIterator, viaArray);
            assertEquals(viaSortedIterator, viaArray);
            assertArrayEquals(rawBits(new ArrayDoubleStream(a, from, to, false, null).toSet()), rawBits(viaArray));
        }
    }

    @Test
    public void testToSet_sortedArrayStream_emptyAndSingle() {
        assertTrue(sortedArrayStream(new double[] { 1, 2 }, 1, 1).toSet().isEmpty());
        assertTrue(DoubleStream.empty().toSet().isEmpty());
        assertEquals(Set.of(2d), sortedArrayStream(new double[] { 1, 2, 3 }, 1, 2).toSet());
        assertEquals(Set.of(7d), DoubleStream.repeat(7, 1000).toSet());
        assertEquals(Set.of(1d, 2d, 3d), DoubleStream.of(3, 1, 2, 3, 1).sorted().toSet());

        final Set<Double> result = sortedArrayStream(new double[] { 1, 1 }, 0, 2).toSet();
        result.add(5d); // an ordinary mutable set
        assertEquals(Set.of(1d, 5d), result);
    }

    @Test
    public void testToSet_sortedArrayStream_closesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final DoubleStream s = sortedArrayStream(new double[] { 1, 1, 2 }, 0, 3).onClose(closed::incrementAndGet);

        assertEquals(Set.of(1d, 2d), s.toSet());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toSet);
        assertEquals(1, closed.get());
    }

    @Test
    public void testToMultiset_sortedArrayStream_sameCountsAsElementByElement() {
        final double[] a = sortedSample();

        final Multiset<Double> expected = new Multiset<>();
        for (final double d : a) {
            expected.add(d);
        }

        final Multiset<Double> actual = sortedArrayStream(a, 0, a.length).toMultiset();

        assertEquals(expected, actual);
        assertEquals(a.length, actual.size());
        assertEquals(2, actual.getCount(-0.0));
        assertEquals(2, actual.getCount(0.0));
        assertEquals(3, actual.getCount(1d));
        assertEquals(3, actual.getCount(3d));
        assertEquals(3, actual.getCount(Double.NaN)); // every NaN is the same key, as Double.equals says
        assertEquals(1, actual.getCount(2.5));
        assertEquals(0, actual.getCount(4d));
    }

    @Test
    public void testToMultiset_sortedArrayStream_sameIterationOrderAndInstancesAsUnsortedPath() {
        final double[] a = sortedSample();

        final Multiset<Double> unsortedPath = new ArrayDoubleStream(a.clone(), 0, a.length, false, null).toMultiset();
        final Multiset<Double> sortedPath = sortedArrayStream(a, 0, a.length).toMultiset();

        assertEquals(unsortedPath, sortedPath);
        assertArrayEquals(rawBits(unsortedPath.elementSet()), rawBits(sortedPath.elementSet()));
    }

    @Test
    public void testToMultiset_sortedArrayStream_randomRuns_matchIteratorStream() {
        final Random rnd = new Random(1130);

        for (int round = 0; round < 200; round++) {
            final double[] a = randomSortedRuns(rnd);
            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length);
            final int to = from + rnd.nextInt(a.length - from + 1);

            final Multiset<Double> viaIterator = DoubleStream.of(DoubleIterator.of(a, from, to)).toMultiset();
            final Multiset<Double> unsortedPath = new ArrayDoubleStream(a, from, to, false, null).toMultiset();
            final Multiset<Double> viaArray = sortedArrayStream(a, from, to).toMultiset();

            assertEquals(viaIterator, viaArray);
            assertEquals(to - from, viaArray.size());
            assertArrayEquals(rawBits(unsortedPath.elementSet()), rawBits(viaArray.elementSet()));
        }
    }

    @Test
    public void testToMultiset_sortedArrayStream_emptySingleAndRepeat() {
        assertTrue(sortedArrayStream(new double[] { 1, 2 }, 2, 2).toMultiset().isEmpty());
        assertTrue(DoubleStream.empty().toMultiset().isEmpty());

        final Multiset<Double> single = sortedArrayStream(new double[] { 1, 2, 3 }, 2, 3).toMultiset();
        assertEquals(1, single.size());
        assertEquals(1, single.getCount(3d));

        final Multiset<Double> repeated = DoubleStream.repeat(7, 1000).toMultiset();
        assertEquals(1000, repeated.getCount(7d));
        assertEquals(1, repeated.elementSet().size());

        final Multiset<Double> viaSorted = DoubleStream.of(3, 1, 2, 3, 1, 3).sorted().toMultiset();
        assertEquals(2, viaSorted.getCount(1d));
        assertEquals(1, viaSorted.getCount(2d));
        assertEquals(3, viaSorted.getCount(3d));
    }

    @Test
    public void testToMultiset_sortedArrayStream_closesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final DoubleStream s = sortedArrayStream(new double[] { 1, 1, 2 }, 0, 3).onClose(closed::incrementAndGet);

        assertEquals(2, s.toMultiset().getCount(1d));
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toMultiset);
        assertEquals(1, closed.get());
    }

    // toCollection(Supplier) and toMultiset(Supplier) keep adding every element, also for a sorted stream: the supplied
    // container decides what a duplicate is.
    @Test
    public void testToCollectionAndToMultisetWithSupplier_sortedArrayStream_addEveryElement() {
        final double[] a = sortedSample();

        final List<Double> list = sortedArrayStream(a, 0, a.length).toCollection(ArrayList::new);
        assertEquals(a.length, list.size());
        assertArrayEquals(rawBits(boxedList(a, 0, a.length)), rawBits(list));

        final Multiset<Double> multiset = sortedArrayStream(a, 0, a.length).toMultiset(Multiset::new);
        assertEquals(a.length, multiset.size());
        assertEquals(3, multiset.getCount(Double.NaN));
    }

    // ---- dropWhile(..) stage iterator: bulk, failure-atomic advance(n) (sibling hint S17) ----

    private static DoubleStream arrayStream(final double... a) {
        return new ArrayDoubleStream(a, 0, a.length, false, null);
    }

    /** The same elements behind a plain iterator: the reference implementation without any array shortcut. */
    private static DoubleStream iteratorStream(final double... a) {
        return new IteratorDoubleStream(new DoubleIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < a.length;
            }

            @Override
            public double nextDouble() {
                if (cursor >= a.length) {
                    throw new NoSuchElementException();
                }

                return a[cursor++];
            }
        }, false, null);
    }

    @Test
    public void testDropWhile_iteratorDeclaresBulkAdvance() {
        final DoubleIteratorEx iter = arrayStream(1, 2, 3, 4, 5).dropWhile(x -> x < 3).iteratorEx();

        // false on r169: skip(n)/step(n) then read every skipped element through hasNext()/nextDouble()
        assertTrue(iter.supportsFailureAtomicAdvance());
    }

    @Test
    public void testDropWhile_advanceMatchesElementByElementSkipping() {
        final double[][] sources = { {}, { 1 }, { 9 }, { 1, 2 }, { 1, 9 }, { 9, 1 }, { 1, 2, 3, 9, 1, 8, 2, 7 }, { 9, 8, 7, 6, 5, 4, 3, 2, 1 }, { 1, 1, 1, 1 },
                { Double.NaN, 1, 9 }, { -0.0, 0.0, Double.NaN, 5, Double.NEGATIVE_INFINITY } };
        final long[] advances = { -3, 0, 1, 2, 3, 4, 7, 8, 9, 100, Integer.MAX_VALUE, Integer.MAX_VALUE + 5L, Long.MAX_VALUE };

        for (final double[] source : sources) {
            for (final long n : advances) {
                for (int consumedBefore = 0; consumedBefore <= 2; consumedBefore++) {
                    for (final boolean hasNextFirst : new boolean[] { false, true }) {
                        final String label = Arrays.toString(source) + " n=" + n + " consumedBefore=" + consumedBefore + " hasNextFirst=" + hasNextFirst;
                        // NaN < 3 is false, so a leading NaN ends the dropped prefix
                        final DoubleIteratorEx actual = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
                        final DoubleIteratorEx expected = iteratorStream(source).dropWhile(x -> x < 3).iteratorEx();

                        for (int i = 0; i < consumedBefore; i++) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);

                            if (expected.hasNext()) {
                                assertEquals(Double.doubleToRawLongBits(expected.nextDouble()), Double.doubleToRawLongBits(actual.nextDouble()), label);
                            }
                        }

                        if (hasNextFirst) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);
                        }

                        actual.advance(n);

                        // the reference skips element by element
                        for (long i = 0; i < n && expected.hasNext(); i++) {
                            expected.nextDouble();
                        }

                        assertEquals(expected.hasNext(), actual.hasNext(), label);
                        assertArrayEquals(rawBits(expected.toList().boxed()), rawBits(actual.toList().boxed()), label);
                        assertFalse(actual.hasNext(), label);
                        assertEquals(0, actual.count(), label);
                        assertThrows(NoSuchElementException.class, actual::nextDouble, label);
                    }
                }
            }
        }
    }

    @Test
    public void testDropWhile_advanceThenBulkOperations() {
        final double[] source = { 1, 2, 5, 1, 6, 7, 8 };

        DoubleIteratorEx iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(2);
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(1);
        assertEquals(DoubleList.of(1, 6, 7, 8), iter.toList());

        iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(4);
        assertEquals(8d, iter.nextDouble(), 0d);
        iter.advance(1);
        assertFalse(iter.hasNext());

        // advancing an exhausted iterator, or one whose elements were all dropped, is a no-op
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = arrayStream(source).dropWhile(x -> true).iteratorEx();
        iter.advance(1);
        assertFalse(iter.hasNext());
        assertArrayEquals(new double[0], iter.toArray(), 0d);

        // a pending element (hasNext() already called) is the first one skipped
        iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        assertTrue(iter.hasNext());
        iter.advance(1);
        assertEquals(1d, iter.nextDouble(), 0d);

        // an offset range of a larger array
        iter = new ArrayDoubleStream(new double[] { 9, 1, 2, 5, 6, 7, 9 }, 1, 6).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(2);
        assertArrayEquals(new double[] { 7 }, iter.toArray(), 0d);

        iter = new ArrayDoubleStream(new double[] { 9, 1, 2, 5, 6, 7, 9 }, 1, 6).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
    }

    @Test
    public void testDropWhile_skipDoesNotTestSkippedElements() {
        final AtomicInteger tested = new AtomicInteger();
        final DoublePredicate predicate = x -> {
            tested.incrementAndGet();
            return x < 3;
        };

        assertArrayEquals(new double[] { 1, 8 }, arrayStream(1, 2, 5, 9, 4, 1, 8).dropWhile(predicate).skip(3).toArray(), 0d);
        // the two dropped elements and the first kept one, as before the change
        assertEquals(3, tested.get());

        assertEquals(0, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(2).count());
        assertEquals(0, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(Long.MAX_VALUE).count());
        assertArrayEquals(new double[] { 5, 9 }, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(0).toArray(), 0d);
        assertArrayEquals(new double[] { 9, 1 }, arrayStream(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).skip(1).limit(2).toArray(), 0d);
        assertArrayEquals(new double[] { 9 }, arrayStream(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).limit(2).skip(1).toArray(), 0d);
        assertArrayEquals(new double[] { 5, 1, 4 }, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(2).toArray(), 0d);
        assertArrayEquals(new double[] { 5, 7 }, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(3).toArray(), 0d);
        assertEquals(2, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(4).count());
        assertEquals(12d, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).skip(2).sum(), 0d);
        assertEquals(1d, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).skip(2).first().get(), 0d);
    }

    @Test
    public void testDropWhile_advanceIsFailureAtomic() {
        final double[] source = { 1, 2, 3, 4, 5, 6 };

        for (final boolean array : new boolean[] { true, false }) {
            final AtomicInteger failures = new AtomicInteger();
            final DoublePredicate failingOnce = x -> {
                if (x == 2 && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed at 2");
                }

                return x < 3;
            };

            // directly on the iterator
            final DoubleIteratorEx iter = (array ? arrayStream(source) : iteratorStream(source)).dropWhile(failingOnce).iteratorEx();
            assertThrows(IllegalStateException.class, () -> iter.advance(2));
            // nothing of the output was skipped by the failed call: the retry skips 3 and 4
            iter.advance(2);
            assertEquals(5d, iter.nextDouble(), 0d, "array=" + array);
            assertEquals(6d, iter.nextDouble(), 0d, "array=" + array);
            assertFalse(iter.hasNext());

            // through a downstream skip(n)
            failures.set(0);
            final DoubleIteratorEx skipped = (array ? arrayStream(source) : iteratorStream(source)).dropWhile(failingOnce).skip(2).iteratorEx();
            assertThrows(IllegalStateException.class, skipped::hasNext);
            assertTrue(skipped.hasNext(), "array=" + array);
            assertArrayEquals(new double[] { 5, 6 }, skipped.toArray(), 0d, "array=" + array);
        }
    }

    @Test
    public void testDropWhile_onParallelArrayStreamStillSkipsCorrectly() {
        final double[] source = new double[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        // maxThreadNum 1 takes ArrayDoubleStream.dropWhile (the sequential iterator) inside a parallel stream
        assertArrayEquals(new double[] { 990, 991, 992, 993, 994, 995, 996, 997, 998, 999 },
                DoubleStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).sorted().toArray(), 0d);
        assertEquals(10, DoubleStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).count());
        assertEquals(10, DoubleStream.of(source).parallel(4).dropWhile(x -> x < 10).skip(980).count());
    }

    @Test
    public void testDropWhile_closeAndSortedStateUnchanged() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(2, arrayStream(1, 2, 5, 9, 1).onClose(closed::incrementAndGet).dropWhile(x -> x < 3).skip(1).count());
        assertEquals(1, closed.get());

        final DoubleStream sorted = new ArrayDoubleStream(new double[] { 1, 2, 5, 9 }, true, null).dropWhile(x -> x < 3);
        assertTrue(sorted.isSorted());
        assertEquals(9d, sorted.skip(1).max().get(), 0d);
    }

    // Timing only (printed, not asserted); kept out of the unit suite.
    @Test
    @Tag("slow-test")
    public void testDropWhile_skipTiming() {
        final double[] source = new double[4_000_000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        long best = Long.MAX_VALUE;
        double result = 0;

        for (int round = 0; round < 20; round++) {
            final long start = System.nanoTime();
            result = DoubleStream.of(source).dropWhile(x -> x < 10).skip(source.length - 20).sum();
            best = Math.min(best, System.nanoTime() - start);
        }

        // 10 elements: 3_999_990 .. 3_999_999
        assertEquals(10d * 3_999_990 + 45, result, 0d);
        System.out.println("dropWhile(..).skip(3_999_980).sum() on a 4M-element array: best " + best / 1000 + " us");
    }

    private static void consume(final DoubleIteratorEx iter, final double[] expected, final int consumed, final boolean pending) {
        for (int i = 0; i < consumed; i++) {
            assertEquals(expected[i], iter.nextDouble(), 0d);
        }

        if (pending && consumed < expected.length) {
            assertTrue(iter.hasNext()); // leaves one already tested element pending inside the stage
        }
    }

    private static void assertExhausted(final DoubleIteratorEx iter) {
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
    }
}
