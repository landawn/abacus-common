package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongPredicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongList;

/**
 * Tests for the deep review of 2026-11-30, group G28 (ArrayLongStream).
 */
public class DeepReview20261130G28Test extends TestBase {

    private static LongStream arrayStream(final long... a) {
        return new ArrayLongStream(a, 0, a.length, false, null);
    }

    /** The same elements behind a plain iterator: the reference implementation without any array shortcut. */
    private static LongStream iteratorStream(final long... a) {
        return new IteratorLongStream(new LongIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < a.length;
            }

            @Override
            public long nextLong() {
                if (cursor >= a.length) {
                    throw new NoSuchElementException();
                }

                return a[cursor++];
            }
        }, false, null);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G28-1: ArrayLongStream.dropWhile(..) iterator: bulk, failure-atomic advance(n)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_g28_1_dropWhileIteratorDeclaresBulkAdvance() {
        final LongIteratorEx iter = arrayStream(1, 2, 3, 4, 5).dropWhile(x -> x < 3).iteratorEx();

        // false on r169: skip(n)/step(n) then read every skipped element through hasNext()/nextLong()
        assertTrue(iter.supportsFailureAtomicAdvance());
    }

    @Test
    public void test_g28_1_dropWhileAdvanceMatchesElementByElementSkipping() {
        final long[][] sources = { {}, { 1 }, { 9 }, { 1, 2 }, { 1, 9 }, { 9, 1 }, { 1, 2, 3, 9, 1, 8, 2, 7 }, { 9, 8, 7, 6, 5, 4, 3, 2, 1 }, { 1, 1, 1, 1 } };
        final long[] advances = { -3, 0, 1, 2, 3, 4, 7, 8, 9, 100, Integer.MAX_VALUE, Integer.MAX_VALUE + 5L, Long.MAX_VALUE };

        for (final long[] source : sources) {
            for (final long n : advances) {
                for (int consumedBefore = 0; consumedBefore <= 2; consumedBefore++) {
                    for (final boolean hasNextFirst : new boolean[] { false, true }) {
                        final String label = Arrays.toString(source) + " n=" + n + " consumedBefore=" + consumedBefore + " hasNextFirst=" + hasNextFirst;
                        final LongIteratorEx actual = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
                        final LongIteratorEx expected = iteratorStream(source).dropWhile(x -> x < 3).iteratorEx();

                        for (int i = 0; i < consumedBefore; i++) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);

                            if (expected.hasNext()) {
                                assertEquals(expected.nextLong(), actual.nextLong(), label);
                            }
                        }

                        if (hasNextFirst) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);
                        }

                        actual.advance(n);

                        // the reference skips element by element
                        for (long i = 0; i < n && expected.hasNext(); i++) {
                            expected.nextLong();
                        }

                        assertEquals(expected.hasNext(), actual.hasNext(), label);
                        assertArrayEquals(expected.toArray(), actual.toArray(), label);
                        assertFalse(actual.hasNext(), label);
                        assertEquals(0, actual.count(), label);
                        assertThrows(NoSuchElementException.class, actual::nextLong, label);
                    }
                }
            }
        }
    }

    @Test
    public void test_g28_1_dropWhileAdvanceThenBulkOperations() {
        final long[] source = { 1, 2, 5, 1, 6, 7, 8 };

        LongIteratorEx iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(2);
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(1);
        assertEquals(LongList.of(1, 6, 7, 8), iter.toList());

        iter = arrayStream(source).dropWhile(x -> x < 3).iteratorEx();
        iter.advance(4);
        assertEquals(8, iter.nextLong());
        iter.advance(1);
        assertFalse(iter.hasNext());

        // advancing an exhausted iterator, or one whose elements were all dropped, is a no-op
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = arrayStream(source).dropWhile(x -> true).iteratorEx();
        iter.advance(1);
        assertFalse(iter.hasNext());
        assertArrayEquals(new long[0], iter.toArray());
    }

    @Test
    public void test_g28_1_dropWhileSkipDoesNotTestSkippedElements() {
        final AtomicInteger tested = new AtomicInteger();
        final LongPredicate predicate = x -> {
            tested.incrementAndGet();
            return x < 3;
        };

        assertArrayEquals(new long[] { 1, 8 }, arrayStream(1, 2, 5, 9, 4, 1, 8).dropWhile(predicate).skip(3).toArray());
        // the two dropped elements and the first kept one, as before the change
        assertEquals(3, tested.get());

        assertEquals(0, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(2).count());
        assertEquals(0, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(Long.MAX_VALUE).count());
        assertArrayEquals(new long[] { 5, 9 }, arrayStream(1, 2, 5, 9).dropWhile(x -> x < 3).skip(0).toArray());
        assertArrayEquals(new long[] { 9, 1 }, arrayStream(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).skip(1).limit(2).toArray());
        assertArrayEquals(new long[] { 9 }, arrayStream(1, 2, 5, 9, 1, 7).dropWhile(x -> x < 3).limit(2).skip(1).toArray());
        assertArrayEquals(new long[] { 5, 1, 4 }, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(2).toArray());
        assertArrayEquals(new long[] { 5, 7 }, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(3).toArray());
        assertEquals(2, arrayStream(1, 2, 5, 9, 1, 7, 4).dropWhile(x -> x < 3).step(4).count());
    }

    @Test
    public void test_g28_1_dropWhileAdvanceIsFailureAtomic() {
        final long[] source = { 1, 2, 3, 4, 5, 6 };

        for (final boolean array : new boolean[] { true, false }) {
            final AtomicInteger failures = new AtomicInteger();
            final LongPredicate failingOnce = x -> {
                if (x == 2 && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed at 2");
                }

                return x < 3;
            };

            // directly on the iterator
            final LongIteratorEx iter = (array ? arrayStream(source) : iteratorStream(source)).dropWhile(failingOnce).iteratorEx();
            assertThrows(IllegalStateException.class, () -> iter.advance(2));
            // nothing of the output was skipped by the failed call: the retry skips 3 and 4
            iter.advance(2);
            assertEquals(5, iter.nextLong(), "array=" + array);
            assertEquals(6, iter.nextLong(), "array=" + array);
            assertFalse(iter.hasNext());

            // through a downstream skip(n)
            failures.set(0);
            final LongIteratorEx skipped = (array ? arrayStream(source) : iteratorStream(source)).dropWhile(failingOnce).skip(2).iteratorEx();
            assertThrows(IllegalStateException.class, skipped::hasNext);
            assertTrue(skipped.hasNext(), "array=" + array);
            assertArrayEquals(new long[] { 5, 6 }, skipped.toArray(), "array=" + array);
        }
    }

    @Test
    public void test_g28_1_dropWhileOnParallelArrayStreamStillSkipsCorrectly() {
        final long[] source = new long[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        // maxThreadNum 1 takes ArrayLongStream.dropWhile (the sequential iterator) inside a parallel stream
        assertArrayEquals(new long[] { 990, 991, 992, 993, 994, 995, 996, 997, 998, 999 },
                LongStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).sorted().toArray());
        assertEquals(10, LongStream.of(source).parallel(1).dropWhile(x -> x < 10).skip(980).count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G28-2: ArrayLongStream.filter(..)/takeWhile(..) iterators: count() as one loop over the array range
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_g28_2_filterAndTakeWhileCountMatchElementByElementCounting() {
        final long[][] sources = { {}, { 1 }, { 4 }, { 1, 4 }, { 4, 1 }, { 2, 4, 6, 1, 8, 3, 10, 12 }, { 1, 3, 5, 7 }, { 2, 2, 2, 2, 2 },
                { 2, 4, 1, 1, 6, 8 } };

        for (final long[] source : sources) {
            for (final boolean takeWhile : new boolean[] { false, true }) {
                for (int consumedBefore = 0; consumedBefore <= 3; consumedBefore++) {
                    for (final boolean hasNextFirst : new boolean[] { false, true }) {
                        final String label = (takeWhile ? "takeWhile " : "filter ") + Arrays.toString(source) + " consumedBefore=" + consumedBefore
                                + " hasNextFirst=" + hasNextFirst;
                        final AtomicInteger actualTests = new AtomicInteger();
                        final AtomicInteger expectedTests = new AtomicInteger();
                        final LongPredicate actualPredicate = x -> {
                            actualTests.incrementAndGet();
                            return x % 2 == 0;
                        };
                        final LongPredicate expectedPredicate = x -> {
                            expectedTests.incrementAndGet();
                            return x % 2 == 0;
                        };
                        final LongIteratorEx actual = (takeWhile ? arrayStream(source).takeWhile(actualPredicate) : arrayStream(source).filter(actualPredicate))
                                .iteratorEx();
                        final LongIteratorEx expected = (takeWhile ? iteratorStream(source).takeWhile(expectedPredicate)
                                : iteratorStream(source).filter(expectedPredicate)).iteratorEx();

                        for (int i = 0; i < consumedBefore; i++) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);

                            if (expected.hasNext()) {
                                assertEquals(expected.nextLong(), actual.nextLong(), label);
                            }
                        }

                        if (hasNextFirst) {
                            assertEquals(expected.hasNext(), actual.hasNext(), label);
                        }

                        long expectedCount = 0;

                        // the reference counts element by element
                        while (expected.hasNext()) {
                            expected.nextLong();
                            expectedCount++;
                        }

                        assertEquals(expectedCount, actual.count(), label);
                        // every remaining element is still tested exactly once (takeWhile: up to the first mismatch)
                        assertEquals(expectedTests.get(), actualTests.get(), label);
                        assertFalse(actual.hasNext(), label);
                        assertEquals(0, actual.count(), label);
                        assertEquals(expectedTests.get(), actualTests.get(), label);
                        assertThrows(NoSuchElementException.class, actual::nextLong, label);
                    }
                }
            }
        }
    }

    @Test
    public void test_g28_2_filterAndTakeWhileCountThroughTheStream() {
        assertEquals(3, arrayStream(1, 2, 3, 4, 5, 6).filter(x -> x % 2 == 0).count());
        assertEquals(0, arrayStream(1, 3, 5).filter(x -> x % 2 == 0).count());
        assertEquals(0, arrayStream().filter(x -> x % 2 == 0).count());
        assertEquals(2, arrayStream(1, 2, 3, 4, 5, 6).filter(x -> x % 2 == 0).skip(1).count());
        assertEquals(1, arrayStream(1, 2, 3, 4, 5, 6).filter(x -> x % 2 == 0).limit(1).count());
        assertEquals(2, arrayStream(1, 2, 3, 4, 5, 6).filter(x -> x > 1).filter(x -> x % 2 == 1).count());

        assertEquals(2, arrayStream(2, 4, 5, 6, 8).takeWhile(x -> x % 2 == 0).count());
        assertEquals(0, arrayStream(1, 2, 4).takeWhile(x -> x % 2 == 0).count());
        assertEquals(3, arrayStream(2, 4, 6).takeWhile(x -> x % 2 == 0).count());
        assertEquals(1, arrayStream(2, 4, 5, 6, 8).takeWhile(x -> x % 2 == 0).skip(1).count());

        // a sub-range of the array
        assertEquals(3, new ArrayLongStream(new long[] { 2, 4, 6, 7, 8, 10 }, 1, 5, false, null).filter(x -> x % 2 == 0).count());
        assertEquals(1, new ArrayLongStream(new long[] { 2, 4, 6, 7, 8, 10 }, 2, 6, false, null).takeWhile(x -> x % 2 == 0).count());

        // the stream is closed by the terminal operation, also when the predicate fails
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(2, arrayStream(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(x -> x % 2 == 0).count());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, () -> arrayStream(1, 2, 3, 4).onClose(closed::incrementAndGet).filter(x -> {
            throw new IllegalStateException("predicate failed");
        }).count());
        assertEquals(2, closed.get());
    }

    @Test
    public void test_g28_2_filterAndTakeWhileCountAfterFailingPredicate() {
        final long[] source = { 2, 4, 5, 6, 8, 10 };

        for (final boolean takeWhile : new boolean[] { false, true }) {
            for (final boolean array : new boolean[] { true, false }) {
                final String label = (takeWhile ? "takeWhile" : "filter") + " array=" + array;
                final AtomicInteger failures = new AtomicInteger();
                final LongPredicate failingOnce = x -> {
                    if (x == 6 && failures.getAndIncrement() == 0) {
                        throw new IllegalStateException("predicate failed at 6");
                    }

                    return takeWhile ? x != 10 : x % 2 == 0;
                };

                final LongStream stream = array ? arrayStream(source) : iteratorStream(source);
                final LongIteratorEx iter = (takeWhile ? stream.takeWhile(failingOnce) : stream.filter(failingOnce)).iteratorEx();

                assertTrue(iter.hasNext(), label); // 2 is pending
                assertThrows(IllegalStateException.class, iter::count, label);
                // as with element-by-element counting: the elements up to and including the failing one are consumed
                assertEquals(takeWhile ? 1 : 2, iter.count(), label);
                assertFalse(iter.hasNext(), label);
            }
        }
    }

    @Test
    public void test_g28_2_filterAndTakeWhileToArrayAndToListMatchElementByElementCollecting() {
        final long[] twenty = new long[20]; // more matches than the first buffer (16) holds
        final long[] forty = new long[40];

        for (int i = 0; i < twenty.length; i++) {
            twenty[i] = 2L * i;
        }

        for (int i = 0; i < forty.length; i++) {
            forty[i] = i % 7 == 3 ? 1 : 2L * i;
        }

        final long[][] sources = { {}, { 1 }, { 4 }, { 1, 4 }, { 4, 1 }, { 2, 4, 6, 1, 8, 3, 10, 12 }, { 1, 3, 5, 7 }, { 2, 2, 2, 2, 2 }, { 2, 4, 1, 1, 6, 8 },
                twenty, forty };

        for (final long[] source : sources) {
            for (final boolean takeWhile : new boolean[] { false, true }) {
                for (final boolean toList : new boolean[] { false, true }) {
                    for (int consumedBefore = 0; consumedBefore <= 3; consumedBefore++) {
                        for (final boolean hasNextFirst : new boolean[] { false, true }) {
                            final String label = (takeWhile ? "takeWhile " : "filter ") + Arrays.toString(source) + " toList=" + toList + " consumedBefore="
                                    + consumedBefore + " hasNextFirst=" + hasNextFirst;
                            final AtomicInteger actualTests = new AtomicInteger();
                            final AtomicInteger expectedTests = new AtomicInteger();
                            final LongPredicate actualPredicate = x -> {
                                actualTests.incrementAndGet();
                                return x % 2 == 0;
                            };
                            final LongPredicate expectedPredicate = x -> {
                                expectedTests.incrementAndGet();
                                return x % 2 == 0;
                            };
                            final LongIteratorEx actual = (takeWhile ? arrayStream(source).takeWhile(actualPredicate)
                                    : arrayStream(source).filter(actualPredicate)).iteratorEx();
                            final LongIteratorEx expected = (takeWhile ? iteratorStream(source).takeWhile(expectedPredicate)
                                    : iteratorStream(source).filter(expectedPredicate)).iteratorEx();

                            for (int i = 0; i < consumedBefore; i++) {
                                assertEquals(expected.hasNext(), actual.hasNext(), label);

                                if (expected.hasNext()) {
                                    assertEquals(expected.nextLong(), actual.nextLong(), label);
                                }
                            }

                            if (hasNextFirst) {
                                assertEquals(expected.hasNext(), actual.hasNext(), label);
                            }

                            final LongList expectedRest = new LongList();

                            // the reference collects element by element
                            while (expected.hasNext()) {
                                expectedRest.add(expected.nextLong());
                            }

                            if (toList) {
                                assertEquals(expectedRest, actual.toList(), label);
                            } else {
                                assertArrayEquals(expectedRest.toArray(), actual.toArray(), label);
                            }

                            // every remaining element is still tested exactly once (takeWhile: up to the first mismatch)
                            assertEquals(expectedTests.get(), actualTests.get(), label);
                            assertFalse(actual.hasNext(), label);
                            assertEquals(0, actual.toArray().length, label);
                            assertTrue(actual.toList().isEmpty(), label);
                            assertEquals(0, actual.count(), label);
                            assertEquals(expectedTests.get(), actualTests.get(), label);
                            assertThrows(NoSuchElementException.class, actual::nextLong, label);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void test_g28_2_filterAndTakeWhileToArrayThroughTheStream() {
        final long[] source = new long[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        final long[] evens = new long[500];

        for (int i = 0; i < evens.length; i++) {
            evens[i] = 2L * i;
        }

        assertArrayEquals(evens, arrayStream(source).filter(x -> x % 2 == 0).toArray());
        assertEquals(LongList.of(evens), arrayStream(source).filter(x -> x % 2 == 0).toLongList());
        assertArrayEquals(source, arrayStream(source).filter(x -> true).toArray());
        assertArrayEquals(new long[0], arrayStream(source).filter(x -> false).toArray());
        assertArrayEquals(new long[] { 999 }, arrayStream(source).filter(x -> x == 999).toArray());
        assertArrayEquals(Arrays.copyOfRange(evens, 3, 500), arrayStream(source).filter(x -> x % 2 == 0).skip(3).toArray());
        assertArrayEquals(new long[] { 10, 12, 14 }, new ArrayLongStream(source, 10, 16, false, null).filter(x -> x % 2 == 0).toArray());

        assertArrayEquals(source, arrayStream(source).takeWhile(x -> true).toArray());
        assertArrayEquals(Arrays.copyOf(source, 17), arrayStream(source).takeWhile(x -> x < 17).toArray());
        assertEquals(LongList.of(Arrays.copyOf(source, 300)), arrayStream(source).takeWhile(x -> x < 300).toLongList());
        assertArrayEquals(new long[0], arrayStream(source).takeWhile(x -> false).toArray());
        assertArrayEquals(new long[] { 10, 11 }, new ArrayLongStream(source, 10, 16, false, null).takeWhile(x -> x < 12).toArray());

        // the result never aliases the backing array
        final long[] all = arrayStream(source).filter(x -> true).toArray();
        all[0] = -1;
        assertEquals(0, source[0]);
    }

    @Test
    public void test_g28_2_filterAndTakeWhileToArrayAfterFailingPredicate() {
        final long[] source = { 2, 4, 5, 6, 8, 10 };

        for (final boolean takeWhile : new boolean[] { false, true }) {
            for (final boolean array : new boolean[] { true, false }) {
                final String label = (takeWhile ? "takeWhile" : "filter") + " array=" + array;
                final AtomicInteger failures = new AtomicInteger();
                final LongPredicate failingOnce = x -> {
                    if (x == 6 && failures.getAndIncrement() == 0) {
                        throw new IllegalStateException("predicate failed at 6");
                    }

                    return takeWhile ? x != 10 : x % 2 == 0;
                };

                final LongStream stream = array ? arrayStream(source) : iteratorStream(source);
                final LongIteratorEx iter = (takeWhile ? stream.takeWhile(failingOnce) : stream.filter(failingOnce)).iteratorEx();

                assertTrue(iter.hasNext(), label); // 2 is pending
                assertThrows(IllegalStateException.class, iter::toArray, label);
                // as with element-by-element collecting: the elements up to and including the failing one are consumed
                assertArrayEquals(takeWhile ? new long[] { 8 } : new long[] { 8, 10 }, iter.toArray(), label);
                assertFalse(iter.hasNext(), label);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G28-3 (hint S7): ArrayLongStream.boxed() with presized bulk operations
    // ---------------------------------------------------------------------------------------------------------------

    private static List<Long> boxedList(final long[] a, final int fromIndex, final int toIndex) {
        final List<Long> expected = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            expected.add(a[i]);
        }

        return expected;
    }

    @SuppressWarnings("unchecked")
    private static ObjIteratorEx<Long> boxedIterator(final long[] a, final int fromIndex, final int toIndex) {
        return (ObjIteratorEx<Long>) new ArrayLongStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    @Test
    public void test_g28_3_boxedIteratorHasBulkOperations() {
        // unchanged capability: the inherited boxed() delegated it to the array iterator through the generic adapter
        assertTrue(boxedIterator(new long[] { 1, 2, 3 }, 0, 3).supportsFailureAtomicAdvance());
    }

    @Test
    public void test_g28_3_boxedTerminalOperationsMatchTheArrayRange() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final long[] a = new long[rnd.nextInt(40)];

            for (int i = 0; i < a.length; i++) {
                a[i] = round % 5 == 0 ? rnd.nextLong() : rnd.nextInt(2000) - 1000;
            }

            final int from = a.length == 0 ? 0 : rnd.nextInt(a.length + 1);
            final int to = from + (a.length == from ? 0 : rnd.nextInt(a.length - from + 1));
            final List<Long> expected = boxedList(a, from, to);

            assertEquals(expected, new ArrayLongStream(a, from, to).boxed().toList());
            assertArrayEquals(expected.toArray(), new ArrayLongStream(a, from, to).boxed().toArray());
            assertArrayEquals(expected.toArray(new Long[0]), new ArrayLongStream(a, from, to).boxed().toArray(Long[]::new));
            assertEquals(expected.size(), new ArrayLongStream(a, from, to).boxed().count());
            // the same result as the inherited implementation over a plain iterator
            assertEquals(iteratorStream(Arrays.copyOfRange(a, from, to)).boxed().toList(), new ArrayLongStream(a, from, to).boxed().toList());

            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(6);
            final List<Long> window = expected.subList(Math.min(skip, expected.size()), Math.min(skip + limit, expected.size()));

            assertEquals(window, new ArrayLongStream(a, from, to).boxed().skip(skip).limit(limit).toList());
            assertEquals(Math.max(0, expected.size() - skip), new ArrayLongStream(a, from, to).boxed().skip(skip).count());
            assertEquals(expected.stream().mapToLong(Long::longValue).sum(), new ArrayLongStream(a, from, to).boxed().mapToLong(Long::longValue).sum());
        }
    }

    @Test
    public void test_g28_3_boxedEmptyStream() {
        assertTrue(LongStream.of(new long[0]).boxed().toList().isEmpty());
        assertEquals(0, LongStream.of(new long[] { 1, 2, 3 }, 2, 2).boxed().toArray().length);
        assertEquals(0, LongStream.empty().boxed().count());
        assertFalse(LongStream.of(new long[0]).boxed().first().isPresent());
    }

    @Test
    public void test_g28_3_boxedIteratorStepByStep() {
        final ObjIteratorEx<Long> iter = boxedIterator(new long[] { 9, 1, 2, 3, 9 }, 1, 4);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(1L, iter.next());
        assertEquals(2L, iter.next()); // next() without hasNext()
        assertTrue(iter.hasNext());
        assertEquals(3L, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void test_g28_3_boxedIteratorBulkOperationsAfterPartialTraversal() {
        final long[] a = { 10, 11, 12, 13, 14, 15, 16 };

        ObjIteratorEx<Long> iter = boxedIterator(a, 0, a.length);
        assertEquals(10L, iter.next());
        iter.advance(0);
        iter.advance(-5);
        iter.advance(2);
        assertEquals(13L, iter.next());
        assertEquals(Arrays.asList(14L, 15L, 16L), iter.toList());
        assertFalse(iter.hasNext());
        assertTrue(iter.toList().isEmpty());

        iter = boxedIterator(a, 1, 6);
        assertEquals(11L, iter.next());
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
        assertEquals(12L, iter.next());
        assertArrayEquals(new Object[] { 13L, 14L }, iter.toArray());
        assertFalse(iter.hasNext());
    }

    @Test
    public void test_g28_3_boxedIteratorToArrayIntoGivenArray() {
        final long[] a = { 1, 2, 3, 4 };

        // larger array: reused and null-terminated, the rest is left untouched (Collection.toArray(T[]) contract)
        final Long[] big = { -1L, -1L, -1L, -1L, -1L, -1L };
        ObjIteratorEx<Long> iter = boxedIterator(a, 1, 4);
        assertSame(big, iter.toArray(big));
        assertArrayEquals(new Long[] { 2L, 3L, 4L, null, -1L, -1L }, big);
        assertFalse(iter.hasNext());

        // exact size: reused
        final Long[] exact = new Long[3];
        assertSame(exact, boxedIterator(a, 1, 4).toArray(exact));
        assertArrayEquals(new Long[] { 2L, 3L, 4L }, exact);

        // too small: a new array of the same component type
        final Number[] small = new Number[1];
        final Number[] out = boxedIterator(a, 0, 4).toArray(small);
        assertEquals(Number[].class, out.getClass());
        assertArrayEquals(new Number[] { 1L, 2L, 3L, 4L }, out);
        assertNull(small[0]);

        // after partial traversal
        iter = boxedIterator(a, 0, 4);
        iter.next();
        assertArrayEquals(new Long[] { 2L, 3L, 4L }, iter.toArray(new Long[0]));

        // exhausted: only the terminator is written
        final Long[] rest = { 7L, 7L };
        assertSame(rest, iter.toArray(rest));
        assertArrayEquals(new Long[] { null, 7L }, rest);

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 4).toArray((Long[]) null));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new long[] { 1, 2 }, 0, 2).toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> boxedIterator(new long[] { 1, 2 }, 0, 2).toArray(new String[5]));
        assertThrows(ArrayStoreException.class, () -> LongStream.of(1, 2).boxed().toArray(String[]::new));
    }

    @Test
    public void test_g28_3_boxedKeepsSortedState() {
        final Stream<Long> sorted = new ArrayLongStream(new long[] { 1, 2, 3 }, true, null).boxed();
        assertTrue(sorted.isSorted());
        assertNotNull(sorted.comparator());
        assertEquals(Arrays.asList(1L, 2L, 3L), sorted.sorted().toList());

        final Stream<Long> unsorted = new ArrayLongStream(new long[] { 3, 1, 2 }).boxed();
        assertFalse(unsorted.isSorted());
        assertNull(unsorted.comparator());
        assertEquals(Arrays.asList(1L, 2L, 3L), unsorted.sorted().toList());

        assertEquals(Arrays.asList(1L, 2L, 3L), LongStream.of(3, 1, 2).sorted().boxed().toList());
        assertEquals(3L, LongStream.of(3, 1, 2).sorted().boxed().max(Long::compare).get());
    }

    @Test
    public void test_g28_3_boxedCloseReachesTheSourceOnce() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(Arrays.asList(1L, 2L, 3L), LongStream.of(1, 2, 3).onClose(closed::incrementAndGet).boxed().toList());
        assertEquals(1, closed.get());

        closed.set(0);
        final LongStream source = LongStream.of(1, 2, 3).onClose(closed::incrementAndGet);
        final Stream<Long> boxed = source.boxed();
        final Iterator<Long> iter = boxed.iterator();
        assertEquals(1L, iter.next());
        boxed.close();
        boxed.close();
        source.close();
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::boxed);
        assertThrows(IllegalStateException.class, boxed::toList);
    }

    @Test
    public void test_g28_3_boxedIsLazyAndReadsTheBackingArray() {
        final long[] a = { 1, 2, 3 };
        final Stream<Long> boxed = LongStream.of(a).boxed();

        a[1] = 20; // boxed() copies nothing: the array is read at traversal
        assertEquals(Arrays.asList(1L, 20L, 3L), boxed.toList());
    }

    @Test
    public void test_g28_3_boxedOnParallelStream() {
        final long[] a = new long[5000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i * 7 % 1013;
        }

        final Stream<Long> boxed = LongStream.of(a).parallel(4).boxed();
        assertTrue(boxed.isParallel());

        final List<Long> actual = new ArrayList<>(boxed.map(x -> x + 1).toList());
        final List<Long> expected = new ArrayList<>();

        for (final long v : a) {
            expected.add(v + 1);
        }

        actual.sort(null);
        expected.sort(null);
        assertEquals(expected, actual);
        assertEquals(a.length, LongStream.of(a).parallel(4).boxed().count());
        assertEquals(boxedList(a, 0, a.length), LongStream.of(a).parallel(4).boxed().sequential().toList());
    }

    @Test
    public void test_g28_3_boxedDownstreamOperations() {
        assertEquals(Arrays.asList("1", "2", "3"), LongStream.of(1, 2, 3).boxed().map(String::valueOf).toList());
        assertEquals(Arrays.asList(2L, 4L), LongStream.of(1, 2, 3, 4).boxed().filter(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList(3L, 2L, 1L), LongStream.of(1, 2, 3).boxed().reversed().toList());
        assertEquals(6, LongStream.of(1, 2, 3).boxed().mapToLong(Long::longValue).sum());
        assertEquals(Arrays.asList(1L, 3L), LongStream.of(1, 2, 3, 4).boxed().step(2).toList());
        assertEquals(3L, LongStream.of(1, 2, 3).boxed().last().get());
        assertEquals(Arrays.asList(1L, 2L, 3L, 1L, 2L, 3L), LongStream.of(1, 2, 3).boxed().cycled(2).toList());
        assertEquals(Long.valueOf(Long.MIN_VALUE), LongStream.of(Long.MIN_VALUE, Long.MAX_VALUE).boxed().first().get());
    }

    @Test
    @Tag("slow-test")
    public void test_g28_1_dropWhileSkipTiming() {
        final long[] source = new long[4_000_000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        long best = Long.MAX_VALUE;
        long result = 0;

        for (int round = 0; round < 20; round++) {
            final long start = System.nanoTime();
            result = LongStream.of(source).dropWhile(x -> x < 10).skip(source.length - 20).sum();
            best = Math.min(best, System.nanoTime() - start);
        }

        // 10 elements: 3_999_990 .. 3_999_999
        assertEquals(10L * 3_999_990 + 45, result);
        System.out.println("dropWhile(..).skip(3_999_980).sum() on a 4M-element array: best " + best / 1000 + " us");
    }
}
