package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.function.CharPredicate;

/**
 * Deep review 2026-11-30, group G42 (AbstractCharStream, ArrayCharStream, IteratorCharStream): the bulk
 * {@code count()} / {@code toArray()} / {@code toList()} paths of the array-backed {@code filter} and {@code takeWhile}
 * stages must give exactly the element-by-element result; the array-specific {@code boxed()} (presized bulk operations)
 * must behave like the inherited one; {@code toMultiset()} of a sorted array stream (run lengths) must equal the
 * element-by-element result. Follow-up round: sibling hints S13 (appendIfEmpty), S14a/b (flat-family close re-checks),
 * S15 (asIntStream bulk), S17 (dropWhile advance), S18 (iterator filter/takeWhile bulk), S19 (intersection bulk drain),
 * S20 (cycled(rounds) after a failed drain).
 */
public class DeepReview20261130G42Test extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 15, 16, 17, 31, 32, 33, 100, 1000, 4097 };

    private static final int PAD = 3;

    // The stream range is [PAD, PAD + len) of the returned array; the padding holds a value that every predicate below accepts.
    private static char[] data(final int len, final long seed) {
        final Random rnd = new Random(seed);
        final char[] a = new char[len + 2 * PAD];
        Arrays.fill(a, 'b');

        for (int i = 0; i < len; i++) {
            a[PAD + i] = rnd.nextInt(10) == 0 ? (char) (0xFFFF - rnd.nextInt(3)) : (char) ('a' + rnd.nextInt(20));
        }

        return a;
    }

    private static final CharPredicate[] PREDICATES = { c -> c < 'k', c -> true, c -> false, c -> c != 'c', c -> c > 0xFF00 };

    private static char[] expectedFilter(final char[] a, final int from, final int to, final CharPredicate p) {
        final CharList list = new CharList();

        for (int i = from; i < to; i++) {
            if (p.test(a[i])) {
                list.add(a[i]);
            }
        }

        return list.toArray();
    }

    private static char[] expectedTakeWhile(final char[] a, final int from, final int to, final CharPredicate p) {
        final CharList list = new CharList();

        for (int i = from; i < to && p.test(a[i]); i++) {
            list.add(a[i]);
        }

        return list.toArray();
    }

    private static CharIteratorEx filterIterator(final char[] a, final int from, final int to, final CharPredicate p) {
        return ((AbstractCharStream) new ArrayCharStream(a, from, to).filter(p)).iteratorEx();
    }

    private static CharIteratorEx takeWhileIterator(final char[] a, final int from, final int to, final CharPredicate p) {
        return ((AbstractCharStream) new ArrayCharStream(a, from, to).takeWhile(p)).iteratorEx();
    }

    private static void assertExhausted(final CharIteratorEx iter) {
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);
        assertTrue(iter.toList().isEmpty());
        assertFalse(iter.hasNext());
    }

    // Reads 'consumed' elements; with 'pending' it also calls hasNext() so that the stage holds a looked-ahead element.
    private static void consume(final CharIteratorEx iter, final char[] expected, final int consumed, final boolean pending) {
        for (int i = 0; i < consumed; i++) {
            assertEquals(expected[i], iter.nextChar());
        }

        if (pending) {
            assertEquals(consumed < expected.length, iter.hasNext());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // filter: bulk count()/toArray()/toList()

    @Test
    public void testFilter_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final char[] a = data(size, size + 1);
            final int from = PAD;
            final int to = PAD + size;

            for (final CharPredicate p : PREDICATES) {
                final char[] expected = expectedFilter(a, from, to, p);

                assertArrayEquals(expected, new ArrayCharStream(a, from, to).filter(p).toArray());
                assertArrayEquals(expected, new ArrayCharStream(a, from, to).filter(p).toCharList().toArray());
                assertEquals(expected.length, new ArrayCharStream(a, from, to).filter(p).count());
                assertArrayEquals(expected, filterIterator(a, from, to, p).toList().toArray());

                // element by element, for reference
                final CharIteratorEx iter = filterIterator(a, from, to, p);
                final CharList list = new CharList();

                while (iter.hasNext()) {
                    list.add(iter.nextChar());
                }

                assertArrayEquals(expected, list.toArray());
                assertExhausted(iter);

                // downstream of the stage
                assertArrayEquals(Arrays.copyOfRange(expected, Math.min(2, expected.length), expected.length),
                        new ArrayCharStream(a, from, to).filter(p).skip(2).toArray());
                assertEquals(Math.min(5, expected.length), new ArrayCharStream(a, from, to).filter(p).limit(5).count());
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_afterPartialIteration() {
        for (final int size : new int[] { 1, 2, 17, 100 }) {
            final char[] a = data(size, 7 * size);
            final int from = PAD;
            final int to = PAD + size;

            for (final CharPredicate p : PREDICATES) {
                final char[] expected = expectedFilter(a, from, to, p);

                for (int consumed = 0; consumed <= expected.length; consumed += Math.max(1, expected.length / 5)) {
                    for (final boolean pending : new boolean[] { false, true }) {
                        final char[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

                        CharIteratorEx iter = filterIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertArrayEquals(rest, iter.toArray());
                        assertExhausted(iter);

                        iter = filterIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertEquals(rest.length, iter.count());
                        assertExhausted(iter);

                        iter = filterIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertArrayEquals(rest, iter.toList().toArray());
                        assertExhausted(iter);
                    }
                }
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_onlyPendingElementLeft() {
        // The last accepted element is already looked ahead (hasNext() == true) and the array range is used up.
        final char[] a = { 'x', 'a', 'y' };

        CharIteratorEx iter = filterIterator(a, 0, 3, c -> c == 'a');
        assertTrue(iter.hasNext());
        assertEquals(1, iter.count());
        assertExhausted(iter);

        iter = filterIterator(a, 0, 3, c -> c == 'a');
        assertTrue(iter.hasNext());
        assertArrayEquals(new char[] { 'a' }, iter.toArray());
        assertExhausted(iter);

        iter = filterIterator(a, 0, 3, c -> c == 'y');
        assertTrue(iter.hasNext());
        assertArrayEquals(new char[] { 'y' }, iter.toList().toArray());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final char[] a = "abcdefgh".toCharArray();
        final AtomicInteger calls = new AtomicInteger();
        final boolean[] fail = { true };
        final CharPredicate p = c -> {
            calls.incrementAndGet();

            if (c == 'd' && fail[0]) {
                fail[0] = false;
                throw new IllegalStateException("boom at d");
            }

            return c != 'f';
        };

        final CharIteratorEx iter = filterIterator(a, 0, a.length, p);
        assertEquals('a', iter.nextChar());
        assertTrue(iter.hasNext()); // 'b' is looked ahead

        assertEquals("boom at d", assertThrows(IllegalStateException.class, iter::count).getMessage());
        assertEquals(4, calls.get()); // a, b, c, d

        // As with the element-by-element loop: the element whose test failed is consumed, the rest is still there.
        assertArrayEquals(new char[] { 'e', 'g', 'h' }, iter.toArray());
        assertEquals(8, calls.get());
        assertExhausted(iter);
    }

    @Test
    public void testFilter_bulkToArray_predicateFailureConsumesTheFailingElementOnly() {
        final char[] a = "abcdefgh".toCharArray();
        final boolean[] fail = { true };
        final CharPredicate p = c -> {
            if (c == 'c' && fail[0]) {
                fail[0] = false;
                throw new IllegalStateException("boom at c");
            }

            return true;
        };

        final CharIteratorEx iter = filterIterator(a, 0, a.length, p);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(5, iter.count()); // d, e, f, g, h
        assertExhausted(iter);

        fail[0] = true;
        final CharIteratorEx iter2 = filterIterator(a, 0, a.length, p);
        assertThrows(IllegalStateException.class, iter2::toList);
        assertArrayEquals("defgh".toCharArray(), iter2.toList().toArray());
    }

    @Test
    public void testFilter_terminalFailure_closesStreamOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final CharStream s = new ArrayCharStream("abc".toCharArray()).onClose(closed::incrementAndGet).filter(c -> {
            if (c == 'b') {
                throw new IllegalArgumentException("bad b");
            }

            return true;
        });

        assertThrows(IllegalArgumentException.class, s::count);
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toArray);
        assertEquals(1, closed.get());

        final AtomicInteger closed2 = new AtomicInteger();
        assertArrayEquals(new char[] { 'a', 'c' }, new ArrayCharStream("abc".toCharArray()).onClose(closed2::incrementAndGet).filter(c -> c != 'b').toArray());
        assertEquals(1, closed2.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // takeWhile: bulk count()/toArray()/toList()

    @Test
    public void testTakeWhile_bulkTerminals_matchElementWiseResult() {
        for (final int size : SIZES) {
            final char[] a = data(size, 3 * size + 2);
            final int from = PAD;
            final int to = PAD + size;

            for (final CharPredicate p : PREDICATES) {
                final char[] expected = expectedTakeWhile(a, from, to, p);

                assertArrayEquals(expected, new ArrayCharStream(a, from, to).takeWhile(p).toArray());
                assertArrayEquals(expected, new ArrayCharStream(a, from, to).takeWhile(p).toCharList().toArray());
                assertEquals(expected.length, new ArrayCharStream(a, from, to).takeWhile(p).count());

                final CharIteratorEx iter = takeWhileIterator(a, from, to, p);
                final CharList list = new CharList();

                while (iter.hasNext()) {
                    list.add(iter.nextChar());
                }

                assertArrayEquals(expected, list.toArray());
                assertExhausted(iter);

                assertArrayEquals(Arrays.copyOfRange(expected, Math.min(2, expected.length), expected.length),
                        new ArrayCharStream(a, from, to).takeWhile(p).skip(2).toArray());
            }
        }
    }

    @Test
    public void testTakeWhile_bulkTerminals_afterPartialIteration() {
        for (final int size : new int[] { 1, 2, 17, 100 }) {
            final char[] a = data(size, 11 * size);
            final int from = PAD;
            final int to = PAD + size;

            for (final CharPredicate p : PREDICATES) {
                final char[] expected = expectedTakeWhile(a, from, to, p);

                for (int consumed = 0; consumed <= expected.length; consumed += Math.max(1, expected.length / 5)) {
                    for (final boolean pending : new boolean[] { false, true }) {
                        final char[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

                        CharIteratorEx iter = takeWhileIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertArrayEquals(rest, iter.toArray());
                        assertExhausted(iter);

                        iter = takeWhileIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertEquals(rest.length, iter.count());
                        assertExhausted(iter);

                        iter = takeWhileIterator(a, from, to, p);
                        consume(iter, expected, consumed, pending);
                        assertArrayEquals(rest, iter.toList().toArray());
                        assertExhausted(iter);
                    }
                }
            }
        }
    }

    @Test
    public void testTakeWhile_bulkTerminals_stopAtFirstRejectedElement() {
        final char[] a = "aaabaaaa".toCharArray();
        final AtomicInteger calls = new AtomicInteger();
        final CharPredicate p = c -> {
            calls.incrementAndGet();
            return c == 'a';
        };

        CharIteratorEx iter = takeWhileIterator(a, 0, a.length, p);
        assertEquals(3, iter.count());
        assertEquals(4, calls.get()); // a, a, a, b: nothing after the first rejected element is tested
        assertExhausted(iter);
        assertEquals(4, calls.get());

        calls.set(0);
        iter = takeWhileIterator(a, 0, a.length, p);
        assertArrayEquals(new char[] { 'a', 'a', 'a' }, iter.toArray());
        assertEquals(4, calls.get());
        assertExhausted(iter);
        assertEquals(4, calls.get());

        // The rejected element was already found by hasNext(): the bulk operations test nothing more.
        calls.set(0);
        iter = takeWhileIterator(a, 0, a.length, p);
        consume(iter, new char[] { 'a', 'a', 'a' }, 3, true);
        assertEquals(4, calls.get());
        assertEquals(0, iter.toList().size());
        assertEquals(0, iter.count());
        assertEquals(4, calls.get());
    }

    @Test
    public void testTakeWhile_bulkCount_predicateFailureConsumesTheFailingElementOnly() {
        final char[] a = "abcdefgh".toCharArray();
        final boolean[] fail = { true };
        final CharPredicate p = c -> {
            if (c == 'c' && fail[0]) {
                fail[0] = false;
                throw new IllegalStateException("boom at c");
            }

            return c < 'g';
        };

        CharIteratorEx iter = takeWhileIterator(a, 0, a.length, p);
        assertEquals('a', iter.nextChar());
        assertThrows(IllegalStateException.class, iter::count);
        // As with the element-by-element loop: 'c' is consumed by the failed test, the stage continues with 'd'.
        assertArrayEquals(new char[] { 'd', 'e', 'f' }, iter.toArray());
        assertExhausted(iter);

        fail[0] = true;
        iter = takeWhileIterator(a, 0, a.length, p);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(3, iter.count());
        assertExhausted(iter);
    }

    @Test
    public void testFilterAndTakeWhile_keepSortedState() {
        final char[] sorted = "aabbccdd".toCharArray();

        assertTrue(new ArrayCharStream(sorted, true, null).filter(c -> c != 'b').isSorted());
        assertTrue(new ArrayCharStream(sorted, true, null).takeWhile(c -> c != 'd').isSorted());
        assertFalse(new ArrayCharStream(sorted, false, null).filter(c -> c != 'b').isSorted());
        assertFalse(new ArrayCharStream(sorted, false, null).takeWhile(c -> c != 'd').isSorted());

        // sorted-stream shortcuts downstream of the bulk-capable stages
        assertEquals('d', new ArrayCharStream(sorted, true, null).filter(c -> c != 'b').max().get());
        assertEquals('a', new ArrayCharStream(sorted, true, null).takeWhile(c -> c != 'd').min().get());
        assertArrayEquals("acd".toCharArray(), new ArrayCharStream(sorted, true, null).filter(c -> c != 'b').distinct().toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // boxed()

    private static List<Character> boxedList(final char[] a, final int fromIndex, final int toIndex) {
        final List<Character> list = new ArrayList<>();

        for (int i = fromIndex; i < toIndex; i++) {
            list.add(a[i]);
        }

        return list;
    }

    @SuppressWarnings("unchecked")
    private static ObjIteratorEx<Character> boxedIterator(final char[] a, final int fromIndex, final int toIndex) {
        return (ObjIteratorEx<Character>) new ArrayCharStream(a, fromIndex, toIndex).boxed().iteratorEx();
    }

    @Test
    public void testBoxed_terminalOperationsMatchTheArrayRange() {
        for (final int size : SIZES) {
            final char[] a = data(size, 5 * size + 1);
            final int from = PAD;
            final int to = PAD + size;
            final List<Character> expected = boxedList(a, from, to);

            assertEquals(expected, new ArrayCharStream(a, from, to).boxed().toList());
            assertArrayEquals(expected.toArray(), new ArrayCharStream(a, from, to).boxed().toArray());
            assertArrayEquals(expected.toArray(new Character[0]), new ArrayCharStream(a, from, to).boxed().toArray(Character[]::new));
            assertEquals(expected.size(), new ArrayCharStream(a, from, to).boxed().count());

            final int skip = Math.min(3, size);
            final int limit = 5;
            final List<Character> window = expected.subList(skip, Math.min(size, skip + limit));

            assertEquals(window, new ArrayCharStream(a, from, to).boxed().skip(skip).limit(limit).toList());
            assertEquals(Math.max(0, expected.size() - skip), new ArrayCharStream(a, from, to).boxed().skip(skip).count());
            assertEquals(expected.isEmpty() ? null : expected.get(0), new ArrayCharStream(a, from, to).boxed().first().orElse(null));
            assertEquals(expected.isEmpty() ? null : expected.get(size - 1), new ArrayCharStream(a, from, to).boxed().last().orElse(null));
            assertArrayEquals(Arrays.copyOfRange(a, from, to), new ArrayCharStream(a, from, to).boxed().mapToChar(c -> c).toArray());
        }
    }

    @Test
    public void testBoxed_emptyStream() {
        assertTrue(CharStream.of(new char[0]).boxed().toList().isEmpty());
        assertEquals(0, CharStream.of(new char[] { 'a', 'b', 'c' }, 2, 2).boxed().toArray().length);
        assertEquals(0, CharStream.empty().boxed().count());
        assertFalse(CharStream.of(new char[0]).boxed().first().isPresent());

        final ObjIteratorEx<Character> iter = boxedIterator(new char[] { 'a' }, 1, 1);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        assertTrue(iter.toList().isEmpty());

        final Character[] target = { 'x', 'y' };
        assertSame(target, iter.toArray(target));
        assertNull(target[0]); // Collection.toArray(T[]) convention: the slot after the last element is set to null
        assertEquals('y', target[1]);
    }

    @Test
    public void testBoxed_iteratorStepByStep() {
        final ObjIteratorEx<Character> iter = boxedIterator(new char[] { 'z', 'a', '￿', 'c', 'z' }, 1, 4);

        assertTrue(iter.supportsFailureAtomicAdvance());
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(Character.valueOf('a'), iter.next());
        assertEquals(Character.valueOf('￿'), iter.next());
        assertTrue(iter.hasNext());
        assertEquals(Character.valueOf('c'), iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        // next() without hasNext()
        final ObjIteratorEx<Character> iter2 = boxedIterator(new char[] { 'p', 'q' }, 0, 2);
        assertEquals(Character.valueOf('p'), iter2.next());
        assertEquals(Character.valueOf('q'), iter2.next());
        assertThrows(NoSuchElementException.class, iter2::next);
    }

    @Test
    public void testBoxed_iteratorBulkOperationsAfterPartialTraversal() {
        final char[] a = "0123456789".toCharArray();

        ObjIteratorEx<Character> iter = boxedIterator(a, 0, a.length);
        assertEquals(Character.valueOf('0'), iter.next());
        iter.advance(3);
        assertEquals(Character.valueOf('4'), iter.next());
        iter.advance(0);
        iter.advance(-5);
        assertEquals(Character.valueOf('5'), iter.next());
        assertEquals(boxedList(a, 6, 10), iter.toList());
        assertFalse(iter.hasNext());
        assertTrue(iter.toList().isEmpty());

        iter = boxedIterator(a, 1, 6);
        assertEquals(Character.valueOf('1'), iter.next());
        assertEquals(4, iter.count());
        assertEquals(0, iter.count());
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        iter.advance(4);
        assertEquals(Character.valueOf('5'), iter.next());
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        iter.advance(5);
        assertFalse(iter.hasNext());

        iter = boxedIterator(a, 1, 6);
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        iter = boxedIterator(a, 2, 9);
        iter.next();
        assertArrayEquals(boxedList(a, 3, 9).toArray(), iter.toArray());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testBoxed_iteratorToArrayIntoGivenArray() {
        final char[] a = "abcdef".toCharArray();

        // too small: a new array of the same component type and of the exact size
        ObjIteratorEx<Character> iter = boxedIterator(a, 1, 5);
        final Character[] small = new Character[2];
        final Character[] res = iter.toArray(small);
        assertEquals(Character[].class, res.getClass());
        assertArrayEquals(new Character[] { 'b', 'c', 'd', 'e' }, res);
        assertFalse(iter.hasNext());

        // exact size: filled in place
        iter = boxedIterator(a, 1, 5);
        final Character[] exact = new Character[4];
        assertSame(exact, iter.toArray(exact));
        assertArrayEquals(new Character[] { 'b', 'c', 'd', 'e' }, exact);

        // larger: filled in place, null terminator after the last element, the rest untouched
        iter = boxedIterator(a, 1, 5);
        iter.next();
        final Character[] large = new Character[6];
        Arrays.fill(large, 'x');
        assertSame(large, iter.toArray(large));
        assertArrayEquals(new Character[] { 'c', 'd', 'e', null, 'x', 'x' }, large);

        // a supertype array
        iter = boxedIterator(a, 0, 2);
        final Object[] objects = iter.toArray(new Object[0]);
        assertEquals(Object[].class, objects.getClass());
        assertArrayEquals(new Object[] { 'a', 'b' }, objects);

        assertThrows(NullPointerException.class, () -> boxedIterator(a, 0, 2).toArray((Character[]) null));
    }

    @Test
    public void testBoxed_toArrayOfIncompatibleComponentTypeFails() {
        assertThrows(ArrayStoreException.class, () -> new ArrayCharStream("abc".toCharArray()).boxed().toArray(String[]::new));
        assertThrows(ArrayStoreException.class, () -> boxedIterator("abc".toCharArray(), 0, 3).toArray(new Integer[3]));
    }

    @Test
    public void testBoxed_keepsSortedStateAndComparator() {
        final char[] sorted = "aabccd".toCharArray();

        final Stream<Character> s1 = new ArrayCharStream(sorted, true, null).boxed();
        assertTrue(s1.isSorted());
        // sorted() of a naturally sorted stream is a no-op, and the sorted shortcuts of min/max apply
        assertEquals(boxedList(sorted, 0, sorted.length), s1.sorted().toList());
        assertEquals(Character.valueOf('a'), new ArrayCharStream(sorted, true, null).boxed().min(Character::compare).get());
        assertEquals(Character.valueOf('d'), new ArrayCharStream(sorted, true, null).boxed().max(Character::compare).get());
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), new ArrayCharStream(sorted, true, null).boxed().distinct().toList());

        final char[] unsorted = "dbca".toCharArray();
        final Stream<Character> s2 = new ArrayCharStream(unsorted).boxed();
        assertFalse(s2.isSorted());
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), s2.sorted().toList());
    }

    @Test
    public void testBoxed_closeReachesTheSourceOnce() {
        final AtomicInteger closed = new AtomicInteger();

        try (Stream<Character> s = new ArrayCharStream("abc".toCharArray()).onClose(closed::incrementAndGet).boxed()) {
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList('a', 'b', 'c'), s.toList());
            assertEquals(1, closed.get());
        }

        assertEquals(1, closed.get());

        final AtomicInteger closed2 = new AtomicInteger();
        final CharStream src = new ArrayCharStream("abc".toCharArray()).onClose(closed2::incrementAndGet);
        final Stream<Character> boxed = src.boxed();
        boxed.close();
        assertEquals(1, closed2.get());
        assertThrows(IllegalStateException.class, boxed::count);
        assertThrows(IllegalStateException.class, src::boxed);
    }

    @Test
    public void testBoxed_isLazyAndReadsTheBackingArray() {
        // The array is not copied when boxed() is called (documented for array-backed streams): a later write is seen.
        final char[] a = "abc".toCharArray();
        final Stream<Character> s = new ArrayCharStream(a).boxed();
        a[1] = 'z';
        assertEquals(Arrays.asList('a', 'z', 'c'), s.toList());
    }

    @Test
    public void testBoxed_onParallelStream() {
        final char[] a = data(2000, 99);
        final List<Character> expected = boxedList(a, PAD, PAD + 2000);

        // ParallelArrayCharStream inherits boxed(): the result is a parallel object stream over the same elements.
        final Stream<Character> s = CharStream.of(a, PAD, PAD + 2000).parallel(4).boxed();
        assertTrue(s.isParallel());
        assertEquals(expected, s.toList());

        final List<Character> filtered = new ArrayList<>(expected);
        filtered.removeIf(c -> c >= 'k');
        final List<Character> actual = CharStream.of(a, PAD, PAD + 2000).parallel(4).boxed().filter(c -> c < 'k').toList();
        final List<Character> sortedExpected = new ArrayList<>(filtered);
        final List<Character> sortedActual = new ArrayList<>(actual);
        sortedExpected.sort(null);
        sortedActual.sort(null);
        assertEquals(sortedExpected, sortedActual);
        assertEquals(2000, CharStream.of(a, PAD, PAD + 2000).parallel(4).boxed().count());
    }

    @Test
    public void testBoxed_downstreamOperations() {
        final char[] a = "hello world".toCharArray();

        assertEquals("HELLO WORLD", new ArrayCharStream(a).boxed().map(Character::toUpperCase).map(String::valueOf).join(""));
        assertEquals(3, new ArrayCharStream(a).boxed().filter(c -> c == 'l').count());
        assertEquals(Arrays.asList('d', 'l', 'r', 'o', 'w'), new ArrayCharStream(a).boxed().reversed().limit(5).toList());
        assertEquals(Arrays.asList('w', 'o', 'r', 'l', 'd'), new ArrayCharStream(a).boxed().skip(6).toList());
        assertEquals(Character.valueOf('o'), new ArrayCharStream(a).boxed().elementAt(4).get());
    }

    @Test
    @Tag("slow-test")
    public void testBoxed_toListAndToArrayAllocation() {
        // Measurement only (kept out of the unit suite): the presized bulk paths allocate the result once.
        final com.sun.management.ThreadMXBean tmx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();
        final int n = 1_000_000;
        final char[] a = new char[n];
        final Random rnd = new Random(1);

        for (int i = 0; i < n; i++) {
            a[i] = (char) ('a' + rnd.nextInt(26)); // cached Character instances: only the containers are allocated
        }

        for (int i = 0; i < 20; i++) {
            new ArrayCharStream(a).boxed().toList();
            new ArrayCharStream(a).boxed().toArray(Character[]::new);
        }

        long before = tmx.getThreadAllocatedBytes(tid);
        final List<Character> list = new ArrayCharStream(a).boxed().toList();
        final long listBytes = tmx.getThreadAllocatedBytes(tid) - before;

        before = tmx.getThreadAllocatedBytes(tid);
        final Character[] array = new ArrayCharStream(a).boxed().toArray(Character[]::new);
        final long arrayBytes = tmx.getThreadAllocatedBytes(tid) - before;

        assertEquals(n, list.size());
        assertEquals(n, array.length);
        N.println("boxed().toList(): " + listBytes + " B, boxed().toArray(gen): " + arrayBytes + " B for " + n + " chars");
        // one reference array of n slots (4 or 8 bytes each) plus small objects; the element-by-element path needed > 14 MB
        assertTrue(listBytes < 9_000_000, "toList allocated " + listBytes);
        assertTrue(arrayBytes < 17_000_000, "toArray allocated " + arrayBytes);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // toMultiset() of a sorted array stream

    @Test
    public void testToMultiset_sortedArrayStream_equalsElementByElementResult() {
        for (final int size : new int[] { 0, 1, 2, 3, 100, 1000, 16384, 16385, 40000 }) {
            for (int mode = 0; mode < 3; mode++) {
                final Random rnd = new Random(31L * size + mode);
                final char[] a = new char[size];

                for (int i = 0; i < size; i++) {
                    a[i] = mode == 0 ? (char) ('a' + rnd.nextInt(26)) : mode == 1 ? (char) rnd.nextInt(65536) : (char) (0xFFFF - rnd.nextInt(2));
                }

                Arrays.sort(a);

                // reference: the same elements added one by one to a multiset created exactly as toMultiset() creates it
                final Multiset<Character> expected = new ArrayCharStream(a, true, null).toMultiset(() -> N.newMultiset(Math.min(64, size / 2)));
                final Multiset<Character> actual = new ArrayCharStream(a, true, null).toMultiset();

                assertEquals(expected.toMap(), actual.toMap());
                assertEquals(size, actual.size());
                assertEquals(new ArrayList<>(expected.elementSet()), new ArrayList<>(actual.elementSet()), "iteration order, size=" + size);

                // and the unsorted-flagged path over the same array
                final Multiset<Character> unsortedPath = new ArrayCharStream(a, false, null).toMultiset();
                assertEquals(unsortedPath.toMap(), actual.toMap());
                assertEquals(new ArrayList<>(unsortedPath.elementSet()), new ArrayList<>(actual.elementSet()));
            }
        }
    }

    @Test
    public void testToMultiset_sortedArrayStream_subRangeAndClose() {
        final char[] a = "zzaaabccccddzz".toCharArray(); // the sorted range is [2, 12)
        final AtomicInteger closed = new AtomicInteger();
        final CharStream s = new ArrayCharStream(a, 2, 12, true, null).onClose(closed::incrementAndGet);
        final Multiset<Character> ms = s.toMultiset();

        assertEquals(3, ms.getCount('a'));
        assertEquals(1, ms.getCount('b'));
        assertEquals(4, ms.getCount('c'));
        assertEquals(2, ms.getCount('d'));
        assertEquals(0, ms.getCount('z'));
        assertEquals(10, ms.size());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::toMultiset);

        // via the public API: sorted() marks its result sorted (an iterator-backed stream, which has its own run-length path)
        final Multiset<Character> viaSorted = CharStream.of("mississippi".toCharArray()).sorted().toMultiset();
        assertEquals(4, viaSorted.getCount('i'));
        assertEquals(1, viaSorted.getCount('m'));
        assertEquals(2, viaSorted.getCount('p'));
        assertEquals(4, viaSorted.getCount('s'));
    }

    // ===============================================================================================================
    // Follow-up round (sibling hints S13, S14a/b, S15, S17, S18, S19, S20)

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends CharIterator {
        private final char[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final char... values) {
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
        public char nextChar() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    // A plain (non-Ex) iterator: no bulk operations of its own.
    private static CharIterator plain(final char... values) {
        return new CharIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public char nextChar() {
                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return values[cursor++];
            }
        };
    }

    private static char[] drain(final CharIterator iter) {
        final CharList result = new CharList();

        while (iter.hasNext()) {
            result.add(iter.nextChar());
        }

        return result.toArray();
    }

    private static char[] chars(final String s) {
        return s.toCharArray();
    }

    // ---- S14(a): nothing is read from the source after an upstream hasNext() closed the stream ------------------

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, chars("abcd"));
        final CharStream stream = CharStream.of(source).flatMapArray(value -> new char[] { value, Character.toUpperCase(value) });
        source.onReach = stream::close;

        assertArrayEquals(chars("aAbB"), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, chars("abcd"));
        final CharStream stream = CharStream.of(source).flatmap(value -> Arrays.asList(value, Character.toUpperCase(value)));
        source.onReach = stream::close;

        assertArrayEquals(chars("aAbB"), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, chars("abcd"));
        final Stream<String> stream = CharStream.of(source).flatmapToObj(value -> Arrays.asList("x" + value, "y" + value));
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("xa", "ya", "xb", "yb"), result);
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, chars("abcd"));
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = CharStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "x" + value, "y" + value };
        });
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("xa", "ya", "xb", "yb"), result);
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // ---- S14(b): the mapped collection's isEmpty() / iterator() may close the stream ------------------------------

    /**
     * A two-element list whose isEmpty() (or iterator(), when {@code closeInIterator}) runs {@code action} first.
     */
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

    @Test
    public void testFlatmap_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<Character> mapped = new TriggerList<>('q', false);
        final CharStream stream = CharStream.of(plain(chars("abc"))).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new char[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Character> mapped = new TriggerList<>('q', true);
        final CharStream stream = CharStream.of(plain(chars("abc"))).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new char[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = CharStream.of(plain(chars("abc"))).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = CharStream.of(plain(chars("abc"))).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    @Test
    public void testTouchedFlatStages_regularResults() {
        // null / empty mapped values, a null Character element, long runs without output
        for (int kind = 0; kind < 2; kind++) {
            final char[] a = chars("abcabcz");
            final java.util.function.Supplier<CharStream> src = kind == 0 ? () -> CharStream.of(a) : () -> CharStream.of(plain(a));

            assertArrayEquals(chars("bccbccz"),
                    src.get().flatmap(c -> c == 'a' ? null : c == 'b' ? Arrays.asList(c) : c == 'c' ? Arrays.asList(c, c) : Arrays.asList('z')).toArray());
            assertArrayEquals(new char[] { 'b', 0, 'b', 0 },
                    src.get().flatmap(c -> c == 'b' ? Arrays.asList(c, (Character) null) : new ArrayList<Character>()).toArray());
            assertArrayEquals(chars("bccbccz"),
                    src.get().flatMapArray(c -> c == 'a' ? null : c == 'b' ? new char[] { c } : c == 'c' ? new char[] { c, c } : new char[] { 'z' }).toArray());
            assertEquals(Arrays.asList("b", "c", "c", "b", "c", "c"),
                    src.get().flatmapToObj(c -> c == 'a' || c == 'z' ? null : c == 'b' ? Arrays.asList("b") : Arrays.asList("c", "c")).toList());
            assertEquals(Arrays.asList("b", "c", "c", "b", "c", "c"),
                    src.get().flatMapArrayToObj(c -> c == 'a' || c == 'z' ? null : c == 'b' ? new String[] { "b" } : new String[] { "c", "c" }).toList());
        }

        final char[] big = new char[5000];
        Arrays.fill(big, 'a');
        big[4999] = 'b';
        assertArrayEquals(chars("b"), CharStream.of(plain(big)).flatmap(c -> c == 'a' ? new ArrayList<Character>() : Arrays.asList(c)).toArray());
        assertArrayEquals(chars("b"), CharStream.of(plain(big)).flatMapArray(c -> c == 'a' ? null : new char[] { c }).toArray());
    }

    // ---- S13: appendIfEmpty -------------------------------------------------------------------------------------------

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final CharStream stream = CharStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return CharStream.of('z');
        });
        source.onReach = stream::close;

        final CharIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextChar);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<CharIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final CharIterator source = new CharIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public char nextChar() {
                throw new NoSuchElementException();
            }
        };

        final CharStream stream = CharStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return CharStream.of((char) ('0' + call)).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(chars("1"), drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final java.util.function.Supplier<CharStream> fallback = () -> {
            supplierCalls.incrementAndGet();
            return CharStream.of('x', 'y');
        };

        assertArrayEquals(chars("ab"), CharStream.of(plain(chars("ab"))).appendIfEmpty(fallback).toArray());
        assertEquals(0, supplierCalls.get());
        assertArrayEquals(chars("xy"), CharStream.of(plain()).appendIfEmpty(fallback).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(2, CharStream.of(plain()).appendIfEmpty(fallback).count());
        assertArrayEquals(chars("y"), CharStream.of(plain()).appendIfEmpty(fallback).skip(1).toArray());
        assertEquals(0, CharStream.of(plain()).appendIfEmpty(() -> null).count());

        // closed before traversal: neither the source nor the supplier is asked
        final AtomicInteger calls = new AtomicInteger();
        final CharStream closed = CharStream.of(plain()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return CharStream.of('x');
        });
        final CharIteratorEx iter = closed.iteratorEx();
        closed.close();
        assertFalse(iter.hasNext());
        assertEquals(0, calls.get());

        // a failing supplier is reported on every call and invoked once
        final AtomicInteger failingCalls = new AtomicInteger();
        final CharIteratorEx failing = CharStream.of(plain()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("no fallback");
        }).iteratorEx();
        assertThrows(IllegalArgumentException.class, failing::hasNext);
        assertThrows(IllegalArgumentException.class, failing::hasNext);
        assertEquals(1, failingCalls.get());
    }

    // ---- S18: IteratorCharStream filter / takeWhile bulk count()/toList() -----------------------------------------

    @Test
    public void testIteratorFilterAndTakeWhile_bulkResultsEqualElementWiseResults() {
        for (final int size : new int[] { 0, 1, 2, 17, 100, 1000 }) {
            final char[] a = Arrays.copyOfRange(data(size, 13 * size + 5), PAD, PAD + size);

            for (final CharPredicate p : PREDICATES) {
                final char[] filtered = expectedFilter(a, 0, size, p);
                final char[] taken = expectedTakeWhile(a, 0, size, p);

                assertArrayEquals(filtered, CharStream.of(plain(a)).filter(p).toArray());
                assertArrayEquals(filtered, CharStream.of(plain(a)).filter(p).toCharList().toArray());
                assertEquals(filtered.length, CharStream.of(plain(a)).filter(p).count());
                assertArrayEquals(taken, CharStream.of(plain(a)).takeWhile(p).toArray());
                assertArrayEquals(taken, CharStream.of(plain(a)).takeWhile(p).toCharList().toArray());
                assertEquals(taken.length, CharStream.of(plain(a)).takeWhile(p).count());

                for (int consumed = 0; consumed <= filtered.length; consumed += Math.max(1, filtered.length / 4)) {
                    for (final boolean pending : new boolean[] { false, true }) {
                        final char[] rest = Arrays.copyOfRange(filtered, consumed, filtered.length);

                        CharIteratorEx iter = CharStream.of(plain(a)).filter(p).iteratorEx();
                        consume(iter, filtered, consumed, pending);
                        assertArrayEquals(rest, iter.toArray());
                        assertExhausted(iter);

                        iter = CharStream.of(plain(a)).filter(p).iteratorEx();
                        consume(iter, filtered, consumed, pending);
                        assertEquals(rest.length, iter.count());
                        assertExhausted(iter);
                    }
                }

                for (int consumed = 0; consumed <= taken.length; consumed += Math.max(1, taken.length / 4)) {
                    for (final boolean pending : new boolean[] { false, true }) {
                        final char[] rest = Arrays.copyOfRange(taken, consumed, taken.length);

                        CharIteratorEx iter = CharStream.of(plain(a)).takeWhile(p).iteratorEx();
                        consume(iter, taken, consumed, pending);
                        assertArrayEquals(rest, iter.toList().toArray());
                        assertExhausted(iter);

                        iter = CharStream.of(plain(a)).takeWhile(p).iteratorEx();
                        consume(iter, taken, consumed, pending);
                        assertEquals(rest.length, iter.count());
                        assertExhausted(iter);
                    }
                }
            }
        }
    }

    @Test
    public void testIteratorFilterAndTakeWhile_bulkOperationsCallThePredicateOncePerElementInOrder() {
        final char[] a = chars("abcdaXbc");
        final CharList tested = new CharList();

        assertEquals(6, CharStream.of(plain(a)).filter(c -> {
            tested.add(c);
            return c != 'a';
        }).count());
        assertArrayEquals(a, tested.toArray());

        tested.clear();
        assertArrayEquals(chars("abcda"), CharStream.of(plain(a)).takeWhile(c -> {
            tested.add(c);
            return c != 'X';
        }).toArray());
        assertArrayEquals(chars("abcdaX"), tested.toArray()); // nothing after the first rejected element is tested or read

        // takeWhile: the element after the rejected one stays in the source
        final CharIterator source = plain(a);
        assertEquals(5, CharStream.of(source).takeWhile(c -> c != 'X').count());
        assertEquals('b', source.nextChar());
    }

    @Test
    public void testIteratorFilterAndTakeWhile_predicateFailureInBulkOperationConsumesOnlyTheFailingElement() {
        final boolean[] fail = { true };
        final CharPredicate p = c -> {
            if (c == 'c' && fail[0]) {
                fail[0] = false;
                throw new IllegalStateException("boom at c");
            }

            return c < 'g';
        };

        CharIteratorEx iter = CharStream.of(plain(chars("abcdefgh"))).filter(p).iteratorEx();
        assertEquals('a', iter.nextChar());
        assertThrows(IllegalStateException.class, iter::count);
        assertArrayEquals(chars("def"), iter.toArray());
        assertExhausted(iter);

        fail[0] = true;
        iter = CharStream.of(plain(chars("abcdefgh"))).filter(p).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toList);
        assertEquals(3, iter.count());

        fail[0] = true;
        iter = CharStream.of(plain(chars("abcdefgh"))).takeWhile(p).iteratorEx();
        assertTrue(iter.hasNext()); // 'a' is looked ahead
        assertThrows(IllegalStateException.class, iter::toArray);
        assertArrayEquals(chars("def"), iter.toArray());
        assertExhausted(iter);
    }

    // ---- S15: IteratorCharStream.asIntStream bulk toArray()/toList() ------------------------------------------------

    @Test
    public void testIteratorAsIntStream_bulkToArrayAndToList() {
        for (final int size : new int[] { 0, 1, 2, 3, 100, 5000 }) {
            final char[] a = Arrays.copyOfRange(data(size, 17 * size + 3), PAD, PAD + size);
            final int[] expected = new int[size];

            for (int i = 0; i < size; i++) {
                expected[i] = a[i]; // widened without sign extension: '￿' -> 65535
            }

            // array-backed iterator (exact bulk toArray()), plain iterator, and a stage with callbacks upstream
            assertArrayEquals(expected, new IteratorCharStream(CharIteratorEx.of(a)).asIntStream().toArray());
            assertArrayEquals(expected, CharStream.of(plain(a)).asIntStream().toArray());
            assertArrayEquals(expected, CharStream.of(plain(a)).asIntStream().toIntList().toArray());
            assertEquals(size, CharStream.of(plain(a)).asIntStream().count());

            final CharList seen = new CharList();
            assertArrayEquals(expected, CharStream.of(plain(a)).onEach(seen::add).asIntStream().toArray());
            assertArrayEquals(a, seen.toArray()); // upstream callbacks still run once per element, in order

            if (size >= 3) {
                final IntIteratorEx iter = CharStream.of(plain(a)).asIntStream().iteratorEx();
                assertEquals(expected[0], iter.nextInt());
                iter.advance(1);
                assertArrayEquals(Arrays.copyOfRange(expected, 2, size), iter.toArray());
                assertFalse(iter.hasNext());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());

                assertArrayEquals(Arrays.copyOfRange(expected, 2, size), CharStream.of(plain(a)).asIntStream().skip(2).toArray());
            }
        }

        assertTrue(new IteratorCharStream(plain(chars("abc")), true, null).asIntStream().isSorted());
        assertEquals(65535, CharStream.of(plain(new char[] { '￿' })).asIntStream().toArray()[0]);
    }

    // ---- S17: ArrayCharStream.dropWhile advance(n) -------------------------------------------------------------------

    @Test
    public void testArrayDropWhile_advanceSkipsWithoutChangingResults() {
        for (final int size : new int[] { 0, 1, 2, 17, 100, 1000 }) {
            final char[] a = data(size, 23 * size + 1);
            final int from = PAD;
            final int to = PAD + size;

            for (final CharPredicate p : PREDICATES) {
                int start = from;

                while (start < to && p.test(a[start])) {
                    start++;
                }

                final char[] expected = Arrays.copyOfRange(a, start, to);

                assertArrayEquals(expected, new ArrayCharStream(a, from, to).dropWhile(p).toArray());

                for (final long n : new long[] { 0, 1, 2, 5, expected.length - 1, expected.length, expected.length + 1, Long.MAX_VALUE }) {
                    if (n < 0) {
                        continue;
                    }

                    final int skipped = (int) Math.min(n, expected.length);
                    final char[] rest = Arrays.copyOfRange(expected, skipped, expected.length);

                    assertArrayEquals(rest, new ArrayCharStream(a, from, to).dropWhile(p).skip(n).toArray());
                    assertEquals(rest.length, new ArrayCharStream(a, from, to).dropWhile(p).skip(n).count());

                    final CharIteratorEx iter = new ArrayCharStream(a, from, to).dropWhile(p).iteratorEx();
                    iter.advance(n);
                    assertArrayEquals(rest, drain(iter));
                    assertExhausted(iter);
                }

                // step(n) uses the bulk advance for its gaps
                final CharList stepped = new CharList();

                for (int i = 0; i < expected.length; i += 3) {
                    stepped.add(expected[i]);
                }

                assertArrayEquals(stepped.toArray(), new ArrayCharStream(a, from, to).dropWhile(p).step(3).toArray());
            }
        }
    }

    @Test
    public void testArrayDropWhile_advanceRunsThePredicateOnlyForThePrefix() {
        final CharList tested = new CharList();
        final CharIteratorEx iter = CharStream.of(chars("abzabcd")).dropWhile(value -> {
            tested.add(value);
            return value < 'm';
        }).iteratorEx();

        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(-1);
        iter.advance(0);
        assertEquals(0, tested.size()); // advance(n <= 0) does not start the stage

        iter.advance(2);
        assertArrayEquals(chars("abz"), tested.toArray());
        assertEquals('b', iter.nextChar());
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertArrayEquals(chars("abz"), tested.toArray());

        // a predicate that fails during the drop phase: the failing element is consumed (as without advance), and the
        // retried advance still skips n elements of the output
        final AtomicBoolean fail = new AtomicBoolean(true);
        final CharIteratorEx failing = CharStream.of(chars("abzxy")).dropWhile(value -> {
            if (value == 'b' && fail.getAndSet(false)) {
                throw new IllegalStateException("boom");
            }

            return value < 'm';
        }).iteratorEx();

        assertThrows(IllegalStateException.class, () -> failing.advance(1));
        failing.advance(1);
        assertArrayEquals(chars("xy"), drain(failing));
    }

    // ---- S19: intersection(..) once nothing can match any more ------------------------------------------------------

    /**
     * A bulk-capable source that counts the elements read one by one and the bulk advances.
     */
    private static final class CountingBulkSource extends CharIteratorEx {
        private final char[] values;
        private int cursor = 0;
        private int singleReads = 0;
        private int bulkAdvances = 0;

        CountingBulkSource(final char... values) {
            this.values = values;
        }

        @Override
        public boolean hasNext() {
            return cursor < values.length;
        }

        @Override
        public char nextChar() {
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
        final CountingBulkSource source = new CountingBulkSource(chars("dedfghi"));
        assertArrayEquals(chars("de"), new IteratorCharStream(source).intersection(Arrays.asList('e', 'd')).toArray());
        assertEquals(2, source.singleReads); // the two matches; the other five elements are skipped by one advance
        assertEquals(1, source.bulkAdvances);
        assertFalse(source.hasNext()); // the source is still consumed completely, as before

        // nothing to match at all: no element is read one by one
        for (final java.util.Collection<?> none : Arrays.asList(new ArrayList<Character>(), null, Arrays.asList(100, "e", 102L), new Multiset<Character>())) {
            final CountingBulkSource untouched = new CountingBulkSource(chars("def"));
            assertEquals(0, new IteratorCharStream(untouched).intersection(none).count());
            assertEquals(0, untouched.singleReads);
            assertFalse(untouched.hasNext());
        }

        // the iterator contract after the bulk skip
        final CountingBulkSource third = new CountingBulkSource(chars("abc"));
        final CharIteratorEx iter = new IteratorCharStream(third).intersection(Arrays.asList('a')).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals('a', iter.nextChar());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);
        assertEquals(1, third.singleReads);
    }

    @Test
    public void testIntersection_upstreamCallbacksStillRunForEveryElement() {
        final char[] source = chars("dedfghi");

        for (int kind = 0; kind < 2; kind++) {
            final CharList seen = new CharList();
            final CharStream origin = kind == 0 ? CharStream.of(source) : CharStream.of(plain(source));

            assertArrayEquals(chars("d"), origin.onEach(seen::add).intersection(Arrays.asList('d')).toArray());
            assertArrayEquals(source, seen.toArray()); // onEach has no bulk advance: every element is still read and reported

            final AtomicInteger mapped = new AtomicInteger();
            final CharStream origin2 = kind == 0 ? CharStream.of(source) : CharStream.of(plain(source));

            assertEquals(0, origin2.map(value -> {
                mapped.incrementAndGet();
                return value;
            }).intersection(new ArrayList<Character>()).count());
            assertEquals(source.length, mapped.get());
        }
    }

    @Test
    public void testIntersection_resultsMatchTheMultisetDefinition() {
        final Random rnd = new Random(19L);

        for (int round = 0; round < 500; round++) {
            final char[] source = new char[rnd.nextInt(30)];
            final List<Character> other = new ArrayList<>();

            for (int i = 0; i < source.length; i++) {
                source[i] = rnd.nextInt(7) == 0 ? '￿' : (char) ('a' + rnd.nextInt(6));
            }

            for (int i = 0, n = rnd.nextInt(8); i < n; i++) {
                other.add(rnd.nextInt(7) == 0 ? '￿' : (char) ('a' + rnd.nextInt(6)));
            }

            final List<Character> remaining = new ArrayList<>(other);
            final CharList expected = new CharList();

            for (final char value : source) {
                if (remaining.remove((Character) value)) {
                    expected.add(value);
                }
            }

            final String message = "round " + round;

            assertArrayEquals(expected.toArray(), CharStream.of(source).intersection(other).toArray(), message);
            assertArrayEquals(expected.toArray(), CharStream.of(plain(source)).intersection(Multiset.create(other)).toArray(), message);
            assertEquals(expected.size(), CharStream.of(source).intersection(other).count(), message);
            assertArrayEquals(Arrays.copyOfRange(expected.toArray(), Math.min(1, expected.size()), expected.size()),
                    CharStream.of(source).intersection(other).skip(1).toArray(), message);
        }
    }

    // ---- S20: cycled(rounds) after a failed bulk drain of the first round -------------------------------------------

    // The chars '0' .. '0' + size - 1; the read of the element at index failAt fails once.
    private static CharIterator failingOnce(final int size, final int failAt) {
        return new CharIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public char nextChar() {
                if (cursor >= size) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (char) ('0' + cursor++);
            }
        };
    }

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (CharStream stream = CharStream.of(failingOnce(5, 2)).cycled(3)) {
            final CharIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(chars("012340123401234"), iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (CharStream stream = CharStream.of(failingOnce(5, 3)).cycled(3)) {
            final CharIteratorEx iter = stream.iteratorEx();

            assertEquals('0', iter.nextChar());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read '1' and '2' without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (CharStream stream = CharStream.of(failingOnce(4, 2)).cycled(2)) {
            final CharIteratorEx iter = stream.iteratorEx();

            assertEquals('0', iter.nextChar());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element '1' was read by the failed toList(): it must still be the next element of the first round.
            assertArrayEquals(chars("1230123"), drain(iter));
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (CharStream stream = CharStream.of(failingOnce(4, 3)).cycled(3)) {
            final CharIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(chars("2301230123"), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final CharIterator source = new CharIterator() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public char nextChar() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (char) ('0' + cursor++);
            }
        };

        try (CharStream stream = CharStream.of(source).cycled(2)) {
            final CharIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(chars("012345012345"), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_bulkOperationsWithoutFailure() {
        assertArrayEquals(chars("abcabc"), CharStream.of(plain(chars("abc"))).cycled(2).toArray());
        assertEquals(9, CharStream.of(plain(chars("abc"))).cycled(3).count());
        assertArrayEquals(chars("cabc"), CharStream.of(plain(chars("abc"))).cycled(2).skip(2).toArray());
        assertEquals(0, CharStream.of(plain()).cycled(4).count());
        // a terminal that fails closes the stream as before
        final CharStream failing = CharStream.of(failingOnce(5, 2)).cycled(3);
        assertThrows(IllegalStateException.class, failing::toArray);
        assertThrows(IllegalStateException.class, failing::count);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // deep review 2026-11-30 G42 (stop-flag standard): the scan loops of flatmap and flatmapToObj read a stop flag
    // that is visible to the scanning thread when the stream is closed from another thread; the results and the close on
    // the scanning thread are as before. Ported from the Int family (g22, DeepReview20261130G22Test).
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * An endless source of the value 1. It counts its pulls, signals once a scan is well under way, and can be
     * ended by the test's cleanup so that a scan which missed the close does not spin forever.
     */
    private static final class StopFlagEndlessOnes extends CharIterator {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public char nextChar() {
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

    private static char[] stopFlagVals(final int... values) {
        final char[] a = new char[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (char) values[i];
        }

        return a;
    }

    /** n copies of value. */
    private static char[] stopFlagRepeat(final int value, final int n) {
        final char[] a = new char[n];
        Arrays.fill(a, (char) value);
        return a;
    }

    private static char[] stopFlagConcat(final char[]... arrays) {
        final CharList result = new CharList();

        for (final char[] a : arrays) {
            result.addAll(a);
        }

        return result.toArray();
    }

    @Test
    public void testFlatmap_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> CharStream.of(source).flatmap(x -> Collections.<Character> emptyList()), 0);
    }

    @Test
    public void testFlatmapToObj_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> CharStream.of(source).flatmapToObj(x -> Collections.<String> emptyList()), 0);
    }

    @Test
    public void testFlatmapStages_closeOnTheSameThreadStillStopsThem() {
        final List<Function<CharStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> stages = new ArrayList<>();
        stages.add(s -> s.flatmap(x -> x == 1 ? Collections.singletonList(x) : Collections.<Character> emptyList()));
        stages.add(s -> s.flatmapToObj(x -> x == 1 ? Collections.singletonList("a") : Collections.<String> emptyList()));

        for (int i = 0; i < stages.size(); i++) {
            final AtomicInteger pulls = new AtomicInteger();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = stages.get(i)
                    .apply(CharStream.of(stopFlagVals(1, 2, 3, 4, 5)).onEach(x -> pulls.incrementAndGet()));
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            assertTrue(iter.hasNext(), "stage " + i);
            iter.next();
            assertEquals(1, pulls.get(), "stage " + i);

            stream.close();

            assertFalse(iter.hasNext(), "stage " + i);
            assertEquals(1, pulls.get(), "stage " + i);
        }
    }

    @Test
    public void testFlatmapStages_resultsUnchanged() {
        assertArrayEquals(stopFlagVals(2, 2, 5, 5),
                CharStream.of(CharIterator.of(stopFlagVals(1, 2, 3, 4, 5))).flatmap(x -> x % 3 == 2 ? Arrays.asList(x, x) : null).toArray());
        assertEquals(Arrays.asList("2", "5"),
                CharStream.of(CharIterator.of(stopFlagVals(1, 2, 3, 4, 5)))
                        .flatmapToObj(x -> x % 3 == 2 ? Arrays.asList(String.valueOf((int) x)) : null)
                        .toList());
    }

    @Test
    public void testFlatmapStages_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            // only the elements 2 and 3 map to something
            final char[] sparse = stopFlagConcat(stopFlagRepeat(1, run), stopFlagVals(2), stopFlagRepeat(1, run), stopFlagVals(3), stopFlagRepeat(1, run));

            assertArrayEquals(stopFlagVals(2, 2, 3, 3),
                    CharStream.of(CharIterator.of(sparse))
                            .flatmap(x -> x == 1 ? (run % 2 == 0 ? null : Collections.<Character> emptyList()) : Arrays.asList(x, x))
                            .toArray(),
                    "flatmap, run " + run);
            assertEquals(Arrays.asList("2", "3"),
                    CharStream.of(CharIterator.of(sparse))
                            .flatmapToObj(x -> x == 1 ? Collections.<String> emptyList() : Arrays.asList(String.valueOf((int) x)))
                            .toList(),
                    "flatmapToObj, run " + run);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, CharStream.of(CharIterator.of(sparse)).flatmap(x -> Collections.<Character> emptyList()).count(), "flatmap count, run " + run);
            assertEquals(0, CharStream.of(CharIterator.of(sparse)).flatmapToObj(x -> Collections.<String> emptyList()).count(),
                    "flatmapToObj count, run " + run);
        }
    }
}
