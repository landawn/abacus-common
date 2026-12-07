package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Multiset;

/**
 * Tests of the deep review 2026-11-30, group G36 ({@code ArrayFloatStream}).
 */
public class DeepReview20261130G36Test extends TestBase {

    private static final float NAN_2 = Float.intBitsToFloat(0x7fc00001);

    /** A sorted range with runs of equal values, both zeros and two different NaN bit patterns. */
    private static float[] sortedSample() {
        final float[] a = { 3f, 0f, -0f, 1f, Float.NaN, 1f, -0f, 3f, NAN_2, 3f, Float.NEGATIVE_INFINITY, 0f, 2.5f, 1f, Float.POSITIVE_INFINITY, Float.NaN };
        Arrays.sort(a);
        return a;
    }

    private static ArrayFloatStream sortedArrayStream(final float[] sorted, final int fromIndex, final int toIndex) {
        return new ArrayFloatStream(sorted, fromIndex, toIndex, true, null);
    }

    private static int[] rawBits(final Iterable<Float> c) {
        final List<Integer> bits = new ArrayList<>();

        for (final Float f : c) {
            bits.add(Float.floatToRawIntBits(f));
        }

        return bits.stream().mapToInt(Integer::intValue).toArray();
    }

    // G36-1: toSet() of a sorted array-backed stream skips adjacent duplicates (as the integral Array*Stream and
    // IteratorFloatStream do); the set, its iteration order and the retained instances are the same as before.

    @Test
    public void testToSet_sortedArrayStream_sameContentAsElementByElement() {
        final float[] a = sortedSample();

        final Set<Float> expected = new HashSet<>();
        for (final float f : a) {
            expected.add(f);
        }

        final Set<Float> actual = sortedArrayStream(a, 0, a.length).toSet();

        assertEquals(expected, actual);
        assertEquals(8, actual.size()); // -Inf, -0.0, 0.0, 1, 2.5, 3, +Inf, NaN
        assertTrue(actual.contains(-0f));
        assertTrue(actual.contains(0f));
        assertTrue(actual.contains(Float.NaN));
    }

    @Test
    public void testToSet_sortedArrayStream_sameIterationOrderAndInstancesAsUnsortedPath() {
        final float[] a = sortedSample();

        // The same sorted data through the stream that is not flagged as sorted (element-by-element path).
        final Set<Float> unsortedPath = new ArrayFloatStream(a.clone(), 0, a.length, false, null).toSet();
        final Set<Float> sortedPath = sortedArrayStream(a, 0, a.length).toSet();

        // raw bits: also the NaN payload that is kept (the first of the run) must be the same
        assertArrayEquals(rawBits(unsortedPath), rawBits(sortedPath));
    }

    @Test
    public void testToSet_sortedArrayStream_randomRuns_matchIteratorStream() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final float[] a = new float[rnd.nextInt(60)];

            for (int i = 0; i < a.length; i++) {
                final int k = rnd.nextInt(12);
                a[i] = k == 0 ? Float.NaN : (k == 1 ? -0f : (k == 2 ? 0f : k / 2));
            }

