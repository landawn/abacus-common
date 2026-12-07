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
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.function.ShortPredicate;

/**
 * Deep review 2026-11-30, group G39 (AbstractShortStream, ArrayShortStream, IteratorShortStream): bulk operations of
 * {@code IteratorShortStream.asIntStream()}, of the {@code ArrayShortStream.filter}/{@code takeWhile} stages and of the
 * array-specific {@code ArrayShortStream.boxed()}.
 */
public class DeepReview20261130G39Test extends TestBase {

    private static short[] randomShorts(final Random rnd, final int maxLen, final int range) {
        final short[] a = new short[rnd.nextInt(maxLen + 1)];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (rnd.nextInt(range) - range / 2);
        }

        return a;
    }

    private static int[] widen(final short[] a, final int fromIndex, final int toIndex) {
        final int[] ret = new int[toIndex - fromIndex];

        for (int i = fromIndex; i < toIndex; i++) {
            ret[i - fromIndex] = a[i];
        }

        return ret;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // IteratorShortStream.asIntStream(): toArray()/toList() take the source's bulk toArray()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testAsIntStream_iteratorBacked_bulkResultsMatchTheElements() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 300; round++) {
            final short[] a = randomShorts(rnd, 40, 70000);
            final int[] expected = widen(a, 0, a.length);

            // plain iterator source (bulk toArray() of the array iterator)
            assertArrayEquals(expected, new IteratorShortStream(ShortIterator.of(a)).asIntStream().toArray());
            assertEquals(IntList.of(expected.clone()), new IteratorShortStream(ShortIterator.of(a)).asIntStream().toIntList());
            assertEquals(expected.length, new IteratorShortStream(ShortIterator.of(a)).asIntStream().count());

            // generic iterator source (element-by-element toArray() of the upstream stage)
            final int[] odd = Arrays.stream(expected).filter(v -> (v & 1) != 0).toArray();
            assertArrayEquals(odd, ShortStream.of(a).filter(v -> (v & 1) != 0).asIntStream().toArray());
            assertEquals(IntList.of(odd.clone()), ShortStream.of(ShortIterator.of(a)).filter(v -> (v & 1) != 0).asIntStream().toIntList());

            // loaded array source (sorted(), reversed())
            final int[] sorted = expected.clone();
            Arrays.sort(sorted);
            assertArrayEquals(sorted, ShortStream.of(a).sorted().asIntStream().toArray());
            assertArrayEquals(sorted, ShortStream.of(ShortIterator.of(a)).sorted().asIntStream().toIntList().toArray());

            // after skip / limit / step on either side of asIntStream()
            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(8);
            final int from = Math.min(skip, expected.length);
            final int to = Math.min(from + limit, expected.length);

            assertArrayEquals(Arrays.copyOfRange(expected, from, to), ShortStream.of(ShortIterator.of(a)).skip(skip).limit(limit).asIntStream().toArray());
            assertArrayEquals(Arrays.copyOfRange(expected, from, to), ShortStream.of(ShortIterator.of(a)).asIntStream().skip(skip).limit(limit).toArray());
            assertArrayEquals(Arrays.copyOfRange(expected, from, expected.length),
                    ShortStream.of(ShortIterator.of(a)).asIntStream().skip(skip).toIntList().toArray());
        }
    }

    @Test
    public void testAsIntStream_iteratorBacked_bulkAfterPartialIteration() {
        final short[] a = { 5, -6, 7, Short.MIN_VALUE, Short.MAX_VALUE, 0 };

        IntIteratorEx iter = new IteratorShortStream(ShortIterator.of(a)).asIntStream().iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(5, iter.nextInt());
        assertEquals(-6, iter.nextInt()); // without hasNext()
        assertArrayEquals(new int[] { 7, Short.MIN_VALUE, Short.MAX_VALUE, 0 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.count());
        assertThrows(NoSuchElementException.class, iter::nextInt);

        iter = ShortStream.of(a).filter(v -> v != 7).asIntStream().iteratorEx();
        iter.advance(2);
        assertEquals(IntList.of((int) Short.MIN_VALUE, (int) Short.MAX_VALUE, 0), iter.toList());
        assertFalse(iter.hasNext());

        iter = ShortStream.of(a).map(v -> v).asIntStream().iteratorEx();
        assertEquals(5, iter.nextInt());
        assertEquals(5, iter.count());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testAsIntStream_iteratorBacked_emptySortedAndClose() {
        assertEquals(0, new IteratorShortStream(ShortIterator.empty()).asIntStream().toArray().length);
        assertTrue(ShortStream.of(new short[] { 1, 2 }).filter(v -> v > 5).asIntStream().toIntList().isEmpty());

        final IntStream sorted = ShortStream.of((short) 3, (short) 1, (short) 2).sorted().asIntStream();
        assertTrue(sorted.isSorted());
        assertArrayEquals(new int[] { 1, 2, 3 }, sorted.sorted().toArray());

        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger seen = new AtomicInteger();
        assertArrayEquals(new int[] { 1, 2, 3 },
                ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3))
                        .onEach(v -> seen.incrementAndGet())
                        .onClose(closed::incrementAndGet)
                        .asIntStream()
                        .toArray());
        assertEquals(3, seen.get());
        assertEquals(1, closed.get());
    }

    @Test
    public void testAsIntStream_iteratorBacked_sourceFailureIsPropagatedAndCloses() {
        final AtomicInteger closed = new AtomicInteger();
        final ShortStream source = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).onEach(v -> {
            if (v == 2) {
                throw new IllegalStateException("boom");
            }
        }).onClose(closed::incrementAndGet);

        assertEquals("boom", assertThrows(IllegalStateException.class, () -> source.asIntStream().toArray()).getMessage());
        assertEquals(1, closed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ArrayShortStream.filter / takeWhile: bulk count()/toArray()/toList() of the stage iterators (HINT S11)
    // ---------------------------------------------------------------------------------------------------------------

    private static short[] filterElementWise(final short[] a, final int from, final int to, final ShortPredicate predicate) {
        final ShortList list = new ShortList();

        for (int i = from; i < to; i++) {
            if (predicate.test(a[i])) {
                list.add(a[i]);
            }
        }

        return list.trimToSize().toArray();
    }

    private static short[] takeWhileElementWise(final short[] a, final int from, final int to, final ShortPredicate predicate) {
        final ShortList list = new ShortList();

        for (int i = from; i < to && predicate.test(a[i]); i++) {
            list.add(a[i]);
        }

        return list.trimToSize().toArray();
    }

    @Test
    public void testFilterAndTakeWhile_arrayBacked_bulkResultsEqualElementWiseResults() {
        final Random rnd = new Random(39);

        for (int round = 0; round < 400; round++) {
            final short[] a = randomShorts(rnd, round % 20 == 0 ? 200 : 30, 20);
            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));
            final int threshold = rnd.nextInt(24) - 12;
            final ShortPredicate predicate = round % 3 == 0 ? v -> v < threshold : round % 3 == 1 ? v -> (v & 1) == 0 : v -> v != threshold;

            final short[] filtered = filterElementWise(a, from, to, predicate);
            final short[] taken = takeWhileElementWise(a, from, to, predicate);

            assertArrayEquals(filtered, ShortStream.of(a, from, to).filter(predicate).toArray());
            assertEquals(ShortList.of(filtered.clone()), ShortStream.of(a, from, to).filter(predicate).toShortList());
            assertEquals(filtered.length, ShortStream.of(a, from, to).filter(predicate).count());

            assertArrayEquals(taken, ShortStream.of(a, from, to).takeWhile(predicate).toArray());
            assertEquals(ShortList.of(taken.clone()), ShortStream.of(a, from, to).takeWhile(predicate).toShortList());
            assertEquals(taken.length, ShortStream.of(a, from, to).takeWhile(predicate).count());

            // after partial iteration, with and without an element that hasNext() already fetched
            final int consumed = rnd.nextInt(4);

            for (final boolean pending : new boolean[] { false, true }) {
                for (int op = 0; op < 3; op++) {
                    for (final boolean filter : new boolean[] { true, false }) {
                        final short[] expectedAll = filter ? filtered : taken;
                        final int start = Math.min(consumed, expectedAll.length);
                        final short[] expected = Arrays.copyOfRange(expectedAll, start, expectedAll.length);
                        final ShortStream stream = filter ? ShortStream.of(a, from, to).filter(predicate) : ShortStream.of(a, from, to).takeWhile(predicate);
                        final ShortIteratorEx iter = stream.iteratorEx();

                        for (int i = 0; i < start; i++) {
                            assertEquals(expectedAll[i], iter.nextShort());
                        }

                        if (pending) {
                            assertEquals(expected.length > 0, iter.hasNext());
                        }

                        if (op == 0) {
                            assertArrayEquals(expected, iter.toArray());
                        } else if (op == 1) {
                            assertEquals(ShortList.of(expected.clone()), iter.toList());
                        } else {
                            assertEquals(expected.length, iter.count());
                        }

                        assertFalse(iter.hasNext());
                        assertEquals(0, iter.count());
                        assertEquals(0, iter.toArray().length);
                        assertTrue(iter.toList().isEmpty());
                        assertThrows(NoSuchElementException.class, iter::nextShort);
                    }
                }
            }
        }
    }

    @Test
    public void testFilterAndTakeWhile_arrayBacked_bulkOperationsCallThePredicateOncePerElementInOrder() {
        final short[] a = { 4, 1, 6, 3, 8, 9, 2 };

        for (int op = 0; op < 3; op++) {
            final ShortList tested = new ShortList();
            final ShortIteratorEx filterIter = ShortStream.of(a).filter(v -> {
                tested.add(v);
                return v % 2 == 0;
            }).iteratorEx();

            assertTrue(filterIter.hasNext()); // fetches 4
            assertEquals(ShortList.of((short) 4), tested);

            if (op == 0) {
                assertArrayEquals(new short[] { 4, 6, 8, 2 }, filterIter.toArray());
            } else if (op == 1) {
                assertEquals(ShortList.of((short) 4, (short) 6, (short) 8, (short) 2), filterIter.toList());
            } else {
                assertEquals(4, filterIter.count());
            }

            assertEquals(ShortList.of(a.clone()), tested);

            tested.clear();
            final ShortIteratorEx takeIter = ShortStream.of(a).takeWhile(v -> {
                tested.add(v);
                return v != 3;
            }).iteratorEx();

            assertEquals(4, takeIter.nextShort());

            if (op == 0) {
                assertArrayEquals(new short[] { 1, 6 }, takeIter.toArray());
            } else if (op == 1) {
                assertEquals(ShortList.of((short) 1, (short) 6), takeIter.toList());
            } else {
                assertEquals(2, takeIter.count());
            }

            // the predicate is not called again after the first element it rejected
            assertEquals(ShortList.of((short) 4, (short) 1, (short) 6, (short) 3), tested);
            assertFalse(takeIter.hasNext());
            assertEquals(4, tested.size());
        }
    }

    @Test
    public void testFilterAndTakeWhile_arrayBacked_predicateFailureConsumesOnlyTheFailingElement() {
        final short[] a = { 1, 2, 3, 4, 5, 6 };

        for (int op = 0; op < 3; op++) {
            for (final boolean filter : new boolean[] { true, false }) {
                final AtomicInteger failures = new AtomicInteger();
                final ShortPredicate predicate = v -> {
                    if (v == 3 && failures.getAndIncrement() == 0) {
                        throw new IllegalStateException("boom at 3");
                    }

                    return v != 6;
                };

                final ShortIteratorEx iter = (filter ? ShortStream.of(a).filter(predicate) : ShortStream.of(a).takeWhile(predicate)).iteratorEx();
                assertEquals(1, iter.nextShort());

                if (op == 0) {
                    assertThrows(IllegalStateException.class, iter::toArray);
                } else if (op == 1) {
                    assertThrows(IllegalStateException.class, iter::toList);
                } else {
                    assertThrows(IllegalStateException.class, iter::count);
                }

                // 2 was read by the failed call and 3 is the failing element: the retry continues with 4
                assertArrayEquals(new short[] { 4, 5 }, iter.toArray());
                assertFalse(iter.hasNext());
            }
        }

        // the stream terminal closes the stream when the predicate fails
        final AtomicInteger closed = new AtomicInteger();
        assertThrows(ArithmeticException.class, () -> ShortStream.of(a).onClose(closed::incrementAndGet).filter(v -> 10 / (v - 4) > 0).count());
        assertEquals(1, closed.get());
        assertThrows(ArithmeticException.class, () -> ShortStream.of(a).onClose(closed::incrementAndGet).takeWhile(v -> 10 / (v - 4) != 0).toArray());
        assertEquals(2, closed.get());
    }

    @Test
    public void testFilterAndTakeWhile_arrayBacked_largeResultGrowsToTheExactSize() {
        final short[] a = new short[5000];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) i;
        }

        assertArrayEquals(a, ShortStream.of(a).filter(v -> true).toArray());
        assertArrayEquals(a, ShortStream.of(a).takeWhile(v -> true).toArray());
        assertArrayEquals(Arrays.copyOfRange(a, 0, 4999), ShortStream.of(a).takeWhile(v -> v < 4999).toArray());
        assertEquals(2500, ShortStream.of(a).filter(v -> (v & 1) == 0).toShortList().size());
        assertEquals(0, ShortStream.of(a).filter(v -> false).toArray().length);
        assertEquals(0, ShortStream.of(a).takeWhile(v -> false).toArray().length);
        assertTrue(ShortStream.of(a).sorted().filter(v -> v > 10).isSorted());
        assertTrue(new ArrayShortStream(a, true, null).takeWhile(v -> v < 10).isSorted());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ArrayShortStream.boxed(): presized bulk operations (HINT S7)
    // ---------------------------------------------------------------------------------------------------------------

    private static List<Short> boxedList(final short[] a, final int fromIndex, final int toIndex) {
        final List<Short> expected = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            expected.add(a[i]);
        }

        return expected;
    }

    private static ObjIteratorEx<Short> boxedIterator(final short[] a, final int fromIndex, final int toIndex) {
        return new ArrayShortStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    @Test
    public void testBoxed_arrayBacked_terminalOperationsMatchTheArrayRange() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final short[] a = randomShorts(rnd, 40, 2000);
            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));
            final List<Short> expected = boxedList(a, from, to);

            assertEquals(expected, new ArrayShortStream(a, from, to).boxed().toList());
            assertArrayEquals(expected.toArray(), new ArrayShortStream(a, from, to).boxed().toArray());
            assertArrayEquals(expected.toArray(new Short[0]), new ArrayShortStream(a, from, to).boxed().toArray(Short[]::new));
            assertEquals(expected.size(), new ArrayShortStream(a, from, to).boxed().count());

            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(6);
            final List<Short> window = expected.subList(Math.min(skip, expected.size()), Math.min(skip + limit, expected.size()));

            assertEquals(window, new ArrayShortStream(a, from, to).boxed().skip(skip).limit(limit).toList());
            assertEquals(Math.max(0, expected.size() - skip), new ArrayShortStream(a, from, to).boxed().skip(skip).count());
            assertEquals(expected.stream().mapToLong(Short::longValue).sum(), new ArrayShortStream(a, from, to).boxed().mapToLong(Short::longValue).sum());
        }
    }

    @Test
    public void testBoxed_arrayBacked_emptyStream() {
        assertTrue(ShortStream.of(new short[0]).boxed().toList().isEmpty());
        assertEquals(0, ShortStream.of(new short[] { 1, 2, 3 }, 2, 2).boxed().toArray().length);
        assertEquals(0, ShortStream.empty().boxed().count());
        assertFalse(ShortStream.of(new short[0]).boxed().first().isPresent());
    }

    @Test
    public void testBoxed_arrayBacked_iteratorStepByStepAndBulkAfterPartialTraversal() {
        ObjIteratorEx<Short> iter = boxedIterator(new short[] { 9, 1, 2, 3, 9 }, 1, 4);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals((short) 1, iter.next());
        assertEquals((short) 2, iter.next()); // next() without hasNext()
        assertTrue(iter.hasNext());
        assertEquals((short) 3, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);

        final short[] a = { 10, 11, 12, 13, 14, 15, 16 };

        iter = boxedIterator(a, 0, a.length);
        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals((short) 10, iter.next());
        iter.advance(0);
        iter.advance(-5);
        iter.advance(2);
        assertEquals((short) 13, iter.next());
        assertEquals(Arrays.asList((short) 14, (short) 15, (short) 16), iter.toList());
        assertFalse(iter.hasNext());
        assertTrue(iter.toList().isEmpty());

        iter = boxedIterator(a, 1, 6);
        assertEquals((short) 11, iter.next());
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
        assertEquals((short) 12, iter.next());
        assertArrayEquals(new Object[] { (short) 13, (short) 14 }, iter.toArray());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testBoxed_arrayBacked_iteratorToArrayIntoGivenArray() {
        final short[] a = { 1, 2, 3, 4 };

        // larger array: reused and null-terminated, the rest is left untouched (Collection.toArray(T[]) contract)
        final Short[] big = { -1, -1, -1, -1, -1, -1 };
        ObjIteratorEx<Short> iter = boxedIterator(a, 1, 4);
        assertSame(big, iter.toArray(big));
        assertArrayEquals(new Short[] { 2, 3, 4, null, -1, -1 }, big);
        assertFalse(iter.hasNext());

        // exact size: reused
        final Short[] exact = new Short[3];
        assertSame(exact, boxedIterator(a, 1, 4).toArray(exact));
        assertArrayEquals(new Short[] { 2, 3, 4 }, exact);

        // too small: a new array of the same component type
        final Number[] small = new Number[1];
        final Number[] out = boxedIterator(a, 0, 4).toArray(small);
        assertEquals(Number[].class, out.getClass());
        assertArrayEquals(new Number[] { (short) 1, (short) 2, (short) 3, (short) 4 }, out);
        assertNull(small[0]);

        // after partial traversal
        iter = boxedIterator(a, 0, 4);
        iter.next();
        assertArrayEquals(new Short[] { 2, 3, 4 }, iter.toArray(new Short[0]));

        // exhausted: only the terminator is written
        final Short[] rest = { 7, 7 };
        assertSame(rest, iter.toArray(rest));
        assertArrayEquals(new Short[] { null, 7 }, rest);

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 4).toArray((Short[]) null));

        assertThrows(ArrayStoreException.class, () -> boxedIterator(a, 0, 2).toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(a, 0, 2).toArray(new String[5]));
        assertThrows(ArrayStoreException.class, () -> ShortStream.of((short) 1, (short) 2).boxed().toArray(String[]::new));
    }

    @Test
    public void testBoxed_arrayBacked_keepsSortedStateAndCloseHandlers() {
        final Stream<Short> sorted = new ArrayShortStream(new short[] { 1, 2, 3 }, true, null).boxed();
        assertTrue(sorted.isSorted());
        assertNotNull(sorted.comparator());
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), sorted.sorted().toList());

        final Stream<Short> unsorted = new ArrayShortStream(new short[] { 3, 1, 2 }).boxed();
        assertFalse(unsorted.isSorted());
        assertNull(unsorted.comparator());
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), unsorted.sorted().toList());

        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), ShortStream.of((short) 3, (short) 1, (short) 2).sorted().boxed().toList());

        final AtomicInteger closed = new AtomicInteger();
        assertEquals(Arrays.asList((short) 3, (short) 1), ShortStream.of((short) 3, (short) 1).onClose(closed::incrementAndGet).boxed().toList());
        assertEquals(1, closed.get());

        try (Stream<Short> s = ShortStream.of((short) 3, (short) 1).onClose(closed::incrementAndGet).boxed()) {
            assertEquals((short) 3, s.iterator().next());
        }

        assertEquals(2, closed.get());
        assertThrows(IllegalStateException.class, () -> {
            final ShortStream s = ShortStream.of((short) 1);
            s.close();
            s.boxed();
        });
    }

    @Test
    public void testBoxed_arrayBacked_parallelStreamIsUnaffected() {
        final short[] a = new short[300];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (i - 150);
        }

        final List<Short> result = ShortStream.of(a).parallel(3).boxed().toList();
        assertEquals(a.length, result.size());
        assertTrue(result.containsAll(boxedList(a, 0, a.length)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // HINT S13 / S14 (as g27 for the long streams): appendIfEmpty emptiness probe; sequential flat-family stages
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends ShortIterator {
        private final short[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final short... values) {
            this.values = values;
            this.triggerAt = triggerAt;
        }

        @Override
        public boolean hasNext() {
            if (cursor == triggerAt && !triggered) {
                triggered = true;
                onReach.run();
            }

            return cursor < values.length;
        }

        @Override
        public short nextShort() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    /** An endless source of the same value that reports (through {@code started}) when it has been read 1000 times. */
    private static final class EndlessSource extends ShortIterator {
        private final CountDownLatch started = new CountDownLatch(1);
        private long pulls = 0;

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public short nextShort() {
            if (++pulls == 1000) {
                started.countDown();
            }

            return 7;
        }
    }

    /** A two-element list whose isEmpty() (or iterator(), when {@code closeInIterator}) runs {@code action} first. */
    private static final class TriggerList<T> extends AbstractList<T> {
        private final T element;
        private final boolean closeInIterator;
        private Runnable action;
        private int iteratorCalls = 0;
        private int hasNextCalls = 0;

        TriggerList(final T element, final boolean closeInIterator) {
            this.element = element;
            this.closeInIterator = closeInIterator;
        }

        @Override
        public boolean isEmpty() {
            if (!closeInIterator) {
                action.run();
            }

            return false;
        }

        @Override
        public Iterator<T> iterator() {
            iteratorCalls++;

            if (closeInIterator) {
                action.run();
            }

            final Iterator<T> iter = super.iterator();

            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    hasNextCalls++;
                    return iter.hasNext();
                }

                @Override
                public T next() {
                    return iter.next();
                }
            };
        }

        @Override
        public T get(final int index) {
            return element;
        }

        @Override
        public int size() {
            return 2;
        }
    }

    private static short[] drain(final ShortIterator iter) {
        final ShortList result = new ShortList();

        while (iter.hasNext()) {
            result.add(iter.nextShort());
        }

        return result.trimToSize().toArray();
    }

    private static <T> List<T> drain(final Iterator<T> iter) {
        final List<T> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        return result;
    }

    private static final short[] ONE_TO_FOUR = { 1, 2, 3, 4 };

    // ---- S14 (a): nothing is read from the source after an upstream hasNext() closed the stream ----

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, ONE_TO_FOUR);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final ShortStream stream = ShortStream.of(source).flatMapArray(value -> {
            mapperCalls.incrementAndGet();
            return new short[] { value, (short) -value };
        });
        source.onReach = stream::close;

        assertArrayEquals(new short[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, ONE_TO_FOUR);
        final ShortStream stream = ShortStream.of(source).flatmap(value -> Arrays.asList(value, (short) -value));
        source.onReach = stream::close;

        assertArrayEquals(new short[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, ONE_TO_FOUR);
        final Stream<String> stream = ShortStream.of(source).flatmapToObj(value -> Arrays.asList("a" + value, "b" + value));
        source.onReach = stream::close;

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, ONE_TO_FOUR);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = ShortStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "a" + value, "b" + value };
        });
        source.onReach = stream::close;

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // ---- S14 (b): the mapped collection's isEmpty() / iterator() may close the stream ----

    @Test
    public void testFlatmap_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<Short> mapped = new TriggerList<>((short) 5, false);
        final ShortStream stream = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new short[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Short> mapped = new TriggerList<>((short) 5, true);
        final ShortStream stream = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new short[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    // ---- S13: appendIfEmpty ----

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ShortStream stream = ShortStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ShortStream.of((short) 9);
        });
        source.onReach = stream::close;

        final ShortIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextShort);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<ShortIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final ShortIterator source = new ShortIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public short nextShort() {
                throw new NoSuchElementException();
            }
        };

        final ShortStream stream = ShortStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return ShortStream.of((short) (100 + call)).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(new short[] { 101 }, drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertArrayEquals(new short[] { 1, 2 }, ShortStream.of(ShortIterator.of((short) 1, (short) 2)).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ShortStream.of((short) 9);
        }).toArray());
        assertEquals(0, supplierCalls.get());

        final AtomicInteger fallbackCloses = new AtomicInteger();

        assertArrayEquals(new short[] { 9 }, ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ShortStream.of((short) 9).onClose(fallbackCloses::incrementAndGet);
        }).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbackCloses.get());

        assertEquals(0, ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> null).count());
        assertEquals(3, ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.of((short) 4, (short) 5, (short) 6)).skip(0).count());
        assertArrayEquals(new short[] { 6 },
                ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.of((short) 4, (short) 5, (short) 6)).skip(2).toArray());

        // the supplier's failure is cached and rethrown; the supplier runs once
        final AtomicInteger failingCalls = new AtomicInteger();
        final ShortStream failing = ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("boom");
        });
        final ShortIteratorEx iter = failing.iteratorEx();

        assertSame(assertThrows(IllegalArgumentException.class, iter::hasNext), assertThrows(IllegalArgumentException.class, iter::hasNext));
        assertEquals(1, failingCalls.get());
        failing.close();

        // closed before the first traversal call: neither the source nor the supplier is asked
        final TriggerSource untouched = new TriggerSource(0, (short) 1, (short) 2);
        untouched.onReach = () -> {
            throw new AssertionError("source polled after close");
        };
        final ShortStream closedEarly = ShortStream.of(untouched).appendIfEmpty(() -> {
            throw new AssertionError("supplier asked after close");
        });
        final ShortIteratorEx closedIter = closedEarly.iteratorEx();
        closedEarly.close();

        assertFalse(closedIter.hasNext());
    }

    // ---- S14 (c): a close from another thread stops a flat-family scan that emits nothing ----

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertScanStopsOnCloseFromAnotherThread(final Function<ShortStream, S> stage,
            final Function<S, Iterator<?>> iteratorOf) throws InterruptedException {
        final EndlessSource source = new EndlessSource();
        final S stream = stage.apply(ShortStream.of(source));
        final Iterator<?> iter = iteratorOf.apply(stream);
        final AtomicReference<Object> outcome = new AtomicReference<>();

        final Thread producer = new Thread(() -> {
            try {
                // every mapped result is empty, so the first hasNext() scans the endless source without emitting
                while (iter.hasNext()) {
                    iter.next();
                }

                outcome.set(Boolean.TRUE);
            } catch (final Throwable e) {
                outcome.set(e);
            }
        }, "G39-scan");

        producer.setDaemon(true);
        producer.start();

        assertTrue(source.started.await(20, TimeUnit.SECONDS), "the scan did not start");

        stream.close();
        producer.join(TimeUnit.SECONDS.toMillis(20));

        assertFalse(producer.isAlive(), "the scan did not notice the close");
        assertEquals(Boolean.TRUE, outcome.get());
    }

    @Test
    public void testFlatmap_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmap(value -> Collections.<Short> emptyList()), ShortStream::iteratorEx);
    }

    // deep review 2026-11-30 G39 (stop-flag standard): this stage is NOT hardened (every form of the volatile check slowed
    // its emitting path), so it stops here through its plain closed flag only, which this cold scan still reads on
    // every pull (as on the unchanged base). The test stays as a regression test of that path.
    @Test
    public void testFlatMapArray_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final short[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArray(value -> empty), ShortStream::iteratorEx);
    }

    @Test
    public void testFlatmapToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmapToObj(value -> Collections.<String> emptyList()), Stream::iteratorEx);
    }

    // deep review 2026-11-30 G39 (stop-flag standard): this stage is NOT hardened (every form of the volatile check slowed
    // its emitting path), so it stops here through its plain closed flag only, which this cold scan still reads on
    // every pull (as on the unchanged base). The test stays as a regression test of that path.
    @Test
    public void testFlatMapArrayToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final String[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArrayToObj(value -> empty), Stream::iteratorEx);
    }

    /** {@code runLength} copies of 1, then one 2, {@code runLength} copies of 2 and one 3. */
    private static short[] runs(final int runLength) {
        final short[] a = new short[2 * runLength + 2];
        Arrays.fill(a, 0, runLength, (short) 1);
        Arrays.fill(a, runLength, 2 * runLength + 1, (short) 2);
        a[2 * runLength + 1] = 3;
        return a;
    }

    @Test
    public void testFlatMapFamily_longRunsOfEmptyResultsAcrossScanChecks() {
        for (final int runLength : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final short[] source = runs(runLength); // only the single 3 at the end is mapped to something
            final String message = "run " + runLength;

            assertArrayEquals(new short[] { 3, 3 },
                    ShortStream.of(ShortIterator.of(source))
                            .flatmap(value -> value == 3 ? Arrays.asList((short) 3, (short) 3) : Collections.<Short> emptyList())
                            .toArray(),
                    message);
            assertArrayEquals(new short[] { 3, 3 },
                    ShortStream.of(ShortIterator.of(source)).flatMapArray(value -> value == 3 ? new short[] { 3, 3 } : null).toArray(), message);
            assertEquals(Arrays.asList("x", "y"),
                    ShortStream.of(ShortIterator.of(source))
                            .flatmapToObj(value -> value == 3 ? Arrays.asList("x", "y") : Collections.<String> emptyList())
                            .toList(),
                    message);
            assertEquals(Arrays.asList("x", "y"),
                    ShortStream.of(ShortIterator.of(source)).flatMapArrayToObj(value -> value == 3 ? new String[] { "x", "y" } : new String[0]).toList(),
                    message);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, ShortStream.of(ShortIterator.of(source)).flatMapArray(value -> null).count(), message);
            assertEquals(0, ShortStream.of(ShortIterator.of(source)).flatMapArrayToObj(value -> (String[]) null).count(), message);
        }
    }

    @Test
    public void testTouchedFlatStages_regularResultsAndCloseInTheSameThread() {
        final short[] source = { 3, 1, 3, 2, 1, 0 };

        assertArrayEquals(new short[] { 3, 3, 3, 3, 2, 2 },
                ShortStream.of(ShortIterator.of(source))
                        .flatmap(value -> value >= 2 ? Arrays.asList(value, value) : (value == 1 ? null : new ArrayList<Short>()))
                        .toArray());
        assertArrayEquals(new short[] { 3, 3, 3, 3, 2, 2 },
                ShortStream.of(ShortIterator.of(source))
                        .flatMapArray(value -> value >= 2 ? new short[] { value, value } : (value == 1 ? null : new short[0]))
                        .toArray());
        assertEquals(Arrays.asList("3", "3", "2"),
                ShortStream.of(ShortIterator.of(source)).flatmapToObj(value -> value >= 2 ? Arrays.asList(String.valueOf(value)) : null).toList());
        assertEquals(Arrays.asList("3", "3", "2"),
                ShortStream.of(ShortIterator.of(source)).flatMapArrayToObj(value -> value >= 2 ? new String[] { String.valueOf(value) } : null).toList());

        // an iterator obtained before close() reports no further elements, as before
        final ShortStream flatMapArray = ShortStream.of(ShortIterator.of((short) 1, (short) 2)).flatMapArray(value -> new short[] { value, value });
        final ShortIteratorEx flatMapArrayIter = flatMapArray.iteratorEx();
        assertEquals(1, flatMapArrayIter.nextShort());
        flatMapArray.close();
        assertFalse(flatMapArrayIter.hasNext());
        assertThrows(NoSuchElementException.class, flatMapArrayIter::nextShort);

        final ShortStream flatmap = ShortStream.of(ShortIterator.of((short) 1, (short) 2)).flatmap(value -> Arrays.asList(value, value));
        final ShortIteratorEx flatmapIter = flatmap.iteratorEx();
        assertEquals(1, flatmapIter.nextShort());
        flatmap.close();
        assertFalse(flatmapIter.hasNext());
        assertThrows(NoSuchElementException.class, flatmapIter::nextShort);

        final Stream<String> toObj = ShortStream.of(ShortIterator.of((short) 1, (short) 2)).flatMapArrayToObj(value -> new String[] { "a", "b" });
        final Iterator<String> toObjIter = toObj.iteratorEx();
        assertEquals("a", toObjIter.next());
        toObj.close();
        assertFalse(toObjIter.hasNext());
        assertThrows(NoSuchElementException.class, toObjIter::next);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // HINT S17 - S20 (as g45 for the byte streams)
    // ---------------------------------------------------------------------------------------------------------------

    /** A plain ShortIterator (no bulk operations, not a ShortIteratorEx) over the given values. */
    private static ShortIterator plain(final short... values) {
        return new ShortIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public short nextShort() {
                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return values[cursor++];
            }
        };
    }

    private static short[] shorts(final int... values) {
        final short[] a = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (short) values[i];
        }

        return a;
    }

    private static short[] randomSmallShorts(final Random rnd, final int len) {
        final short[] a = new short[len];

        for (int i = 0; i < len; i++) {
            a[i] = (short) (rnd.nextInt(256) - 128);
        }

        return a;
    }

    // ---- S18: bulk count()/toList() of IteratorShortStream.filter / takeWhile ----

    @Test
    public void testIteratorFilterAndTakeWhile_bulkResultsEqualElementWiseResults() {
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ShortStream.of(plain(Arrays.copyOfRange(source, 2, 2 + len))));
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ShortStream.of(ShortIterator.of(source, 2, 2 + len)));
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ShortStream.of(source, 2, 2 + len)); // array-backed (S11)
    }

    private static void assertFilterAndTakeWhileBulkResultsEqualElementWiseResults(final java.util.function.BiFunction<short[], Integer, ShortStream> factory) {
        final Random rnd = new Random(20261130L);

        for (int round = 0; round < 300; round++) {
            final int len = round < 20 ? round : rnd.nextInt(80);
            final short[] source = randomSmallShorts(rnd, len + 4);
            final int threshold = rnd.nextInt(256) - 128;
            final ShortPredicate predicate = value -> value < threshold;
            final int consumed = rnd.nextInt(4);
            final boolean peek = rnd.nextBoolean();

            for (int stage = 0; stage < 2; stage++) {
                final int which = stage;
                final Function<ShortStream, ShortStream> op = s -> which == 0 ? s.filter(predicate) : s.takeWhile(predicate);
                final String message = "round " + round + " stage " + stage;

                // the expected remainder after 'consumed' next calls, element by element
                final ShortIteratorEx expectedIter = op.apply(factory.apply(source, len)).iteratorEx();

                for (int i = 0; i < consumed && expectedIter.hasNext(); i++) {
                    expectedIter.nextShort();
                }

                final short[] expected = drain(expectedIter);

                for (int bulk = 0; bulk < 3; bulk++) {
                    final ShortIteratorEx iter = op.apply(factory.apply(source, len)).iteratorEx();

                    for (int i = 0; i < consumed && iter.hasNext(); i++) {
                        iter.nextShort();
                    }

                    if (peek) {
                        iter.hasNext(); // one element may now be buffered: the bulk operations must not lose it
                    }

                    if (bulk == 0) {
                        assertEquals(expected.length, iter.count(), message);
                    } else if (bulk == 1) {
                        assertArrayEquals(expected, iter.toArray(), message);
                    } else {
                        assertArrayEquals(expected, iter.toList().toArray(), message);
                    }

                    assertFalse(iter.hasNext(), message);
                    assertEquals(0, iter.count(), message);
                    assertEquals(0, iter.toArray().length, message);
                    assertThrows(NoSuchElementException.class, iter::nextShort, message);
                }

                // through the public terminals as well
                assertEquals(expected.length, op.apply(factory.apply(source, len)).skip(consumed).count(), message);
                assertArrayEquals(expected, op.apply(factory.apply(source, len)).skip(consumed).toArray(), message);
                assertArrayEquals(expected, op.apply(factory.apply(source, len)).skip(consumed).toShortList().toArray(), message);
            }
        }
    }

    @Test
    public void testIteratorFilterAndTakeWhile_bulkOperationsCallThePredicateOncePerElementInOrder() {
        final short[] source = shorts(5, 1, 6, 2, 7, 3);

        final ShortList seenByFilter = new ShortList();
        assertArrayEquals(shorts(5, 6, 7), ShortStream.of(plain(source)).filter(value -> {
            seenByFilter.add(value);
            return value > 4;
        }).toArray());
        assertArrayEquals(source, seenByFilter.toArray());

        final ShortList seenByTakeWhile = new ShortList();
        final TriggerSource counted = new TriggerSource(0, shorts(1, 2, 3, 9, 1, 2));
        counted.onReach = () -> {
        };
        assertEquals(3, ShortStream.of(counted).takeWhile(value -> {
            seenByTakeWhile.add(value);
            return value < 5;
        }).count());
        assertArrayEquals(shorts(1, 2, 3, 9), seenByTakeWhile.toArray()); // nothing is tested after the first failing element
        assertEquals(4, counted.readsAfterTrigger); // and nothing more is read from the source

        // a takeWhile that ended is not restarted by a later bulk call
        final ShortIteratorEx ended = ShortStream.of(plain(shorts(1, 9, 1, 1))).takeWhile(value -> value < 5).iteratorEx();
        assertEquals(1, ended.count());
        assertEquals(0, ended.count());
        assertEquals(0, ended.toArray().length);
        assertEquals(0, ended.toList().size());
        assertFalse(ended.hasNext());
    }

    @Test
    public void testIteratorFilterAndTakeWhile_predicateFailureInBulkOperationConsumesOnlyTheFailingElement() {
        final short[] source = shorts(1, 2, 3, 4, 5, 6);

        for (int stage = 0; stage < 2; stage++) {
            for (int bulk = 0; bulk < 3; bulk++) {
                final AtomicBoolean fail = new AtomicBoolean(true);
                final ShortPredicate predicate = value -> {
                    if (value == 3 && fail.getAndSet(false)) {
                        throw new IllegalStateException("boom");
                    }

                    return true;
                };
                final ShortStream origin = ShortStream.of(plain(source));
                final ShortIteratorEx iter = (stage == 0 ? origin.filter(predicate) : origin.takeWhile(predicate)).iteratorEx();

                if (bulk == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else if (bulk == 1) {
                    assertThrows(IllegalStateException.class, iter::toArray);
                } else {
                    assertThrows(IllegalStateException.class, iter::toList);
                }

                // as with the element-wise loops: the failing element is consumed, the rest is still there
                assertArrayEquals(shorts(4, 5, 6), iter.toArray());
            }
        }
    }

    // ---- S17: ArrayShortStream.dropWhile(..) bulk advance ----

    @Test
    public void testArrayDropWhile_advanceSkipsWithoutChangingResults() {
        final Random rnd = new Random(17L);

        for (int round = 0; round < 300; round++) {
            final int len = round < 12 ? round : rnd.nextInt(60);
            final short[] source = randomSmallShorts(rnd, len + 3);
            final int threshold = rnd.nextInt(256) - 128;
            final ShortPredicate predicate = value -> value < threshold;
            final String message = "round " + round;

            int from = 1;

            while (from < 1 + len && source[from] < threshold) {
                from++;
            }

            final short[] kept = Arrays.copyOfRange(source, from, 1 + len);

            for (final int n : new int[] { 0, 1, 2, kept.length - 1, kept.length, kept.length + 1, 1000 }) {
                if (n < 0) {
                    continue;
                }

                final short[] expected = Arrays.copyOfRange(kept, Math.min(n, kept.length), kept.length);

                assertArrayEquals(expected, ShortStream.of(source, 1, 1 + len).dropWhile(predicate).skip(n).toArray(), message);
                assertEquals(expected.length, ShortStream.of(source, 1, 1 + len).dropWhile(predicate).skip(n).count(), message);

                // on the iterator: advance before and after a hasNext() that buffered the first kept element
                for (int peek = 0; peek < 2; peek++) {
                    final ShortIteratorEx iter = ShortStream.of(source, 1, 1 + len).dropWhile(predicate).iteratorEx();

                    if (peek == 1) {
                        iter.hasNext();
                    }

                    iter.advance(n);
                    assertArrayEquals(expected, drain(iter), message);
                    iter.advance(5); // no-op at the end
                    assertFalse(iter.hasNext(), message);
                }
            }

            // step(..) uses the bulk advance for its gaps
            final ShortList stepped = new ShortList();

            for (int i = 0; i < kept.length; i += 3) {
                stepped.add(kept[i]);
            }

            assertArrayEquals(stepped.toArray(), ShortStream.of(source, 1, 1 + len).dropWhile(predicate).step(3).toArray(), message);
        }
    }

    @Test
    public void testArrayDropWhile_advanceRunsThePredicateOnlyForThePrefix() {
        final ShortList tested = new ShortList();
        final ShortIteratorEx iter = ShortStream.of(shorts(1, 2, 9, 1, 2, 3, 4)).dropWhile(value -> {
            tested.add(value);
            return value < 5;
        }).iteratorEx();

        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(-1);
        iter.advance(0);
        assertEquals(0, tested.size()); // advance(n <= 0) does not start the stage

        iter.advance(2);
        assertArrayEquals(shorts(1, 2, 9), tested.toArray());
        assertEquals(2, iter.nextShort());
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertArrayEquals(shorts(1, 2, 9), tested.toArray());

        // a predicate that fails during the drop phase: the failing element is consumed (as without advance), and the
        // retried advance still skips n elements of the output
        final AtomicBoolean fail = new AtomicBoolean(true);
        final ShortIteratorEx failing = ShortStream.of(shorts(1, 2, 9, 7, 8)).dropWhile(value -> {
            if (value == 2 && fail.getAndSet(false)) {
                throw new IllegalStateException("boom");
            }

            return value < 5;
        }).iteratorEx();

        assertThrows(IllegalStateException.class, () -> failing.advance(1));
        failing.advance(1);
        assertArrayEquals(shorts(7, 8), drain(failing));
    }

    // ---- S19: intersection(..) once nothing can match any more ----

    /** A bulk-capable source that counts the elements read one by one and the bulk advances. */
    private static final class CountingBulkSource extends ShortIteratorEx {
        private final short[] values;
        private int cursor = 0;
        private int singleReads = 0;
        private int bulkAdvances = 0;

        CountingBulkSource(final short... values) {
            this.values = values;
        }

        @Override
        public boolean hasNext() {
            return cursor < values.length;
        }

        @Override
        public short nextShort() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            singleReads++;
            return values[cursor++];
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n > 0 && cursor < values.length) {
                bulkAdvances++;
                cursor = n < values.length - cursor ? cursor + (int) n : values.length;
            }
        }
    }

    @Test
    public void testIntersection_restOfTheSourceIsSkippedInBulkOnceNothingCanMatch() {
        final CountingBulkSource source = new CountingBulkSource(shorts(4, 5, 4, 6, 7, 8, 9));
        assertArrayEquals(shorts(4, 5), new IteratorShortStream(source).intersection(Arrays.asList((short) 5, (short) 4)).toArray());
        assertEquals(2, source.singleReads); // the two matches; the other five elements are skipped by one advance
        assertEquals(1, source.bulkAdvances);
        assertFalse(source.hasNext()); // the source is still consumed completely, as before

        // nothing to match at all: no element is read one by one
        for (final java.util.Collection<?> none : Arrays.asList(new ArrayList<Short>(), null, Arrays.asList(4, "5", 6L), new Multiset<Short>())) {
            final CountingBulkSource untouched = new CountingBulkSource(shorts(4, 5, 6));
            assertEquals(0, new IteratorShortStream(untouched).intersection(none).count());
            assertEquals(0, untouched.singleReads);
            assertFalse(untouched.hasNext());
        }

        // the iterator contract after the bulk skip
        final CountingBulkSource third = new CountingBulkSource(shorts(1, 2, 3));
        final ShortIteratorEx iter = new IteratorShortStream(third).intersection(Arrays.asList((short) 1)).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(1, iter.nextShort());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextShort);
        assertEquals(1, third.singleReads);
    }

    @Test
    public void testIntersection_upstreamCallbacksStillRunForEveryElement() {
        final short[] source = shorts(4, 5, 4, 6, 7, 8, 9);

        for (int kind = 0; kind < 2; kind++) {
            final ShortList seen = new ShortList();
            final ShortStream origin = kind == 0 ? ShortStream.of(source) : ShortStream.of(plain(source));

            assertArrayEquals(shorts(4), origin.onEach(seen::add).intersection(Arrays.asList((short) 4)).toArray());
            assertArrayEquals(source, seen.toArray()); // onEach has no bulk advance: every element is still read and reported

            final AtomicInteger mapped = new AtomicInteger();
            final ShortStream origin2 = kind == 0 ? ShortStream.of(source) : ShortStream.of(plain(source));

            assertEquals(0, origin2.map(value -> {
                mapped.incrementAndGet();
                return value;
            }).intersection(new ArrayList<Short>()).count());
            assertEquals(source.length, mapped.get());
        }
    }

    @Test
    public void testIntersection_resultsMatchTheMultisetDefinition() {
        final Random rnd = new Random(19L);

        for (int round = 0; round < 500; round++) {
            final short[] source = new short[rnd.nextInt(30)];
            final List<Short> other = new ArrayList<>();

            for (int i = 0; i < source.length; i++) {
                source[i] = (short) (rnd.nextInt(6) - 3);
            }

            for (int i = 0, n = rnd.nextInt(8); i < n; i++) {
                other.add((short) (rnd.nextInt(6) - 3));
            }

            final List<Short> remaining = new ArrayList<>(other);
            final ShortList expected = new ShortList();

            for (final short value : source) {
                if (remaining.remove((Short) value)) {
                    expected.add(value);
                }
            }

            final String message = "round " + round;

            assertArrayEquals(expected.toArray(), ShortStream.of(source).intersection(other).toArray(), message);
            assertArrayEquals(expected.toArray(), ShortStream.of(plain(source)).intersection(Multiset.create(other)).toArray(), message);
            assertEquals(expected.size(), ShortStream.of(source).intersection(other).count(), message);
            assertArrayEquals(Arrays.copyOfRange(expected.toArray(), Math.min(1, expected.size()), expected.size()),
                    ShortStream.of(source).intersection(other).skip(1).toArray(), message);
        }
    }

    // ---- S20: cycled(rounds) after a failed bulk drain of the first round ----

    /** The shorts 0 .. size-1; the read of the element {@code failAt} fails once. */
    private static ShortIterator failingOnce(final int size, final int failAt) {
        return new ShortIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public short nextShort() {
                if (cursor >= size) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (short) cursor++;
            }
        };
    }

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (ShortStream stream = ShortStream.of(failingOnce(5, 2)).cycled(3)) {
            final ShortIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(shorts(0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4), iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (ShortStream stream = ShortStream.of(failingOnce(5, 3)).cycled(3)) {
            final ShortIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextShort());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (ShortStream stream = ShortStream.of(failingOnce(4, 2)).cycled(2)) {
            final ShortIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextShort());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            assertArrayEquals(shorts(1, 2, 3, 0, 1, 2, 3), drain(iter));
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (ShortStream stream = ShortStream.of(failingOnce(4, 3)).cycled(3)) {
            final ShortIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(shorts(2, 3, 0, 1, 2, 3, 0, 1, 2, 3), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final ShortIterator source = new ShortIterator() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public short nextShort() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (short) cursor++;
            }
        };

        try (ShortStream stream = ShortStream.of(source).cycled(2)) {
            final ShortIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(shorts(0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_bulkOperationsWithoutFailure() {
        assertArrayEquals(shorts(1, 2, 3, 1, 2, 3), ShortStream.of(plain(shorts(1, 2, 3))).cycled(2).toArray());
        assertEquals(9, ShortStream.of(plain(shorts(1, 2, 3))).cycled(3).count());
        assertArrayEquals(shorts(3, 1, 2, 3), ShortStream.of(plain(shorts(1, 2, 3))).cycled(2).skip(2).toArray());
        assertEquals(0, ShortStream.of(plain()).cycled(4).count());
        // a terminal that fails closes the stream as before
        final ShortStream failing = ShortStream.of(failingOnce(5, 2)).cycled(3);
        assertThrows(IllegalStateException.class, failing::toArray);
        assertThrows(IllegalStateException.class, failing::count);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // measurements (not part of the unit suite)
    // ---------------------------------------------------------------------------------------------------------------

    private static volatile Object sink;

    private static long allocatedBytesPerCall(final Supplier<Object> task, final int reps) {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long id = Thread.currentThread().getId();

        for (int i = 0; i < reps; i++) {
            sink = task.get();
        }

        final long before = mx.getThreadAllocatedBytes(id);

        for (int i = 0; i < reps; i++) {
            sink = task.get();
        }

        return (mx.getThreadAllocatedBytes(id) - before) / reps;
    }

    private static long medianNanosPerCall(final Supplier<Object> task, final int reps) {
        for (int i = 0; i < reps * 3; i++) {
            sink = task.get();
        }

        final long[] times = new long[7];

        for (int run = 0; run < times.length; run++) {
            final long start = System.nanoTime();

            for (int i = 0; i < reps; i++) {
                sink = task.get();
            }

            times[run] = (System.nanoTime() - start) / reps;
        }

        Arrays.sort(times);
        return times[times.length / 2];
    }

    @Test
    @Tag("slow-test")
    public void measureBulkOperations() {
        final Random rnd = new Random(7);
        final short[] a = new short[1_000_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) rnd.nextInt();
        }

        final List<String> names = new ArrayList<>();
        final List<Supplier<Object>> tasks = new ArrayList<>();

        names.add("iterator.asIntStream().toArray()");
        tasks.add(() -> new IteratorShortStream(ShortIterator.of(a)).asIntStream().toArray());
        names.add("array.map(..).asIntStream().toArray()");
        tasks.add(() -> ShortStream.of(a).map(v -> (short) (v + 1)).asIntStream().toArray());
        names.add("array.sorted().asIntStream().toArray()");
        tasks.add(() -> ShortStream.of(a).sorted().asIntStream().toArray());
        names.add("array.filter(50%).count()");
        tasks.add(() -> ShortStream.of(a).filter(v -> (v & 1) == 0).count());
        names.add("array.filter(50%).toArray()");
        tasks.add(() -> ShortStream.of(a).filter(v -> (v & 1) == 0).toArray());
        names.add("array.takeWhile(all).count()");
        tasks.add(() -> ShortStream.of(a).takeWhile(v -> true).count());
        names.add("array.takeWhile(all).toArray()");
        tasks.add(() -> ShortStream.of(a).takeWhile(v -> true).toArray());
        names.add("array.boxed().toList()");
        tasks.add(() -> ShortStream.of(a).boxed().toList());
        names.add("array.boxed().toArray(Short[]::new)");
        tasks.add(() -> ShortStream.of(a).boxed().toArray(Short[]::new));

        for (int i = 0; i < tasks.size(); i++) {
            System.out.println(String.format("G39 %-40s median %,12d ns/op   alloc %,12d B/op", names.get(i), medianNanosPerCall(tasks.get(i), 5),
                    allocatedBytesPerCall(tasks.get(i), 5)));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // deep review 2026-11-30 G39 (stop-flag standard): the scan loops of distinct() and top(..) read a stop flag
    // that is visible to the scanning thread when the stream is closed from another thread; the results and the close on
    // the scanning thread are as before. Ported from the Int family (g22, DeepReview20261130G22Test).
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * An endless source of the value 1. It counts its pulls, signals once a scan is well under way, and can be
     * ended by the test's cleanup so that a scan which missed the close does not spin forever.
     */
    private static final class StopFlagEndlessOnes extends ShortIterator {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public short nextShort() {
            if (pulls.incrementAndGet() == 1000) {
                scanning.countDown();
            }

            return 1;
        }
    }

    private static void assertStopFlagScanStopsOnCloseFromAnotherThread(final Function<StopFlagEndlessOnes, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> pipeline,
            final int elementsToTakeFirst) throws InterruptedException {
        final StopFlagEndlessOnes source = new StopFlagEndlessOnes();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = pipeline.apply(source);

        try {
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                iter.next();
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext()); // scans the endless source without finding anything to emit
                } catch (final Throwable e) {
                    outcome.set(e);
                }
            });
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(30, TimeUnit.SECONDS), "the scan did not start");

            stream.close();
            scanner.join(30_000);

            assertFalse(scanner.isAlive(), "the scanning hasNext() did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get());

            final long pullsWhenStopped = source.pulls.get();
            assertFalse(iter.hasNext());
            assertEquals(pullsWhenStopped, source.pulls.get(), "the source was read again after the close");
        } finally {
            source.ended = true;
            stream.close();
        }
    }

    private static short[] stopFlagVals(final int... values) {
        final short[] a = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (short) values[i];
        }

        return a;
    }

    /** n copies of value. */
    private static short[] stopFlagRepeat(final int value, final int n) {
        final short[] a = new short[n];
        Arrays.fill(a, (short) value);
        return a;
    }

    private static short[] stopFlagConcat(final short[]... arrays) {
        final ShortList result = new ShortList();

        for (final short[] a : arrays) {
            result.addAll(a);
        }

        return result.toArray();
    }

    @Test
    public void testDistinct_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        // The first 1 is emitted; every later element is a duplicate that is skipped without emitting.
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> ShortStream.of(source).distinct(), 1);
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> new IteratorShortStream(source, true, null).distinct(), 1);
    }

    @Test
    public void testTop_loadStopsOnCloseFromAnotherThread() throws InterruptedException {
        // top(..) reads the whole source before it emits anything: natural-order heap, comparator heap, sorted tail.
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> ShortStream.of(source).top(3), 0);
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> ShortStream.of(source).top(3, Comparator.reverseOrder()), 0);
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> new IteratorShortStream(source, true, null).top(3), 0);
    }

    @Test
    public void testDistinct_closeOnTheSameThreadStillStopsIt() {
        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger pulls = new AtomicInteger();
            final ShortStream upstream = ShortStream.of(stopFlagVals(7, 7, 7, 8, 8)).onEach(x -> pulls.incrementAndGet());
            // mode 0: the unsorted branch (seen-set); mode 1: the sorted branch (compares with the previous element)
            final ShortStream stream = mode == 0 ? upstream.distinct() : new IteratorShortStream(upstream.iteratorEx(), true, null).distinct();
            final ShortIteratorEx iter = stream.iteratorEx();

            assertTrue(iter.hasNext(), "mode " + mode);
            assertEquals(7, iter.nextShort(), "mode " + mode);
            assertEquals(1, pulls.get(), "mode " + mode);

            stream.close();

            assertFalse(iter.hasNext(), "mode " + mode);
            assertEquals(1, pulls.get(), "mode " + mode);
            assertThrows(NoSuchElementException.class, iter::nextShort, "mode " + mode);
        }
    }

    @Test
    public void testDistinctAndTop_resultsUnchanged() {
        assertArrayEquals(stopFlagVals(3, 1, 2), ShortStream.of(ShortIterator.of(stopFlagVals(3, 1, 3, 2, 1, 2, 3))).distinct().toArray());
        assertArrayEquals(stopFlagVals(1, 2, 3), ShortStream.of(ShortIterator.of(stopFlagVals(3, 1, 3, 2, 1, 2, 3))).sorted().distinct().toArray());
        assertArrayEquals(stopFlagVals(7, 8, 9), ShortStream.of(ShortIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).top(3).sorted().toArray());
        assertArrayEquals(stopFlagVals(1, 2, 3),
                ShortStream.of(ShortIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(stopFlagVals(7, 8, 9), ShortStream.of(ShortIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).sorted().top(3).toArray());
    }

    @Test
    public void testDistinct_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final short[] source = stopFlagConcat(stopFlagVals(1), stopFlagRepeat(1, run), stopFlagVals(2), stopFlagRepeat(2, run), stopFlagVals(3),
                    stopFlagRepeat(1, run));

            assertArrayEquals(stopFlagVals(1, 2, 3), ShortStream.of(ShortIterator.of(source)).distinct().toArray(), "distinct, run " + run);
            assertArrayEquals(stopFlagVals(1, 2, 3), new IteratorShortStream(ShortIterator.of(source), false, null).map(x -> x).distinct().toArray(),
                    "distinct after map, run " + run);

            final short[] sorted = stopFlagConcat(stopFlagRepeat(1, run + 1), stopFlagRepeat(2, run + 1), stopFlagVals(3));
            assertArrayEquals(stopFlagVals(1, 2, 3), new IteratorShortStream(ShortIterator.of(sorted), true, null).distinct().toArray(),
                    "sorted distinct, run " + run);

            assertEquals(3, ShortStream.of(ShortIterator.of(source)).distinct().count(), "distinct count, run " + run);
        }
    }

    @Test
    public void testDistinct_sourceEndsExactlyAtACheckBatch() {
        for (final int duplicates : new int[] { 1023, 1024, 1025, 2048 }) {
            for (int mode = 0; mode < 2; mode++) {
                final ShortIterator source = ShortIterator.of(stopFlagRepeat(7, duplicates + 1));
                final ShortIteratorEx iter = (mode == 0 ? ShortStream.of(source) : new IteratorShortStream(source, true, null)).distinct().iteratorEx();

                assertTrue(iter.hasNext());
                assertEquals(7, iter.nextShort());
                assertFalse(iter.hasNext());
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextShort);
            }
        }
    }

    @Test
    public void testTop_moreElementsThanACheckBatch() {
        final int n = 5000;
        final short[] values = new short[n];

        for (int i = 0; i < n; i++) {
            values[i] = (short) ((i * 7919) % n); // a permutation of 0 .. n - 1 (7919 is prime and does not divide n)
        }

        assertArrayEquals(stopFlagVals(n - 3, n - 2, n - 1), ShortStream.of(ShortIterator.of(values)).top(3).sorted().toArray());
        assertArrayEquals(stopFlagVals(0, 1, 2), ShortStream.of(ShortIterator.of(values)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(stopFlagVals(n - 3, n - 2, n - 1), ShortStream.of(ShortIterator.of(values)).sorted().top(3).toArray());
        assertEquals(n, ShortStream.of(ShortIterator.of(values)).top(n + 10).count());
    }
}