            Arrays.sort(a);

            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length);
            final int to = from + rnd.nextInt(a.length - from + 1);

            final Set<Float> viaIterator = FloatStream.of(FloatIterator.of(a, from, to)).toSet();
            final Set<Float> viaArray = sortedArrayStream(a, from, to).toSet();

            assertEquals(viaIterator, viaArray);
            assertArrayEquals(rawBits(new ArrayFloatStream(a, from, to, false, null).toSet()), rawBits(viaArray));
        }
    }

    @Test
    public void testToSet_sortedArrayStream_emptyAndSingle() {
        assertTrue(sortedArrayStream(new float[] { 1f, 2f }, 1, 1).toSet().isEmpty());
        assertTrue(FloatStream.empty().toSet().isEmpty());
        assertEquals(Set.of(2f), sortedArrayStream(new float[] { 1f, 2f, 3f }, 1, 2).toSet());
        assertEquals(Set.of(7f), FloatStream.repeat(7f, 1000).toSet());
    }

    @Test
    public void testToSet_sortedArrayStream_closesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final FloatStream s = sortedArrayStream(new float[] { 1f, 1f, 2f }, 0, 3).onClose(closed::incrementAndGet);

        assertEquals(Set.of(1f, 2f), s.toSet());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toSet);
        assertEquals(1, closed.get());
    }

    // G36-1: toMultiset() of a sorted array-backed stream adds each run of equal values once with its length
    // (as ArrayIntStream/ArrayLongStream/ArrayShortStream do).

    @Test
    public void testToMultiset_sortedArrayStream_sameCountsAsElementByElement() {
        final float[] a = sortedSample();

        final Multiset<Float> expected = new Multiset<>();
        for (final float f : a) {
            expected.add(f);
        }

        final Multiset<Float> actual = sortedArrayStream(a, 0, a.length).toMultiset();

        assertEquals(expected, actual);
        assertEquals(a.length, actual.size());
        assertEquals(2, actual.getCount(-0f));
        assertEquals(2, actual.getCount(0f));
        assertEquals(3, actual.getCount(1f));
        assertEquals(3, actual.getCount(3f));
        assertEquals(3, actual.getCount(Float.NaN)); // every NaN is the same key, as Float.equals says
        assertEquals(1, actual.getCount(2.5f));
        assertEquals(0, actual.getCount(4f));
    }

    @Test
    public void testToMultiset_sortedArrayStream_sameIterationOrderAndInstancesAsUnsortedPath() {
        final float[] a = sortedSample();

        final Multiset<Float> unsortedPath = new ArrayFloatStream(a.clone(), 0, a.length, false, null).toMultiset();
        final Multiset<Float> sortedPath = sortedArrayStream(a, 0, a.length).toMultiset();

        assertEquals(unsortedPath, sortedPath);
        assertArrayEquals(rawBits(unsortedPath.elementSet()), rawBits(sortedPath.elementSet()));
    }

    @Test
    public void testToMultiset_sortedArrayStream_randomRuns_matchIteratorStream() {
        final Random rnd = new Random(1130);

        for (int round = 0; round < 200; round++) {
            final float[] a = new float[rnd.nextInt(60)];

            for (int i = 0; i < a.length; i++) {
                final int k = rnd.nextInt(12);
                a[i] = k == 0 ? Float.NaN : (k == 1 ? -0f : (k == 2 ? 0f : k / 2));
            }

            Arrays.sort(a);

            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length);
            final int to = from + rnd.nextInt(a.length - from + 1);

            final Multiset<Float> viaIterator = FloatStream.of(FloatIterator.of(a, from, to)).toMultiset();
            final Multiset<Float> viaArray = sortedArrayStream(a, from, to).toMultiset();

            assertEquals(viaIterator, viaArray);
            assertEquals(to - from, viaArray.size());
        }
    }

    @Test
    public void testToMultiset_sortedArrayStream_emptySingleAndRepeat() {
        assertTrue(sortedArrayStream(new float[] { 1f, 2f }, 2, 2).toMultiset().isEmpty());
        assertTrue(FloatStream.empty().toMultiset().isEmpty());

        final Multiset<Float> single = sortedArrayStream(new float[] { 1f, 2f, 3f }, 2, 3).toMultiset();
        assertEquals(1, single.size());
        assertEquals(1, single.getCount(3f));

        final Multiset<Float> repeated = FloatStream.repeat(7f, 1000).toMultiset();
        assertEquals(1000, repeated.getCount(7f));
        assertEquals(1, repeated.elementSet().size());
    }

    @Test
    public void testToMultiset_sortedArrayStream_closesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final FloatStream s = sortedArrayStream(new float[] { 1f, 1f, 2f }, 0, 3).onClose(closed::incrementAndGet);

        assertEquals(2, s.toMultiset().getCount(1f));
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toMultiset);
        assertEquals(1, closed.get());
    }

    // G36-4: pins of the statements added to the Javadoc of ArrayFloatStream (cycled, findLast, asDoubleStream, appendIfEmpty).

    @Test
    public void testCycled_emptyOrOneRound_returnsThisStream() {
        final FloatStream empty = new ArrayFloatStream(new float[0]);
        assertSame(empty, empty.cycled());
        assertSame(empty, empty.cycled(5));
        assertSame(empty, empty.cycled(0));
        empty.close();

        final FloatStream s = FloatStream.of(1f, 2f);
        assertSame(s, s.cycled(1));
        assertArrayEquals(new float[] { 1f, 2f }, s.toArray(), 0f);

        assertEquals(0, FloatStream.of(1f, 2f).cycled(0).count());
        assertArrayEquals(new float[] { 1f, 2f, 1f, 2f, 1f, 2f }, FloatStream.of(1f, 2f).cycled(3).toArray(), 0f);
        assertArrayEquals(new float[] { 1f, 2f, 3f, 1f, 2f, 3f, 1f }, FloatStream.of(1f, 2f, 3f).cycled().limit(7).toArray(), 0f);
    }

    @Test
    public void testFindLast_arrayStream_scansBackwardAndStopsAtFirstMatch() {
        final List<Float> tested = new ArrayList<>();

        final float found = FloatStream.of(1f, 2f, 3f, 4f, 5f).findLast(x -> {
            tested.add(x);
            return x < 4f;
        }).orElseThrow();

        assertEquals(3f, found, 0f);
        assertEquals(Arrays.asList(5f, 4f, 3f), tested);
    }

    @Test
    public void testAsDoubleStream_keepsSortedStateAndWidensExactly() {
        final float[] a = { -0f, 0f, 1.1f, Float.NaN };

        final DoubleStream sorted = sortedArrayStream(a, 0, a.length).asDoubleStream();
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) sorted).isSorted());
        assertArrayEquals(new double[] { -0d, 0d, 1.100000023841858d, Double.NaN }, sorted.toArray(), 0d);

        final DoubleStream unsorted = FloatStream.of(a).asDoubleStream();
        assertFalse(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) unsorted).isSorted());
        unsorted.close();
    }

    @Test
    public void testAppendIfEmpty_arrayStream_supplierInvokedLazilyAndOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();

        final FloatStream nonEmpty = FloatStream.of(1f);
        assertSame(nonEmpty, nonEmpty.appendIfEmpty(() -> {
            calls.incrementAndGet();
            return FloatStream.of(9f);
        }));
        assertArrayEquals(new float[] { 1f }, nonEmpty.toArray(), 0f);
        assertEquals(0, calls.get());

        final FloatStream appended = new ArrayFloatStream(new float[0]).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return FloatStream.of(8f, 9f).onClose(suppliedClosed::incrementAndGet);
        });
        assertEquals(0, calls.get());

        final FloatIterator iter = appended.iterator();
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(8f, iter.nextFloat(), 0f);
        assertEquals(1, calls.get());
        assertEquals(0, suppliedClosed.get());

        appended.close();
        assertEquals(1, suppliedClosed.get());
        assertEquals(1, calls.get());
    }

    // G36-2 (HINT S11): bulk count()/toArray()/toList() of the filter and takeWhile stage iterators.

    private static float[] randomSmallInts(final Random rnd, final int maxLen) {
        final float[] a = new float[rnd.nextInt(maxLen)];

        for (int i = 0; i < a.length; i++) {
            a[i] = rnd.nextInt(10);
        }

        return a;
    }

    private static float[] drain(final FloatIteratorEx iter) {
        final List<Float> list = new ArrayList<>();

        while (iter.hasNext()) {
            list.add(iter.nextFloat());
        }

        final float[] ret = new float[list.size()];

        for (int i = 0; i < ret.length; i++) {
            ret[i] = list.get(i);
        }

        return ret;
    }

    /** Consumes a random prefix, leaving the iterator randomly with or without an element buffered by hasNext(). */
    private static int consumePrefix(final FloatIteratorEx iter, final Random rnd, final float[] expectedAll) {
        int pos = 0;

        for (int k = rnd.nextInt(5); k > 0 && pos < expectedAll.length; k--) {
            if (rnd.nextBoolean()) {
                assertTrue(iter.hasNext());
            }

            assertEquals(expectedAll[pos++], iter.nextFloat(), 0f);
        }

        if (rnd.nextBoolean()) {
            assertEquals(pos < expectedAll.length, iter.hasNext());
        }

        return pos;
    }

    private void assertBulkOperationsMatchElementWise(final java.util.function.Function<FloatStream, FloatStream> stage, final long seed) {
        final Random rnd = new Random(seed);

        for (int round = 0; round < 400; round++) {
            final float[] a = randomSmallInts(rnd, round % 40 == 0 ? 300 : 24);
            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));

            final float[] expectedAll = drain(stage.apply(new ArrayFloatStream(a, from, to)).iteratorEx());

            FloatIteratorEx iter = stage.apply(new ArrayFloatStream(a, from, to)).iteratorEx();
            int pos = consumePrefix(iter, rnd, expectedAll);
            assertEquals(expectedAll.length - pos, iter.count());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
            assertEquals(0, iter.toArray().length);

            iter = stage.apply(new ArrayFloatStream(a, from, to)).iteratorEx();
            pos = consumePrefix(iter, rnd, expectedAll);
            assertArrayEquals(Arrays.copyOfRange(expectedAll, pos, expectedAll.length), iter.toArray(), 0f);
            assertFalse(iter.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iter::nextFloat);

            iter = stage.apply(new ArrayFloatStream(a, from, to)).iteratorEx();
            pos = consumePrefix(iter, rnd, expectedAll);
            assertArrayEquals(Arrays.copyOfRange(expectedAll, pos, expectedAll.length), iter.toList().toArray(), 0f);
            assertTrue(iter.toList().isEmpty());

            // through the public terminal operations, also behind skip/limit
            assertEquals(expectedAll.length, stage.apply(new ArrayFloatStream(a, from, to)).count());
            assertArrayEquals(expectedAll, stage.apply(new ArrayFloatStream(a, from, to)).toArray(), 0f);
            assertArrayEquals(expectedAll, stage.apply(new ArrayFloatStream(a, from, to)).toFloatList().toArray(), 0f);
            assertEquals(Math.max(0, expectedAll.length - 2), stage.apply(new ArrayFloatStream(a, from, to)).skip(2).count());
            assertArrayEquals(Arrays.copyOfRange(expectedAll, 0, Math.min(3, expectedAll.length)),
                    stage.apply(new ArrayFloatStream(a, from, to)).limit(3).toArray(), 0f);
        }
    }

    @Test
    public void testFilter_bulkOperationsMatchElementWiseIteration() {
        assertBulkOperationsMatchElementWise(s -> s.filter(x -> ((int) x & 1) == 0), 11);
        assertBulkOperationsMatchElementWise(s -> s.filter(x -> x > 2f), 12);
        assertBulkOperationsMatchElementWise(s -> s.filter(x -> true), 13);
        assertBulkOperationsMatchElementWise(s -> s.filter(x -> false), 14);
    }

    @Test
    public void testTakeWhile_bulkOperationsMatchElementWiseIteration() {
        assertBulkOperationsMatchElementWise(s -> s.takeWhile(x -> x != 7f), 21);
        assertBulkOperationsMatchElementWise(s -> s.takeWhile(x -> x < 9f), 22);
        assertBulkOperationsMatchElementWise(s -> s.takeWhile(x -> true), 23);
        assertBulkOperationsMatchElementWise(s -> s.takeWhile(x -> false), 24);
    }

    @Test
    public void testFilter_bulkOperations_predicateCallsAndFailure() {
        final float[] a = { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f };
        final List<Float> tested = new ArrayList<>();

        // every element is tested exactly once, in order, also the one buffered by hasNext()
        FloatIteratorEx iter = new ArrayFloatStream(a).filter(x -> {
            tested.add(x);
            return x >= 3f;
        }).iteratorEx();
        assertTrue(iter.hasNext()); // tests 1, 2, 3 and buffers 3
        assertEquals(Arrays.asList(1f, 2f, 3f), tested);
        assertArrayEquals(new float[] { 3f, 4f, 5f, 6f, 7f, 8f }, iter.toArray(), 0f);
        assertEquals(Arrays.asList(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f), tested);

        // a failing predicate consumes only the failing element: the next call goes on behind it
        for (final String op : new String[] { "count", "toArray", "toList" }) {
            iter = new ArrayFloatStream(a).filter(x -> {
                if (x == 4f) {
                    throw new IllegalStateException("boom");
                }

                return x != 6f;
            }).iteratorEx();

            final FloatIteratorEx it = iter;
            assertThrows(IllegalStateException.class, () -> {
                if (op.equals("count")) {
                    it.count();
                } else if (op.equals("toArray")) {
                    it.toArray();
                } else {
                    it.toList();
                }
            });
            assertArrayEquals(new float[] { 5f, 7f, 8f }, iter.toArray(), 0f);
            assertEquals(0, iter.count());
        }

        // the stream is closed when the bulk terminal fails
        final AtomicInteger closed = new AtomicInteger();
        final FloatStream s = FloatStream.of(a).onClose(closed::incrementAndGet).filter(x -> {
            throw new IllegalStateException("boom");
        });
        assertThrows(IllegalStateException.class, s::count);
        assertEquals(1, closed.get());
    }

    @Test
    public void testTakeWhile_bulkOperations_predicateCallsAndFailure() {
        final float[] a = { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f };
        final List<Float> tested = new ArrayList<>();

        // the predicate is not called again after its first false result
        FloatIteratorEx iter = new ArrayFloatStream(a).takeWhile(x -> {
            tested.add(x);
            return x < 4f;
        }).iteratorEx();
        assertTrue(iter.hasNext()); // tests and buffers 1
        assertEquals(3, iter.count());
        assertEquals(Arrays.asList(1f, 2f, 3f, 4f), tested);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
        assertTrue(iter.toList().isEmpty());
        assertEquals(Arrays.asList(1f, 2f, 3f, 4f), tested);

        // a failing predicate consumes only the failing element
        iter = new ArrayFloatStream(a).takeWhile(x -> {
            if (x == 3f) {
                throw new IllegalStateException("boom");
            }

            return x < 6f;
        }).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toArray);
        assertArrayEquals(new float[] { 4f, 5f }, iter.toArray(), 0f);
        assertFalse(iter.hasNext());

        // full range taken: the result is the whole range
        assertArrayEquals(a, FloatStream.of(a).takeWhile(x -> true).toArray(), 0f);
        assertEquals(a.length, FloatStream.of(a).takeWhile(x -> true).count());
    }

    @Test
    public void testFilterAndTakeWhile_keepSortedState() {
        final float[] a = { 1f, 1f, 2f, 3f, 3f };

        assertArrayEquals(new float[] { 1f, 3f }, new ArrayFloatStream(a, true, null).filter(x -> x != 2f).distinct().toArray(), 0f);
        assertArrayEquals(new float[] { 1f, 2f }, new ArrayFloatStream(a, true, null).takeWhile(x -> x < 3f).distinct().toArray(), 0f);
    }

    // G36-3 (HINT S7): array-specific boxed() with presized bulk operations.

    private static List<Float> boxedList(final float[] a, final int fromIndex, final int toIndex) {
        final List<Float> expected = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            expected.add(a[i]);
        }

        return expected;
    }

    private static ObjIteratorEx<Float> boxedIterator(final float[] a, final int fromIndex, final int toIndex) {
        return new ArrayFloatStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    @Test
    public void testBoxed_terminalOperationsMatchTheArrayRangeAndTheIteratorStream() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final float[] a = new float[rnd.nextInt(40)];

            for (int i = 0; i < a.length; i++) {
                final int k = rnd.nextInt(20);
                a[i] = k == 0 ? Float.NaN : (k == 1 ? -0f : k / 4f);
            }

            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));
            final List<Float> expected = boxedList(a, from, to);

            assertEquals(expected, new ArrayFloatStream(a, from, to).boxed().toList());
            assertArrayEquals(expected.toArray(), new ArrayFloatStream(a, from, to).boxed().toArray());
            assertArrayEquals(expected.toArray(new Float[0]), new ArrayFloatStream(a, from, to).boxed().toArray(Float[]::new));
            assertEquals(expected.size(), new ArrayFloatStream(a, from, to).boxed().count());
            assertEquals(FloatStream.of(FloatIterator.of(a, from, to)).boxed().toList(), new ArrayFloatStream(a, from, to).boxed().toList());

            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(6);
            final List<Float> window = expected.subList(Math.min(skip, expected.size()), Math.min(skip + limit, expected.size()));

            assertEquals(window, new ArrayFloatStream(a, from, to).boxed().skip(skip).limit(limit).toList());
            assertEquals(Math.max(0, expected.size() - skip), new ArrayFloatStream(a, from, to).boxed().skip(skip).count());
            assertEquals(expected.size(), new ArrayFloatStream(a, from, to).boxed().mapToInt(x -> 1).sum());
        }
    }

    @Test
    public void testBoxed_emptyStream() {
        assertTrue(FloatStream.of(new float[0]).boxed().toList().isEmpty());
        assertEquals(0, FloatStream.of(new float[] { 1f, 2f, 3f }, 2, 2).boxed().toArray().length);
        assertEquals(0, FloatStream.empty().boxed().count());
        assertFalse(FloatStream.of(new float[0]).boxed().first().isPresent());
    }

    @Test
    public void testBoxed_iteratorStepByStepAndBulkAfterPartialTraversal() {
        ObjIteratorEx<Float> iter = boxedIterator(new float[] { 9f, 1f, 2f, 3f, 9f }, 1, 4);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(1f, iter.next(), 0f);
        assertEquals(2f, iter.next(), 0f); // next() without hasNext()
        assertTrue(iter.hasNext());
        assertEquals(3f, iter.next(), 0f);
        assertFalse(iter.hasNext());
        assertThrows(java.util.NoSuchElementException.class, iter::next);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);

        final float[] a = { 10f, 11f, 12f, 13f, 14f, 15f, 16f };

        iter = boxedIterator(a, 0, a.length);
        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals(10f, iter.next(), 0f);
        iter.advance(0);
        iter.advance(-5);
        iter.advance(2);
        assertEquals(13f, iter.next(), 0f);
        assertEquals(Arrays.asList(14f, 15f, 16f), iter.toList());
        assertFalse(iter.hasNext());
        assertTrue(iter.toList().isEmpty());

        iter = boxedIterator(a, 1, 6);
        assertEquals(11f, iter.next(), 0f);
        assertEquals(4, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        iter = boxedIterator(a, 1, 6);
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertThrows(java.util.NoSuchElementException.class, iter::next);

        iter = boxedIterator(a, 2, 5);
        iter.advance(3); // exactly the remaining size
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 2, 5);
        assertEquals(12f, iter.next(), 0f);
        assertArrayEquals(new Object[] { 13f, 14f }, iter.toArray());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testBoxed_iteratorToArrayIntoGivenArray() {
        final float[] a = { 1f, 2f, 3f, 4f };

        // larger array: reused and null-terminated, the rest is left untouched (Collection.toArray(T[]) contract)
        final Float[] big = { -1f, -1f, -1f, -1f, -1f, -1f };
        ObjIteratorEx<Float> iter = boxedIterator(a, 1, 4);
        assertSame(big, iter.toArray(big));
        assertArrayEquals(new Float[] { 2f, 3f, 4f, null, -1f, -1f }, big);
        assertFalse(iter.hasNext());

        // exact size: reused
        final Float[] exact = new Float[3];
        assertSame(exact, boxedIterator(a, 1, 4).toArray(exact));
        assertArrayEquals(new Float[] { 2f, 3f, 4f }, exact);

        // too small: a new array of the same component type
        final Number[] small = new Number[1];
        final Number[] out = boxedIterator(a, 0, 4).toArray(small);
        assertEquals(Number[].class, out.getClass());
        assertArrayEquals(new Number[] { 1f, 2f, 3f, 4f }, out);
        assertEquals(null, small[0]);

        // after partial traversal
        iter = boxedIterator(a, 0, 4);
        iter.next();
        assertArrayEquals(new Float[] { 2f, 3f, 4f }, iter.toArray(new Float[0]));

        // exhausted: only the terminator is written
        final Float[] rest = { 7f, 7f };
        assertSame(rest, iter.toArray(rest));
        assertArrayEquals(new Float[] { null, 7f }, rest);

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 4).toArray((Float[]) null));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(a, 0, 2).toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(a, 0, 2).toArray(new String[5]));
        assertThrows(ArrayStoreException.class, () -> FloatStream.of(1f, 2f).boxed().toArray(String[]::new));
    }

    @Test
    public void testBoxed_keepsSortedState() {
        final Stream<Float> sorted = new ArrayFloatStream(new float[] { 1f, 2f, 3f }, true, null).boxed();
        assertTrue(sorted.isSorted());
        assertTrue(sorted.comparator() != null);
        assertEquals(Arrays.asList(1f, 2f, 3f), sorted.sorted().toList());

        final Stream<Float> unsorted = new ArrayFloatStream(new float[] { 3f, 1f, 2f }).boxed();
        assertFalse(unsorted.isSorted());
        assertEquals(null, unsorted.comparator());
        assertEquals(Arrays.asList(1f, 2f, 3f), unsorted.sorted().toList());

        assertEquals(Arrays.asList(1f, 2f, 3f), FloatStream.of(3f, 1f, 2f).sorted().boxed().toList());
    }

    @Test
    public void testBoxed_closeReachesTheSourceOnceAndIsLazy() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(Arrays.asList(1f, 2f, 3f), FloatStream.of(1f, 2f, 3f).onClose(closed::incrementAndGet).boxed().toList());
        assertEquals(1, closed.get());

        closed.set(0);
        final FloatStream source = FloatStream.of(1f, 2f, 3f).onClose(closed::incrementAndGet);
        final Stream<Float> boxed = source.boxed();
        final java.util.Iterator<Float> iter = boxed.iterator();
        assertEquals(1f, iter.next(), 0f);
        boxed.close();
        boxed.close();
        source.close();
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::boxed);
        assertThrows(IllegalStateException.class, boxed::toList);

        final float[] a = { 1f, 2f, 3f };
        final Stream<Float> lazy = FloatStream.of(a).boxed();
        a[1] = 20f; // boxed() copies nothing: the array is read at traversal
        assertEquals(Arrays.asList(1f, 20f, 3f), lazy.toList());
    }

    @Test
    public void testBoxed_onParallelStream() {
        final float[] a = new float[5000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i * 7 % 1013;
        }

        final Stream<Float> boxed = FloatStream.of(a).parallel(4).boxed();
        assertTrue(boxed.isParallel());

        final List<Float> actual = boxed.map(x -> x + 1).toList();
        final List<Float> expected = new ArrayList<>();

        for (final float v : a) {
            expected.add(v + 1);
        }

        assertEquals(expected.size(), actual.size());
        assertHaveSameElements(expected, actual);
        assertEquals(a.length, FloatStream.of(a).parallel(4).boxed().count());
        assertEquals(boxedList(a, 0, a.length), FloatStream.of(a).parallel(4).boxed().sequential().toList());
    }

    // G36-10 (HINT S17): dropWhile stage iterator with bulk advance(n), so a downstream skip(n)/step(n) jumps.

    @Test
    public void testDropWhile_iteratorDeclaresBulkAdvance() {
        final FloatIteratorEx iter = new ArrayFloatStream(new float[] { 1f, 2f, 3f, 4f, 5f }).dropWhile(x -> x < 3f).iteratorEx();

        // false on r169: skip(n)/step(n) then read every skipped element through hasNext()/nextFloat()
        assertTrue(iter.supportsFailureAtomicAdvance());
    }

    @Test
    public void testDropWhile_advanceMatchesElementByElementSkipping() {
        final float[][] sources = { {}, { 1 }, { 9 }, { 1, 2 }, { 1, 9 }, { 9, 1 }, { 1, 2, 3, 9, 1, 8, 2, 7 }, { 9, 8, 7, 6, 5, 4, 3, 2, 1 }, { 1, 1, 1, 1 },
                { Float.NaN, 1, 2 }, { 1, Float.NaN, -0f, 0f, 5 } };
        final long[] advances = { -3, 0, 1, 2, 3, 4, 7, 8, 9, 100, Integer.MAX_VALUE, Integer.MAX_VALUE + 5L, Long.MAX_VALUE };

        for (final float[] source : sources) {
            for (final long n : advances) {
                for (int consumedBefore = 0; consumedBefore <= 2; consumedBefore++) {
                    for (final boolean hasNextFirst : new boolean[] { false, true }) {
                        final String label = Arrays.toString(source) + " n=" + n + " consumedBefore=" + consumedBefore + " hasNextFirst=" + hasNextFirst;
                        final FloatIteratorEx actual = new ArrayFloatStream(source).dropWhile(x -> x < 3f).iteratorEx();
                        final FloatIteratorEx expected = FloatStream.of(FloatIterator.of(source)).dropWhile(x -> x < 3f).iteratorEx();

                        for (int i = 0; i < consumedBefore; i++) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);

                            if (expected.hasNext()) {
                                assertEquals(Float.floatToIntBits(expected.nextFloat()), Float.floatToIntBits(actual.nextFloat()), label);
                            }
                        }

                        if (hasNextFirst) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);
                        }

                        actual.advance(n);

                        // the reference skips element by element
                        for (long i = 0; i < n && expected.hasNext(); i++) {
                            expected.nextFloat();
                        }

                        assertEquals(expected.hasNext(), actual.hasNext(), label);
                        assertArrayEquals(expected.toArray(), actual.toArray(), 0f, label);
                        assertFalse(actual.hasNext(), label);
                        assertEquals(0, actual.count(), label);
                        assertThrows(java.util.NoSuchElementException.class, actual::nextFloat, label);
                    }
                }
            }
        }
    }

    @Test
    public void testDropWhile_advanceThenBulkOperations() {
        final float[] source = { 1f, 2f, 5f, 1f, 6f, 7f, 8f };

        FloatIteratorEx iter = new ArrayFloatStream(source).dropWhile(x -> x < 3f).iteratorEx();
        iter.advance(2);
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        iter = new ArrayFloatStream(source).dropWhile(x -> x < 3f).iteratorEx();
        iter.advance(1);
        assertArrayEquals(new float[] { 1f, 6f, 7f, 8f }, iter.toList().toArray(), 0f);

        iter = new ArrayFloatStream(source).dropWhile(x -> x < 3f).iteratorEx();
        iter.advance(4);
        assertEquals(8f, iter.nextFloat(), 0f);
        iter.advance(1);
        assertFalse(iter.hasNext());

        // advancing an exhausted iterator, or one whose elements were all dropped, is a no-op
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = new ArrayFloatStream(source).dropWhile(x -> true).iteratorEx();
        iter.advance(1);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);

        // sub-range of the backing array
        iter = new ArrayFloatStream(new float[] { 9f, 1f, 5f, 6f, 7f, 9f }, 1, 5).dropWhile(x -> x < 3f).iteratorEx();
        iter.advance(1);
        assertArrayEquals(new float[] { 6f, 7f }, iter.toArray(), 0f);
    }

    @Test
    public void testDropWhile_skipDoesNotTestSkippedElements() {
        final AtomicInteger tested = new AtomicInteger();

        assertArrayEquals(new float[] { 1f, 8f }, FloatStream.of(1f, 2f, 5f, 9f, 4f, 1f, 8f).dropWhile(x -> {
            tested.incrementAndGet();
            return x < 3f;
        }).skip(3).toArray(), 0f);
        // the two dropped elements and the first kept one, as before the change
        assertEquals(3, tested.get());

        assertEquals(0, FloatStream.of(1f, 2f, 5f, 9f).dropWhile(x -> x < 3f).skip(2).count());
        assertEquals(0, FloatStream.of(1f, 2f, 5f, 9f).dropWhile(x -> x < 3f).skip(Long.MAX_VALUE).count());
        assertArrayEquals(new float[] { 5f, 9f }, FloatStream.of(1f, 2f, 5f, 9f).dropWhile(x -> x < 3f).skip(0).toArray(), 0f);
        assertArrayEquals(new float[] { 9f, 1f }, FloatStream.of(1f, 2f, 5f, 9f, 1f, 7f).dropWhile(x -> x < 3f).skip(1).limit(2).toArray(), 0f);
        assertArrayEquals(new float[] { 9f }, FloatStream.of(1f, 2f, 5f, 9f, 1f, 7f).dropWhile(x -> x < 3f).limit(2).skip(1).toArray(), 0f);
        assertArrayEquals(new float[] { 5f, 1f, 4f }, FloatStream.of(1f, 2f, 5f, 9f, 1f, 7f, 4f).dropWhile(x -> x < 3f).step(2).toArray(), 0f);
        assertArrayEquals(new float[] { 5f, 7f }, FloatStream.of(1f, 2f, 5f, 9f, 1f, 7f, 4f).dropWhile(x -> x < 3f).step(3).toArray(), 0f);
        assertEquals(2, FloatStream.of(1f, 2f, 5f, 9f, 1f, 7f, 4f).dropWhile(x -> x < 3f).step(4).count());
    }

    @Test
    public void testDropWhile_advanceIsFailureAtomic() {
        final float[] source = { 1f, 2f, 3f, 4f, 5f, 6f };

        for (final boolean array : new boolean[] { true, false }) {
            final AtomicInteger failures = new AtomicInteger();
            final com.landawn.abacus.util.function.FloatPredicate failingOnce = x -> {
                if (x == 2f && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed at 2");
                }

                return x < 3f;
            };

            // directly on the iterator
            final FloatIteratorEx iter = (array ? new ArrayFloatStream(source) : FloatStream.of(FloatIterator.of(source))).dropWhile(failingOnce).iteratorEx();
            assertThrows(IllegalStateException.class, () -> iter.advance(2));
            // nothing of the output was skipped by the failed call: the retry skips 3 and 4
            iter.advance(2);
            assertEquals(5f, iter.nextFloat(), 0f, "array=" + array);
            assertEquals(6f, iter.nextFloat(), 0f, "array=" + array);
            assertFalse(iter.hasNext());

            // through a downstream skip(n)
            failures.set(0);
            final FloatIteratorEx skipped = (array ? new ArrayFloatStream(source) : FloatStream.of(FloatIterator.of(source))).dropWhile(failingOnce)
                    .skip(2)
                    .iteratorEx();
            assertThrows(IllegalStateException.class, skipped::hasNext);
            assertTrue(skipped.hasNext(), "array=" + array);
            assertArrayEquals(new float[] { 5f, 6f }, skipped.toArray(), 0f, "array=" + array);
        }
    }

    @Test
    public void testDropWhile_onParallelArrayStreamStillSkipsCorrectly() {
        final float[] source = new float[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        // maxThreadNum 1 takes ArrayFloatStream.dropWhile (the sequential iterator) inside a parallel stream
        assertArrayEquals(new float[] { 990f, 991f, 992f, 993f, 994f, 995f, 996f, 997f, 998f, 999f },
                FloatStream.of(source).parallel(1).dropWhile(x -> x < 10f).skip(980).sorted().toArray(), 0f);
        assertEquals(10, FloatStream.of(source).parallel(1).dropWhile(x -> x < 10f).skip(980).count());
    }

    /** Timing of G36-10 (not part of the unit suite). */
    @Test
    @Tag("slow-test")
    public void testDropWhile_skipTiming() {
        final float[] source = new float[4_000_000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        long best = Long.MAX_VALUE;
        double result = 0;

        for (int round = 0; round < 20; round++) {
            final long start = System.nanoTime();
            result = FloatStream.of(source).dropWhile(x -> x < 10f).skip(source.length - 20).sum();
            best = Math.min(best, System.nanoTime() - start);
        }

        // 10 elements: 3_999_990 .. 3_999_999
        assertEquals(10d * 3_999_990 + 45, result, 0d);
        System.out.println("G36 dropWhile(..).skip(3_999_980).sum() on a 4M-element array: best " + best / 1000 + " us");
    }

    /** Timing of G36-1 (not part of the unit suite). */
    @Test
    @Tag("slow-test")
    public void testToSetAndToMultiset_sortedArrayStream_timing() {
        final Random rnd = new Random(1);
        final float[] a = new float[1_000_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = rnd.nextInt(100);
        }

        Arrays.sort(a);

        for (final boolean sortedFlag : new boolean[] { false, true }) {
            long bestSet = Long.MAX_VALUE;
            long bestMultiset = Long.MAX_VALUE;

            for (int i = 0; i < 20; i++) {
                long t0 = System.nanoTime();
                assertEquals(100, new ArrayFloatStream(a, 0, a.length, sortedFlag, null).toSet().size());
                bestSet = Math.min(bestSet, System.nanoTime() - t0);

                t0 = System.nanoTime();
                assertEquals(a.length, new ArrayFloatStream(a, 0, a.length, sortedFlag, null).toMultiset().size());
                bestMultiset = Math.min(bestMultiset, System.nanoTime() - t0);
            }

            System.out.println("G36 sorted flag=" + sortedFlag + ": toSet best " + bestSet / 1000 + " us, toMultiset best " + bestMultiset / 1000 + " us");
        }
    }
}
