package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.stream.LongStream;

public class LongListTest extends LongListTestSupport {

    @Test
    public void symmetricDifferenceDistinguishesAbsentAndExhaustedCountsAfterGrowth() {
        final LongList left = LongList.range(0, 300);
        final LongList right = LongList.of(-1, 1, 2, 1, 500, 3, 1);
        right.addAll(LongList.range(4, 300));
        assertArrayEquals(new long[] { 0, -1, 1, 1, 500 }, left.symmetricDifference(right).toArray());
        assertArrayEquals(new long[] { 0 }, left.difference(right).toArray());
        assertEquals(LongList.range(1, 300), left.intersection(right));
    }

    @Test
    public void testAdd() {
        {
            list = new LongList();
            LongList list = new LongList();
            list.addFirst(10L);
            list.addLast(30L);
            list.addFirst(0L);
            list.addLast(40L);
            assertArrayEquals(new long[] { 0L, 10L, 30L, 40L }, list.toArray());
            assertEquals(0L, list.removeFirst());
            assertEquals(40L, list.removeLast());
            assertArrayEquals(new long[] { 10L, 30L }, list.toArray());
        }
        {
            list = new LongList();
            LongList list = new LongList();
            list.add(10L);
            list.add(30L);
            list.add(1, 20L);
            assertEquals(3, list.size());
            assertArrayEquals(new long[] { 10L, 20L, 30L }, list.toArray());
            assertThrows(IndexOutOfBoundsException.class, () -> list.add(4, 40L));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 2L, 3L, 4L });
            list.add(0, 1L);
            assertEquals(4, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(2L, list.get(1));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            list.add(list.size(), 4L);
            assertEquals(4, list.size());
            assertEquals(4L, list.get(3));
        }
    }

    @Test
    public void testAdd_OutOfBounds() {
        assertThrows(IndexOutOfBoundsException.class, () -> list.add(1, 10L));
    }

    // addAll

    @Test
    public void testAddAll() {
        {
            list = new LongList();
            list.add(1L);
            list.add(4L);
            LongList other = LongList.of(2L, 3L);
            assertTrue(list.addAll(1, other));
            assertEquals(4, list.size());
            assertEquals(2L, list.get(1));
            assertEquals(3L, list.get(2));
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L);
            assertTrue(list.addAll(LongList.of(3L, 4L)));
            assertArrayEquals(new long[] { 1L, 2L, 3L, 4L }, list.toArray());
            assertFalse(list.addAll(new LongList()));
        }
        {
            list = new LongList();
            list.add(1L);
            LongList other = LongList.of(2L, 3L);
            assertTrue(list.addAll(other));
            assertEquals(3, list.size());
            assertEquals(3L, list.get(2));
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 4L);
            assertTrue(list.addAll(1, LongList.of(2L, 3L)));
            assertArrayEquals(new long[] { 1L, 2L, 3L, 4L }, list.toArray());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 4L, 5L);
            LongList toAdd = LongList.of(2L, 3L);
            assertTrue(ll.addAll(1, toAdd));
            assertEquals(5, ll.size());
            assertEquals(2L, ll.get(1));
            assertEquals(3L, ll.get(2));
            assertEquals(4L, ll.get(3));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(4L);
            assertTrue(list.addAll(1, new long[] { 2L, 3L }));
            assertEquals(4, list.size());
            assertEquals(2L, list.get(1));
        }
        {
            list = new LongList();
            list.add(1L);
            assertTrue(list.addAll(new long[] { 2L, 3L }));
            assertEquals(3, list.size());
        }
    }

    @Test
    public void testAddAll_Empty() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            LongList empty = new LongList();

            assertFalse(list.addAll(0, empty));
            assertFalse(list.addAll(1, empty));
            assertFalse(list.addAll(list.size(), empty));
        }
        {
            list = new LongList();
            list.add(1L);
            LongList empty = new LongList();
            boolean result = list.addAll(empty);

            assertFalse(result);
            assertEquals(1, list.size());
        }
        {
            list = new LongList();
            list.add(1L);
            assertFalse(list.addAll(new LongList()));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L);
            assertFalse(ll.addAll(1, LongList.of()));
            assertEquals(2, ll.size());
        }
    }

    @Test
    public void testAddAll_Null() {
        list.add(1L);
        assertFalse(list.addAll((long[]) null));
        assertEquals(1, list.size());
    }

    @Test
    public void reviewFixes20260906_addAllAtIndexSurvivesSelfAliasing() {
        // Passing the list to itself makes source and destination the same array, across a reallocation by
        // ensureCapacity. It is correct because the tail shift runs BEFORE the source copy and the two regions
        // provably never overlap (the source is [0, numNew) and the shift writes at index + numNew or later).
        // Swap those two statements and the result is wrong, so this pins the ordering, at every index.
        for (int index = 0; index <= 3; index++) {
            final LongList self = LongList.of(1L, 2L, 3L);
            self.addAll(index, self);

            assertEquals(6, self.size(), "index=" + index);

            final LongList expected = LongList.of(1L, 2L, 3L);
            final LongList inserted = LongList.of(1L, 2L, 3L);
            expected.addAll(index, LongList.of(1L, 2L, 3L));
            assertEquals(expected.toString(), self.toString(), "index=" + index);
            assertEquals(3, inserted.size());
        }

        final LongList appended = LongList.of(1L, 2L, 3L);
        appended.addAll(appended);
        assertEquals("[1, 2, 3, 1, 2, 3]", appended.toString());

        // The interesting middle case, spelled out.
        final LongList middle = LongList.of(1L, 2L, 3L);
        middle.addAll(1, middle);
        assertEquals("[1, 1, 2, 3, 2, 3]", middle.toString());
    }

    @Test
    public void testAddFirst() {
        list.add(2L);
        list.add(3L);
        list.addFirst(1L);
        assertEquals(3, list.size());
        assertEquals(1L, list.get(0));
    }

    @Test
    public void testAddLast() {
        list.add(1L);
        list.add(2L);
        list.addLast(3L);
        assertEquals(3, list.size());
        assertEquals(3L, list.get(2));
    }

    @Test
    public void testArray() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            long[] array = list.internalArray();

            array[1] = 20L;
            assertEquals(20L, list.get(1));

            list.clear();
            long[] newArray = list.internalArray();
            assertSame(array, newArray);
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            long[] array = list.toArray();
            assertEquals(3, array.length);
            assertEquals(1L, array[0]);
        }
    }

    @Test
    public void testBatch() {
        list.add(Long.MAX_VALUE);
        list.add(Long.MAX_VALUE - 1);
        list.add(Long.MIN_VALUE);

        LongList other = LongList.of(Long.MAX_VALUE, Long.MIN_VALUE + 1);

        LongList intersection = list.intersection(other);
        assertEquals(1, intersection.size());
        assertEquals(Long.MAX_VALUE, intersection.get(0));

        LongList difference = list.difference(other);
        assertEquals(2, difference.size());
        assertTrue(difference.contains(Long.MAX_VALUE - 1));
        assertTrue(difference.contains(Long.MIN_VALUE));
    }

    @Test
    public void testBatch_LargeData() {
        {
            list = new LongList();
            int size = 1000;
            LongList list1 = LongList.range(0, size);
            LongList list2 = LongList.range(size / 2, size + size / 2);

            LongList intersection = list1.intersection(list2);
            assertEquals(size / 2, intersection.size());

            LongList difference = list1.difference(list2);
            assertEquals(size / 2, difference.size());

            LongList symDiff = list1.symmetricDifference(list2);
            assertEquals(size, symDiff.size());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
            LongList retain = LongList.of(1L, 3L, 5L, 7L);
            ll.retainAll(retain);
            assertEquals(4, ll.size());
            assertEquals(1L, ll.get(0));
            assertEquals(3L, ll.get(1));
        }
    }

    @Test
    public void testBinarySearch() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            assertEquals(2, list.binarySearch(1, 4, 3L));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            assertEquals(2, list.binarySearch(3L));
            assertTrue(list.binarySearch(5L) < 0);
        }
        {
            list = new LongList();
            list.addAll(new long[] { 3L, 1L, 4L, 1L, 5L });
            int result = list.binarySearch(3L);
            assertNotNull(result);
        }
    }

    // boxed

    @Test
    public void testBoxed() {
        {
            list = new LongList();
            long[] a = { 1L, 2L, 3L };
            LongList list = LongList.of(a);
            List<Long> boxed = list.boxed();
            assertEquals(Long.valueOf(1L), boxed.get(0));
            assertEquals(Arrays.asList(1L, 2L, 3L), boxed);

            long[] toArray = list.toArray();
            assertArrayEquals(a, toArray);
            assertNotSame(a, toArray);
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            List<Long> boxed = list.boxed(1, 3);
            assertEquals(2, boxed.size());
            assertEquals(Long.valueOf(2L), boxed.get(0));
        }
    }

    @Test
    public void testBoxed_Empty() {
        List<Long> boxed = list.boxed();
        assertTrue(boxed.isEmpty());
    }

    @Test
    public void testBoxed_InvalidRange() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertThrows(IndexOutOfBoundsException.class, () -> list.boxed(2, 1));
    }

    @Test
    public void testClear() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.clear();
            assertTrue(list.isEmpty());
            assertEquals(0, list.size());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            ll.clear();
            assertEquals(0, ll.size());
            assertTrue(ll.isEmpty());
        }
    }

    @Test
    public void testCollection() {
        {
            list = new LongList();
            LongList original = LongList.of(10L, 20L, 30L);
            ArrayList<Long> result = original.toCollection(ArrayList::new);
            assertEquals(3, result.size());
            assertEquals(Long.valueOf(10L), result.get(0));
            assertEquals(Long.valueOf(20L), result.get(1));
            assertEquals(Long.valueOf(30L), result.get(2));
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
            ArrayList<Long> result = list.toCollection(1, 4, ArrayList::new);
            assertEquals(Arrays.asList(2L, 3L, 4L), result);
        }
    }

    @Test
    public void testCollection_Empty() {
        ArrayList<Long> result = list.toCollection(ArrayList::new);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testConcurrentModification() {
        list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });

        LongIterator iter = list.iterator();
        list.add(6L);

        assertTrue(iter.hasNext());
        iter.nextLong();
    }

    @Test
    public void testConstructors() {
        long[] boundaries = { Long.MIN_VALUE, (long) Integer.MIN_VALUE - 1, (long) Integer.MAX_VALUE + 1, Long.MAX_VALUE };
        LongList fullWidth = new LongList(boundaries);
        assertArrayEquals(boundaries, fullWidth.toArray());
        assertEquals(Long.MIN_VALUE, fullWidth.getFirst());
        assertEquals(Long.MAX_VALUE, fullWidth.getLast());
        {
            list = new LongList();
            LongList list = new LongList(10);
            assertEquals(0, list.size());
            assertTrue(list.isEmpty());
            assertTrue(list.internalArray().length >= 10 || list.internalArray().length == 0);
        }
        {
            list = new LongList();
            long[] array = { 1L, 2L, 3L };
            LongList list = new LongList(array);
            assertEquals(3, list.size());
            assertEquals(1L, list.get(0));
        }
        {
            list = new LongList();
            long[] array = { 1L, 2L, 3L, 4L, 5L };
            LongList list = new LongList(array, 3);
            assertEquals(3, list.size());
        }
        {
            list = new LongList();
            LongList list = new LongList();
            assertTrue(list.isEmpty());
            assertEquals(0, list.size());
        }
    }

    @Test
    public void testConstructors_InvalidSize() {
        long[] array = { 1L, 2L, 3L };
        assertThrows(IndexOutOfBoundsException.class, () -> new LongList(array, 4));
    }

    @Test
    public void testConstructors_NegativeCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new LongList(-1));
    }

    @Test
    public void testConstructors_Null() {
        {
            list = new LongList();
            assertThrows(IllegalArgumentException.class, () -> new LongList(null, 0));
        }
        {
            list = new LongList();
            assertThrows(IllegalArgumentException.class, () -> new LongList(null));
        }
    }

    @Test
    public void testContains() {
        list.add(1L);
        list.add(2L);
        assertTrue(list.contains(1L));
        assertFalse(list.contains(3L));
    }

    @Test
    public void testContains_Empty() {
        assertFalse(list.contains(1L));
    }

    // containsAll

    @Test
    public void testContainsAll() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            assertTrue(list.containsAll(new long[] { 1L, 2L }));
            assertFalse(list.containsAll(new long[] { 1L, 4L }));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            assertTrue(list.containsAll(LongList.of(1L, 2L)));
            assertFalse(list.containsAll(LongList.of(1L, 4L)));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L);
            assertTrue(ll.containsAll(new long[] { 1L, 3L }));
            assertFalse(ll.containsAll(new long[] { 1L, 9L }));
        }
    }

    @Test
    public void testContainsAll_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertTrue(list.containsAll(new LongList()));
    }

    // G051-01: containsAll set path, both orientations (this larger / argument larger), duplicates, missing values
    @Test
    public void testContainsAll_setPathBothOrientations() {
        final LongList big = LongList.of(5, 1, 9, 1, 7, 3, 3, 8, 2, 6, 4, 0);
        assertTrue(big.containsAll(LongList.of(1, 3, 3, 9)));
        assertTrue(big.containsAll(LongList.of(0, 0, 0, 0)));
        assertFalse(big.containsAll(LongList.of(1, 3, 9, 11)));
        assertFalse(big.containsAll(LongList.of(-1, 1, 3, 9)));
        assertTrue(big.containsAll(LongList.of(4, 6, 2, 8, 3)));
        assertTrue(big.containsAll(big));
        assertTrue(big.containsAll(big.copy()));
        assertTrue(big.containsAll(LongList.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9, 1, 1)));
        assertFalse(big.containsAll(LongList.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 9, 1, 1)));
        final LongList small = LongList.of(Long.MIN_VALUE, Long.MAX_VALUE, 0, -1);
        final LongList wide = LongList.of(Long.MAX_VALUE, 3, -1, 4, 5, Long.MIN_VALUE, 7, 0, 9, 10, 11);
        assertTrue(wide.containsAll(small));
        assertFalse(small.containsAll(wide));
        assertTrue(wide.containsAll(new long[] { 0, 0, -1, Long.MIN_VALUE }));
        assertFalse(wide.containsAll(new long[] { 0, 0, -1, 1 }));
        assertTrue(LongList.of(1, 2, 3, 4).containsAll(LongList.of(4, 3, 2, 1, 1, 2, 3, 4, 4, 4)));
    }

    // G051-01/02: randomized differential check of containsAll/disjoint against a naive nested scan
    @Test
    public void testContainsAllDisjoint_randomizedAgainstNaive() {
        final Random rnd = new Random(20260926L);
        for (int trial = 0; trial < 3000; trial++) {
            final long[] a = new long[rnd.nextInt(25)];
            final long[] b = new long[rnd.nextInt(25)];
            final int range = 1 + rnd.nextInt(30);
            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(range) - range / 2;
            }
            for (int i = 0; i < b.length; i++) {
                b[i] = rnd.nextInt(range) - range / 2;
            }
            final LongList la = LongList.of(a.clone());
            final LongList lb = LongList.of(b.clone());
            assertEquals(naiveContainsAllG051(a, b), la.containsAll(lb), () -> Arrays.toString(a) + " / " + Arrays.toString(b));
            assertEquals(naiveContainsAllG051(b, a), lb.containsAll(la), () -> Arrays.toString(b) + " / " + Arrays.toString(a));
            assertEquals(naiveDisjointG051(a, b), la.disjoint(lb), () -> Arrays.toString(a) + " / " + Arrays.toString(b));
            assertEquals(naiveDisjointG051(b, a), lb.disjoint(la), () -> Arrays.toString(b) + " / " + Arrays.toString(a));
            assertArrayEquals(a, la.toArray());
            assertArrayEquals(b, lb.toArray());
        }
    }

    @Test
    public void testContainsAny() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            assertTrue(list.containsAny(new long[] { 2L, 3L }));
            assertFalse(list.containsAny(new long[] { 4L, 5L }));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            assertTrue(list.containsAny(LongList.of(2L, 3L)));
            assertFalse(list.containsAny(LongList.of(4L, 5L)));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            assertTrue(ll.containsAny(LongList.of(3L, 4L)));
            assertFalse(ll.containsAny(LongList.of(4L, 5L)));
        }
    }

    @Test
    public void testContainsAny_Empty() {
        LongList other = new LongList();
        assertFalse(list.containsAny(other));
    }

    @Test
    public void testContainsDuplicates() {
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 1L);
            assertTrue(list1.containsDuplicates());

            LongList list2 = LongList.of(1L, 2L, 3L);
            assertFalse(list2.containsDuplicates());

            assertFalse(new LongList().containsDuplicates());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            assertFalse(list.containsDuplicates());
            list.add(1L);
            assertTrue(list.containsDuplicates());
        }
    }

    @Test
    public void testConversions() {
        long preciseLong = 9223372036854775807L;
        list.add(preciseLong);

        FloatList floatList = list.toFloatList();
        assertEquals(preciseLong, (long) floatList.get(0));

        DoubleList doubleList = list.toDoubleList();
        assertEquals(preciseLong, (long) doubleList.get(0));
    }

    @Test
    public void testConversionSuppliersMustProduceCollectionsForEmptyRanges() {
        assertThrows(IllegalArgumentException.class, () -> list.toCollection(0, 0, null));
        assertThrows(NullPointerException.class, () -> list.toCollection(0, 0, ignored -> null));
        assertThrows(IllegalArgumentException.class, () -> list.toMultiset(0, 0, null));
        assertThrows(NullPointerException.class, () -> list.toMultiset(0, 0, ignored -> null));
    }

    // copy

    @Test
    public void testCopy() {
        {
            list = new LongList();
            LongList list = LongList.of(0L, 1L, 2L, 3L, 4L, 5L, 6L);
            LongList copy = list.copy(1, 5);
            assertArrayEquals(new long[] { 1L, 2L, 3L, 4L }, copy.toArray());

            List<LongList> chunks = list.split(3);
            assertEquals(3, chunks.size());
            assertArrayEquals(new long[] { 0L, 1L, 2L }, chunks.get(0).toArray());
            assertArrayEquals(new long[] { 3L, 4L, 5L }, chunks.get(1).toArray());
            assertArrayEquals(new long[] { 6L }, chunks.get(2).toArray());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            LongList copy = list.copy(0, 5, 3);
            assertEquals(2, copy.size());
            assertEquals(1L, copy.get(0));
            assertEquals(4L, copy.get(1));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.add(5L);
            LongList copy = list.copy(0, 5, 2);
            assertEquals(3, copy.size());
            assertEquals(1L, copy.get(0));
            assertEquals(3L, copy.get(1));
            assertEquals(5L, copy.get(2));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            LongList copy = list.copy();
            assertEquals(list.size(), copy.size());
            copy.set(0, 99L);
            assertEquals(1L, list.get(0));
        }
    }

    @Test
    public void testCopy_Empty() {
        LongList copy = list.copy();
        assertTrue(copy.isEmpty());
        assertNotSame(list, copy);
    }

    @Test
    public void testCopy_InvalidRange() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertThrows(IndexOutOfBoundsException.class, () -> list.copy(2, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> list.copy(-1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> list.copy(1, 5));
    }

    @Test
    public void testCopy_NegativeStep() {
        list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
        LongList copy = list.copy(4, 0, -1);
        assertEquals(4, copy.size());
        assertEquals(5L, copy.get(0));
        assertEquals(4L, copy.get(1));
        assertEquals(3L, copy.get(2));
        assertEquals(2L, copy.get(3));
    }

    // copyOf

    @Test
    public void testCopyOf() {
        long[] array = { 1L, 2L, 3L, 4L, 5L };
        LongList list = LongList.copyOf(array, 1, 4);
        assertEquals(3, list.size());
        assertEquals(2L, list.get(0));
        assertEquals(4L, list.get(2));
    }

    @Test
    public void testCopyOf_InvalidRange() {
        long[] array = { 1L, 2L, 3L, 4L, 5L };
        assertThrows(IndexOutOfBoundsException.class, () -> LongList.copyOf(array, 3, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> LongList.copyOf(array, -1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> LongList.copyOf(array, 2, 10));
    }

    @Test
    public void testCopyOf_Null() {
        LongList list = LongList.copyOf(null);
        assertTrue(list.isEmpty());
    }

    @Test
    public void testDescending() {
        final LongList backed = new LongList(new long[] { 1L, 2L, 3L, 99L, 98L }, 3);
        assertEquals(LongList.of(3L, 2L, 1L), backed.copy(3, -1, -1));
        assertEquals(LongList.of(3L, 1L), backed.copy(3, -1, -2));

        final LongList padded = new LongList(10);
        padded.addAll(new long[] { 1L, 2L, 3L });
        assertEquals(LongList.of(3L, 2L, 1L), padded.copy(3, -1, -1));
    }

    @Test
    public void testDifference() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongList result = list.difference(LongList.of(2L, 4L));
            assertEquals(2, result.size());
            assertTrue(result.contains(1L));
            assertTrue(result.contains(3L));
        }
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 2L, 3L, 4L);
            LongList list2 = LongList.of(2L, 3L, 5L);
            LongList difference = list1.difference(list2);
            assertArrayEquals(new long[] { 1L, 2L, 4L }, difference.toArray());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongList result = list.difference(new long[] { 2L, 4L });
            assertEquals(2, result.size());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            LongList result = list.difference(LongList.of(1L, 2L, 3L));
            assertTrue(result.isEmpty());
        }
    }

    @Test
    public void testDifference_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        LongList result = list.difference(new LongList());
        assertEquals(3, result.size());
        assertEquals(1L, result.get(0));
        assertEquals(2L, result.get(1));
        assertEquals(3L, result.get(2));
    }

    @Test
    public void testDisjoint() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            assertTrue(list.disjoint(new long[] { 3L, 4L }));
            assertFalse(list.disjoint(new long[] { 2L, 3L }));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            assertTrue(list.disjoint(LongList.of(3L, 4L)));
            assertFalse(list.disjoint(LongList.of(2L, 3L)));
        }
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 3L);
            LongList list2 = LongList.of(4L, 5L, 6L);
            assertTrue(list1.disjoint(list2));
            LongList list3 = LongList.of(3L, 4L, 5L);
            assertFalse(list1.disjoint(list3));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            assertFalse(list.disjoint(list));
        }
    }

    // G051-02: disjoint set path, both orientations and self
    @Test
    public void testDisjoint_setPathBothOrientations() {
        final LongList big = LongList.of(10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20);
        final LongList smallNo = LongList.of(1, 2, 3, 4);
        final LongList smallYes = LongList.of(1, 2, 3, 20);
        assertTrue(big.disjoint(smallNo));
        assertTrue(smallNo.disjoint(big));
        assertFalse(big.disjoint(smallYes));
        assertFalse(smallYes.disjoint(big));
        assertFalse(big.disjoint(big));
        assertFalse(big.disjoint(big.copy()));
        assertTrue(big.disjoint(new long[] { -10, -11, -12, -13 }));
        assertFalse(big.disjoint(new long[] { -10, -11, -12, 10 }));
        assertTrue(big.containsAny(new long[] { -10, -11, -12, 10 }));
        assertFalse(big.containsAny(LongList.of(-10, -11, -12, -13, -14, -15)));
        final LongList sameSizeA = LongList.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertTrue(sameSizeA.disjoint(LongList.of(11, 12, 13, 14, 15, 16, 17, 18, 19, 20)));
        assertFalse(sameSizeA.disjoint(LongList.of(11, 12, 13, 14, 15, 16, 17, 18, 19, 1)));
    }

    @Test
    public void testDistinct() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(2L);
            list.add(3L);
            list.add(3L);
            LongList distinct = list.distinct(1, 5);
            assertEquals(2, distinct.size());
            assertTrue(distinct.contains(2L));
            assertTrue(distinct.contains(3L));
        }
        {
            list = new LongList();
            LongList original = LongList.of(3L, 1L, 2L, 1L, 3L, 2L, 4L);
            LongList distinct = original.distinct();
            assertEquals(4, distinct.size());
            assertTrue(distinct.contains(1L));
            assertTrue(distinct.contains(2L));
            assertTrue(distinct.contains(3L));
            assertTrue(distinct.contains(4L));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 2L, 3L, 3L, 3L });

            LongList distinct = list.distinct(0, list.size());
            assertEquals(3, distinct.size());
            assertEquals(1L, distinct.get(0));
            assertEquals(2L, distinct.get(1));
            assertEquals(3L, distinct.get(2));
        }
    }

    @Test
    public void testDistinct_Empty() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 2L, 3L });
            LongList result = list.distinct(1, 1);
            assertTrue(result.isEmpty());
        }
        {
            list = new LongList();
            LongList distinct = list.distinct();
            assertTrue(distinct.isEmpty());
        }
    }

    @Test
    public void testDouble() {
        list.add(1L);
        list.add(2L);
        DoubleList doubleList = list.toDoubleList();
        assertEquals(2, doubleList.size());
        assertEquals(1.0, doubleList.get(0));
    }

    @Test
    public void testEach() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            List<Long> result = new ArrayList<>();

            list.forEach(4, 1, result::add);

            assertEquals(3, result.size());
            assertEquals(5L, result.get(0));
            assertEquals(4L, result.get(1));
            assertEquals(3L, result.get(2));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            final long[] sum = { 0 };
            list.forEach(1, 3, x -> sum[0] += x);
            assertEquals(5L, sum[0]);
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            final long[] sum = { 0 };
            list.forEach(x -> sum[0] += x);
            assertEquals(6L, sum[0]);
        }
    }

    @Test
    public void testEach_Empty() {
        List<Long> result = new ArrayList<>();
        list.forEach(result::add);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testEach_Null() {
        // Empty lists do not evaluate callbacks; non-empty lists fail naturally when invoking them.
        final LongList empty = new LongList();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> empty.forEach((com.landawn.abacus.util.function.LongConsumer) null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> empty.removeIf((com.landawn.abacus.util.function.LongPredicate) null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> empty.replaceIf((com.landawn.abacus.util.function.LongPredicate) null, 0L));

        final LongList nonEmpty = LongList.of(1L, 2L);
        assertThrows(IllegalArgumentException.class, () -> nonEmpty.forEach((com.landawn.abacus.util.function.LongConsumer) null));
        assertThrows(IllegalArgumentException.class, () -> nonEmpty.removeIf((com.landawn.abacus.util.function.LongPredicate) null));
        assertThrows(IllegalArgumentException.class, () -> nonEmpty.replaceIf((com.landawn.abacus.util.function.LongPredicate) null, 0L));
    }

    @Test
    public void testEmpty() {
        assertFalse(list.remove(1L));
        assertFalse(list.removeAllOccurrences(1L));
        assertFalse(list.removeIf(x -> true));
        assertFalse(list.removeDuplicates());
        assertFalse(list.containsDuplicates());
        assertTrue(list.isSorted());

        list.sort();
        list.reverse();
        list.shuffle();

        assertTrue(list.isEmpty());
    }

    @Test
    public void testEnsureCapacity_LargeData() {
        // Test adding many elements beyond initial capacity
        LongList ll = new LongList(2);
        for (int i = 0; i < 100; i++) {
            ll.add(i);
        }
        assertEquals(100, ll.size());
        assertEquals(0L, ll.get(0));
        assertEquals(99L, ll.get(99));
    }

    @Test
    public void testEquals() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            LongList other = LongList.of(1L, 2L);
            assertTrue(list.equals(other));
        }
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 3L);
            LongList list2 = LongList.of(1L, 2L, 3L);
            LongList list3 = LongList.of(3L, 2L, 1L);

            assertEquals(list1, list2);
            assertEquals(list1.hashCode(), list2.hashCode());

            assertNotEquals(list1, list3);
            assertNotEquals(list1.hashCode(), list3.hashCode());

            assertNotEquals(list1, null);
            assertNotEquals(list1, new Object());
        }
    }

    // fill

    @Test
    public void testFill() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.fill(1, 3, 99L);
            assertEquals(1L, list.get(0));
            assertEquals(99L, list.get(1));
            assertEquals(99L, list.get(2));
            assertEquals(4L, list.get(3));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.fill(99L);
            assertEquals(99L, list.get(0));
            assertEquals(99L, list.get(1));
            assertEquals(99L, list.get(2));
        }
    }

    @Test
    public void testFill_Empty() {
        list.fill(10L);
        assertTrue(list.isEmpty());
    }

    @Test
    public void testFill_InvalidRange() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertThrows(IndexOutOfBoundsException.class, () -> list.fill(2, 1, 10L));
    }

    @Test
    public void testFirst() {
        {
            list = new LongList();
            LongList list = LongList.of(10L, 20L, 30L);
            assertEquals(10L, list.first().getAsLong());
            assertEquals(30L, list.last().getAsLong());
            assertTrue(new LongList().first().isEmpty());
            assertTrue(new LongList().last().isEmpty());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            OptionalLong first = list.first();
            assertTrue(first.isPresent());
            assertEquals(1L, first.get());
        }
    }

    @Test
    public void testFirst_Empty() {
        OptionalLong first = list.first();
        assertFalse(first.isPresent());
    }

    @Test
    public void testFloat() {
        list.add(1L);
        list.add(2L);
        FloatList floatList = list.toFloatList();
        assertEquals(2, floatList.size());
        assertEquals(1.0f, floatList.get(0));
    }

    @Test
    public void testRangedForEachRejectsNullActionForEmptyRange() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> list.forEach(0, 0, (java.util.function.LongConsumer) null));
    }

    @Test
    public void reviewFixes20260911_descendingForEachClampsTheStartToTheLastElement() {
        // The reverse form accepts fromIndex == size() and starts at size() - 1. The javadoc claimed the
        // iteration "starts from fromIndex", which is wrong for exactly that value; copy(int,int,int) two
        // hundred lines away already documented the same clamp.
        final LongList source = LongList.of(10L, 20L, 30L, 40L, 50L);

        final LongList fromSize = new LongList();
        source.forEach(source.size(), -1, fromSize::add);
        assertEquals("[50, 40, 30, 20, 10]", fromSize.toString());

        final LongList fromLast = new LongList();
        source.forEach(source.size() - 1, -1, fromLast::add);
        assertEquals(fromSize.toString(), fromLast.toString());

        // The clamp is not special to toIndex == -1.
        final LongList clampedMidRange = new LongList();
        source.forEach(source.size(), 1, clampedMidRange::add);
        assertEquals("[50, 40, 30]", clampedMidRange.toString());

        // One past size() is still rejected.
        assertThrows(IndexOutOfBoundsException.class, () -> source.forEach(source.size() + 1, -1, x -> {
        }));
    }

    @Test
    public void testFrequency() {
        list.add(1L);
        list.add(2L);
        list.add(1L);
        list.add(3L);
        list.add(1L);
        assertEquals(3, list.frequency(1L));
        assertEquals(0, list.frequency(4L));
    }

    @Test
    public void testGetSet() {
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L);
            assertEquals(2L, list.get(1));
            long oldValue = list.set(1, 99L);
            assertEquals(2L, oldValue);
            assertEquals(99L, list.get(1));
            assertThrows(IndexOutOfBoundsException.class, () -> list.get(3));
            assertThrows(IndexOutOfBoundsException.class, () -> list.set(3, 100L));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            java.util.Set<Long> set = list.toSet();
            assertEquals(2, set.size());
            assertTrue(set.contains(1L));
            assertTrue(set.contains(2L));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(2L);
            java.util.Set<Long> set = list.toSet(1, 4);
            assertEquals(2, set.size());
        }
    }

    @Test
    public void testGetSet_OutOfBounds() {
        {
            list = new LongList();
            list.add(10L);
            assertThrows(IndexOutOfBoundsException.class, () -> list.get(1));
        }
        {
            list = new LongList();
            assertThrows(IndexOutOfBoundsException.class, () -> list.set(0, 10L));
        }
    }

    @Test
    public void testGetFirst() {
        {
            list = new LongList();
            LongList list = LongList.of(10L, 20L, 30L);
            assertEquals(10L, list.getFirst());
            assertEquals(30L, list.getLast());
            assertThrows(NoSuchElementException.class, () -> new LongList().getFirst());
            assertThrows(NoSuchElementException.class, () -> new LongList().getLast());
        }
        {
            list = new LongList();
            list.add(5L);
            assertEquals(5L, list.getFirst());
            assertEquals(5L, list.getLast());
        }
    }

    @Test
    public void testGetFirst_Empty() {
        assertThrows(NoSuchElementException.class, () -> list.getFirst());
    }

    @Test
    public void testGetLast() {
        list.add(1L);
        list.add(2L);
        assertEquals(2L, list.getLast());
    }

    @Test
    public void testGetLast_Empty() {
        assertThrows(NoSuchElementException.class, () -> list.getLast());
    }

    @Test
    public void testHashCode() {
        list.add(1L);
        list.add(2L);
        LongList other = LongList.of(1L, 2L);
        assertEquals(list.hashCode(), other.hashCode());
    }

    @Test
    public void testIndexOf() {
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L, 2L, 1L);
            assertEquals(0, list.indexOf(1L));
            assertEquals(1, list.indexOf(2L));
            assertEquals(3, list.indexOf(2L, 2));
            assertEquals(-1, list.indexOf(4L));
            assertEquals(4, list.lastIndexOf(1L));
            assertEquals(3, list.lastIndexOf(2L));
            assertEquals(1, list.lastIndexOf(2L, 2));
            assertEquals(-1, list.lastIndexOf(4L));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 2L, 5L });

            assertEquals(3, list.indexOf(2L, 2));
            assertEquals(-1, list.indexOf(2L, 4));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            assertEquals(2, list.indexOf(1L, 1));
        }
    }

    @Test
    public void testIndexOf_OutOfBounds() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertEquals(-1, list.indexOf(1L, 10));
    }

    @Test
    public void testIntersection() {
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 2L, 3L, 4L);
            LongList list2 = LongList.of(2L, 3L, 5L, 2L);
            LongList intersection = list1.intersection(list2);
            intersection.sort();
            assertArrayEquals(new long[] { 2L, 2L, 3L }, intersection.toArray());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongList result = list.intersection(LongList.of(2L, 3L, 4L));
            assertEquals(2, result.size());
            assertTrue(result.contains(2L));
            assertTrue(result.contains(3L));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L);
            LongList result = ll.intersection(new long[] { 2L, 4L, 6L });
            assertEquals(2, result.size());
            assertTrue(result.contains(2L));
            assertTrue(result.contains(4L));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            LongList result = list.intersection(LongList.of(4L, 5L, 6L));
            assertTrue(result.isEmpty());
        }
    }

    @Test
    public void testIntersection_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        LongList result = list.intersection(new LongList());
        assertTrue(result.isEmpty());
    }

    @Test
    public void testIsEmpty_Empty() {
        assertTrue(list.isEmpty());
        list.add(1L);
        assertFalse(list.isEmpty());
    }

    @Test
    public void testIsSorted() {
        list.add(1L);
        list.add(2L);
        list.add(3L);
        assertTrue(list.isSorted());
    }

    @Test
    public void testIterator() {
        list.add(1L);
        list.add(2L);
        list.add(3L);
        LongIterator iter = list.iterator();
        assertTrue(iter.hasNext());
        assertEquals(1L, iter.nextLong());
        assertTrue(iter.hasNext());
        assertEquals(2L, iter.nextLong());
        assertTrue(iter.hasNext());
        assertEquals(3L, iter.nextLong());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testIterator_Empty() {
        LongIterator iter = list.iterator();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, () -> iter.nextLong());
    }

    @Test
    public void testLarge() {
        long largeValue1 = Integer.MAX_VALUE + 1L;
        long largeValue2 = Integer.MAX_VALUE + 2L;

        list.add(largeValue1);
        list.add(largeValue2);

        assertEquals(largeValue1, list.get(0));
        assertEquals(largeValue2, list.get(1));

        assertTrue(list.contains(largeValue1));
        assertEquals(0, list.indexOf(largeValue1));
    }

    @Test
    public void testLarge_LargeData() {
        int size = 10000;
        for (int i = 0; i < size; i++) {
            list.add(i);
        }

        assertEquals(size, list.size());
        assertEquals(0L, list.get(0));
        assertEquals(size - 1, list.get(size - 1));
    }

    @Test
    public void testLast() {
        list.add(1L);
        list.add(2L);
        OptionalLong last = list.last();
        assertTrue(last.isPresent());
        assertEquals(2L, last.get());
    }

    @Test
    public void testLast_Empty() {
        OptionalLong last = list.last();
        assertFalse(last.isPresent());
    }

    @Test
    public void testLastIndexOf() {
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 2L, 1L);
            assertEquals(3, ll.lastIndexOf(2L, 4));
            assertEquals(1, ll.lastIndexOf(2L, 2));
            assertEquals(-1, ll.lastIndexOf(99L, 4));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            list.add(2L);
            assertEquals(1, list.lastIndexOf(2L, 2));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 2L, 5L });

            assertEquals(1, list.lastIndexOf(2L, 2));
            assertEquals(-1, list.lastIndexOf(5L, 3));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            assertEquals(2, list.lastIndexOf(1L));
        }
    }

    @Test
    public void testLastIndexOf_Empty() {
        assertEquals(-1, list.lastIndexOf(1L));
    }

    @Test
    public void testList() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            List<Long> boxedList = list.toList(1, 3);
            assertEquals(2, boxedList.size());
            assertEquals(Long.valueOf(2L), boxedList.get(0));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            List<Long> boxedList = list.toList();
            assertEquals(2, boxedList.size());
            assertEquals(Long.valueOf(1L), boxedList.get(0));
        }
    }

    @Test
    public void testLong() {
        {
            list = new LongList();
            list.add(Long.MIN_VALUE);
            list.add(0L);
            list.add(Long.MAX_VALUE);

            assertEquals(Long.MIN_VALUE, list.get(0));
            assertEquals(0L, list.get(1));
            assertEquals(Long.MAX_VALUE, list.get(2));

            OptionalLong min = list.min();
            assertTrue(min.isPresent());
            assertEquals(Long.MIN_VALUE, min.getAsLong());

            OptionalLong max = list.max();
            assertTrue(max.isPresent());
            assertEquals(Long.MAX_VALUE, max.getAsLong());
        }
        {
            list = new LongList();
            long bigValue1 = (long) Integer.MAX_VALUE * 2;
            long bigValue2 = (long) Integer.MIN_VALUE * 2;

            list.add(bigValue1);
            list.add(bigValue2);
            list.add(0L);

            assertTrue(list.contains(bigValue1));
            assertTrue(list.contains(bigValue2));

            list.sort();
            assertEquals(bigValue2, list.get(0));
            assertEquals(0L, list.get(1));
            assertEquals(bigValue1, list.get(2));
        }
    }

    @Test
    public void testLong_Overflow() {
        list.add(Long.MAX_VALUE);
        list.add(Long.MAX_VALUE);

        list.replaceAll(x -> x + 1);
        assertEquals(Long.MIN_VALUE, list.get(0));
        assertEquals(Long.MIN_VALUE, list.get(1));
    }

    @Test
    public void testMax() {
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(5L);
            list.add(2L);
            OptionalLong max = list.max(1, 3);
            assertTrue(max.isPresent());
            assertEquals(5L, max.get());
        }
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(2L);
            assertEquals(3L, list.max().get());
        }
    }

    @Test
    public void testMedian() {
        {
            list = new LongList();
            list.add(1L);
            list.add(3L);
            list.add(2L);
            list.add(5L);
            OptionalLong median = list.lowerMedian(0, 3);
            assertTrue(median.isPresent());
            assertEquals(2L, median.get());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L });
            OptionalLong median = list.lowerMedian();
            assertTrue(median.isPresent());
            assertEquals(2L, median.getAsLong());
        }
    }

    @Test
    public void testMin() {
        {
            list = new LongList();
            LongList list = LongList.of(3L, 1L, 4L, 1L, 5L, 9L, 2L, 6L, 5L);
            assertEquals(1L, list.min().getAsLong());
            assertEquals(9L, list.max().getAsLong());
            assertEquals(4L, list.lowerMedian().getAsLong());

            LongList emptyList = new LongList();
            assertTrue(emptyList.min().isEmpty());
            assertTrue(emptyList.max().isEmpty());
            assertTrue(emptyList.lowerMedian().isEmpty());
        }
        {
            list = new LongList();
            list.add(5L);

            OptionalLong min = list.min();
            assertTrue(min.isPresent());
            assertEquals(5L, min.getAsLong());

            OptionalLong max = list.max();
            assertTrue(max.isPresent());
            assertEquals(5L, max.getAsLong());

            OptionalLong median = list.lowerMedian();
            assertTrue(median.isPresent());
            assertEquals(5L, median.getAsLong());
        }
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(5L);
            list.add(2L);
            OptionalLong min = list.min(1, 3);
            assertTrue(min.isPresent());
            assertEquals(1L, min.get());
        }
    }

    @Test
    public void testMin_Empty() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });

            assertFalse(list.min(1, 1).isPresent());
            assertFalse(list.max(1, 1).isPresent());
            assertFalse(list.lowerMedian(1, 1).isPresent());
        }
        {
            list = new LongList();
            assertTrue(list.min().isEmpty());
        }
    }

    @Test
    public void testMoveRange() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            list.moveRange(0, 2, 3);
            assertEquals(5, list.size());
            assertEquals(3L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(5L, list.get(2));
            assertEquals(1L, list.get(3));
            assertEquals(2L, list.get(4));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.moveRange(0, 2, 2);
            assertEquals(3L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(1L, list.get(2));
            assertEquals(2L, list.get(3));
        }
    }

    @Test
    public void testMultiset() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            list.add(3L);
            Multiset<Long> multiset = list.toMultiset(0, 4, n -> new Multiset<>());
            assertEquals(4, multiset.size());
            assertEquals(3, multiset.countOfDistinctElements());
            assertEquals(2, multiset.getCount(1L));
        }
        {
            list = new LongList();
            LongList original = LongList.of(1L, 2L, 2L, 3L);
            Multiset<Long> multiset = original.toMultiset(Multiset::new);
            assertEquals(1, multiset.getCount(Long.valueOf(1L)));
            assertEquals(2, multiset.getCount(Long.valueOf(2L)));
            assertEquals(1, multiset.getCount(Long.valueOf(3L)));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            Multiset<Long> multiset = list.toMultiset();
            assertEquals(3, multiset.size());
            assertEquals(2, multiset.countOfDistinctElements());
            assertEquals(2, multiset.getCount(1L));
        }
        {
            list = new LongList();
            LongList original = LongList.of(1L, 2L, 2L, 3L, 3L, 3L);
            Multiset<Long> multiset = original.toMultiset(1, 5);
            assertEquals(2, multiset.getCount(Long.valueOf(2L)));
            assertEquals(2, multiset.getCount(Long.valueOf(3L)));
        }
    }

    @Test
    public void testMultiset_Empty() {
        {
            list = new LongList();
            LongList original = LongList.of(1L, 2L, 3L);
            Multiset<Long> multiset = original.toMultiset(1, 1);
            assertEquals(0, multiset.size());
        }
        {
            list = new LongList();
            Multiset<Long> multiset = list.toMultiset(Multiset::new);
            assertEquals(0, multiset.size());
        }
    }

    @Test
    public void testNegative() {
        list.addAll(new long[] { -5L, -3L, -1L, 0L, 1L, 3L, 5L });

        OptionalLong min = list.min();
        assertTrue(min.isPresent());
        assertEquals(-5L, min.getAsLong());

        list.sort();
        assertEquals(-5L, list.get(0));
        assertEquals(5L, list.get(6));

        assertEquals(2, list.indexOf(-1L));
        assertEquals(3, list.binarySearch(0L));
    }

    @Test
    public void testOf() {
        {
            list = new LongList();
            long[] a = { 1L, 2L, 3L, 4L, 5L };
            LongList list = LongList.of(a, 3);
            assertEquals(3, list.size());
            assertArrayEquals(new long[] { 1L, 2L, 3L }, list.toArray());
            assertThrows(IndexOutOfBoundsException.class, () -> LongList.of(a, 6));
        }
        {
            list = new LongList();
            LongList list = LongList.of(new long[] { 1L, 2L, 3L }, 2);
            assertEquals(2, list.size());
        }
        {
            list = new LongList();
            LongList list = LongList.of();
            assertTrue(list.isEmpty());
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L);
            assertEquals(3, list.size());
            assertEquals(2L, list.get(1));
        }
    }

    @Test
    public void testOf_Null() {
        {
            list = new LongList();
            assertThrows(IndexOutOfBoundsException.class, () -> LongList.of(null, 5));
        }
        {
            list = new LongList();
            LongList list = LongList.of((long[]) null);
            assertTrue(list.isEmpty());
        }
    }

    @Test
    public void testOther() {
        LongList list = LongList.of(10L, 20L, 30L);
        FloatList floatList = list.toFloatList();
        assertArrayEquals(new float[] { 10.0f, 20.0f, 30.0f }, floatList.toArray());
    }

    @Test
    public void testParallelSort() {
        {
            list = new LongList();
            list.addAll(new long[] { 3L, 1L, 2L });
            list.parallelSort();
            assertTrue(list.isSorted());
        }
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(2L);
            list.parallelSort();
            assertEquals(1L, list.get(0));
            assertEquals(2L, list.get(1));
            assertEquals(3L, list.get(2));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(5L, 3L, 1L, 4L, 2L);
            ll.parallelSort();
            assertEquals(1L, ll.get(0));
            assertEquals(5L, ll.get(4));
        }
    }

    @Test
    public void testRandom() {
        LongList list = LongList.random(5);
        assertEquals(5, list.size());
    }

    // range

    @Test
    public void testRange() {
        {
            list = new LongList();
            LongList list = LongList.rangeClosed(Long.MIN_VALUE, Long.MIN_VALUE + 4);
            assertEquals(5, list.size());
            assertEquals(Long.MIN_VALUE, list.get(0));
            assertEquals(Long.MIN_VALUE + 4, list.get(4));
        }
        {
            list = new LongList();
            LongList list = LongList.range(Long.MAX_VALUE - 5, Long.MAX_VALUE);
            assertEquals(5, list.size());
            assertEquals(Long.MAX_VALUE - 5, list.get(0));
            assertEquals(Long.MAX_VALUE - 1, list.get(4));
        }
        {
            list = new LongList();
            LongList list = LongList.range(0L, 10L, 2L);
            assertEquals(5, list.size());
            assertEquals(0L, list.get(0));
            assertEquals(8L, list.get(4));
        }
        {
            list = new LongList();
            LongList list = LongList.rangeClosed(0L, 10L, 2L);
            assertEquals(6, list.size());
            assertEquals(10L, list.get(5));
        }
        {
            list = new LongList();
            LongList list = LongList.range(1L, 5L);
            assertEquals(4, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(4L, list.get(3));
        }
        {
            list = new LongList();
            LongList list = LongList.rangeClosed(1L, 5L);
            assertEquals(5, list.size());
            assertEquals(5L, list.get(4));
        }
    }

    @Test
    public void testRange_NegativeStep() {
        LongList list = LongList.range(5L, 0L, -1L);
        assertEquals(5, list.size());
        assertEquals(5L, list.get(0));
        assertEquals(1L, list.get(4));
    }

    @Test
    public void testRange_ZeroStep() {
        assertThrows(IllegalArgumentException.class, () -> LongList.range(1L, 10L, 0L));
    }

    @Test
    public void testRemove() {
        list.add(10L);
        list.add(20L);
        list.add(10L);
        assertTrue(list.remove(10L));
        assertEquals(2, list.size());
        assertEquals(20L, list.get(0));
    }

    // removeAll

    @Test
    public void testRemoveAll() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongList toRemove = LongList.of(2L, 3L);
            assertTrue(list.removeAll(toRemove));
            assertEquals(1, list.size());
            assertEquals(1L, list.get(0));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L, 5L);
            ll.removeAll(LongList.of(2L, 4L));
            assertEquals(3, ll.size());
            assertFalse(ll.contains(2L));
            assertFalse(ll.contains(4L));
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L, 4L, 5L, 2L);
            LongList toRemove = LongList.of(2L, 4L, 6L);
            assertTrue(list.removeAll(toRemove));
            assertArrayEquals(new long[] { 1L, 3L, 5L }, list.toArray());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            assertTrue(list.removeAll(new long[] { 2L, 3L }));
            assertEquals(1, list.size());
        }
    }

    @Test
    public void testRemoveAll_Empty() {
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            assertFalse(ll.removeAll(LongList.of()));
            assertEquals(3, ll.size());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            assertFalse(ll.removeAll(new long[0]));
            assertEquals(3, ll.size());
        }
    }

    @Test
    public void testRemoveAll_SharedBackingArray() {
        final long[] shared = { 1, 2, 3, 1 };
        final LongList values = LongList.of(shared);
        final LongList removed = LongList.of(shared, 2);

        assertTrue(values.removeAll(removed));
        assertArrayEquals(new long[] { 3 }, values.toArray());
    }

    @Test
    public void reviewFixes20260906_retainAllClearsWhereRemoveAllIsANoOp() {
        // Every class in this family documents it, and nothing anywhere pinned it: a null/empty
        // argument makes retainAll CLEAR the list (nothing can be retained), while the identically-shaped
        // removeAll leaves it untouched. Both overloads, both directions.
        final LongList a = LongList.of(1L, 2L, 3L);
        assertFalse(a.removeAll((LongList) null), "removeAll(null) is a no-op");
        assertEquals(3, a.size());
        assertFalse(a.removeAll((long[]) null));
        assertFalse(a.removeAll(new long[0]));
        assertFalse(a.removeAll(new LongList()));
        assertEquals(3, a.size(), "no removeAll overload may change the list for an empty argument");

        final LongList b = LongList.of(1L, 2L, 3L);
        assertTrue(b.retainAll((LongList) null), "retainAll(null) clears a non-empty list, and reports the change");
        assertEquals(0, b.size());

        final LongList c = LongList.of(1L, 2L, 3L);
        assertTrue(c.retainAll((long[]) null));
        assertEquals(0, c.size());

        final LongList d = LongList.of(1L, 2L, 3L);
        assertTrue(d.retainAll(new long[0]));
        assertEquals(0, d.size());

        final LongList e = LongList.of(1L, 2L, 3L);
        assertTrue(e.retainAll(new LongList()));
        assertEquals(0, e.size());

        // Clearing an ALREADY empty list changes nothing, so it reports false.
        final LongList empty = new LongList();
        assertFalse(empty.retainAll((LongList) null));
        assertEquals(0, empty.size());

        // A non-empty argument still behaves normally.
        final LongList f = LongList.of(1L, 2L, 3L);
        assertTrue(f.retainAll(LongList.of(1L)));
        assertEquals(1, f.size());
    }

    @Test
    public void testRemoveAllOccurrences() {
        {
            list = new LongList();
            list.add(10L);
            list.add(20L);
            list.add(10L);
            list.add(30L);
            assertTrue(list.removeAllOccurrences(10L));
            assertEquals(2, list.size());
            assertEquals(20L, list.get(0));
            assertEquals(30L, list.get(1));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            assertFalse(list.removeAllOccurrences(5L));
            assertEquals(3, list.size());
        }
    }

    @Test
    public void testRemoveAllOccurrences_Empty() {
        assertFalse(list.removeAllOccurrences(5L));
    }

    @Test
    public void testRemoveAt() {
        {
            list = new LongList();
            final LongList padded = new LongList(32);
            padded.addAll(new long[] { 10L, 20L, 30L, 40L, 50L });
            final long[] backingArray = padded.internalArray();

            padded.removeAllAt(3, 1, 3, 1);

            assertSame(backingArray, padded.internalArray());
            assertArrayEquals(new long[] { 10L, 30L, 50L }, padded.toArray());
            assertEquals(0L, backingArray[3]);
            assertEquals(0L, backingArray[4]);
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });

            assertEquals(1L, list.removeAt(0));
            assertEquals(4, list.size());
            assertEquals(2L, list.get(0));

            assertEquals(5L, list.removeAt(list.size() - 1));
            assertEquals(3, list.size());
            assertEquals(4L, list.get(list.size() - 1));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.removeAllAt(1, 3);
            assertEquals(2, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(3L, list.get(1));
        }
    }

    @Test
    public void testRemoveAt_OutOfBounds() {
        assertThrows(IndexOutOfBoundsException.class, () -> list.removeAt(0));
    }

    @Test
    public void testRemoveAt_Empty() {
        list.removeAllAt();
        assertTrue(list.isEmpty());

        list.addAll(new long[] { 1L, 2L, 3L });
        list.removeAllAt();
        assertEquals(3, list.size());
    }

    @Test
    public void testRemoveDuplicates() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 1L, 2L, 2L, 2L, 3L, 3L, 4L, 5L, 5L });
            assertTrue(list.removeDuplicates());
            assertEquals(5, list.size());
            for (int i = 1; i <= 5; i++) {
                assertEquals(i, list.get(i - 1));
            }
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(1L);
            list.add(3L);
            list.add(2L);
            assertTrue(list.removeDuplicates());
            assertEquals(3, list.size());
        }
    }

    // G051-03: removeDuplicates unsorted path keeps first occurrences in order and clears the tail
    @Test
    public void testRemoveDuplicates_unsortedKeepsFirstOccurrenceOrder() {
        final LongList l = LongList.of(5, 3, 5, 1, 3, 9, 1, Long.MIN_VALUE, 5, Long.MIN_VALUE, 0, 0);
        assertTrue(l.removeDuplicates());
        assertEquals(LongList.of(5, 3, 1, 9, Long.MIN_VALUE, 0), l);
        for (int i = l.size(); i < 12; i++) {
            assertEquals(0L, l.internalArray()[i]);
        }
        final LongList noDup = LongList.of(3, 1, 2);
        assertFalse(noDup.removeDuplicates());
        assertEquals(LongList.of(3, 1, 2), noDup);
        final Random rnd = new Random(7L);
        for (int trial = 0; trial < 500; trial++) {
            final long[] a = new long[rnd.nextInt(40)];
            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(12);
            }
            final List<Long> expected = new ArrayList<>();
            for (final long x : a) {
                if (!expected.contains(x)) {
                    expected.add(x);
                }
            }
            final LongList actual = LongList.of(a.clone());
            assertEquals(expected.size() != a.length, actual.removeDuplicates());
            assertEquals(expected, actual.boxed());
        }
    }

    @Test
    public void testRemoveFirst() {
        list.add(5L);
        assertEquals(5L, list.removeFirst());
        assertTrue(list.isEmpty());

        list.add(10L);
        assertEquals(10L, list.removeLast());
        assertTrue(list.isEmpty());
    }

    @Test
    public void testRemoveFirst_Empty() {
        assertThrows(NoSuchElementException.class, () -> list.removeFirst());
    }

    @Test
    public void testRemoveIf() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            assertTrue(list.removeIf(x -> x % 2 == 0));
            assertEquals(2, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(3L, list.get(1));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            assertFalse(list.removeIf(x -> x > 10));
            assertEquals(3, list.size());
        }
    }

    @Test
    public void testRemoveLast() {
        list.add(1L);
        list.add(2L);
        long removed = list.removeLast();
        assertEquals(2L, removed);
        assertEquals(1, list.size());
    }

    @Test
    public void testRemoveLast_Empty() {
        assertThrows(NoSuchElementException.class, () -> list.removeLast());
    }

    @Test
    public void testRemoveRange() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.removeRange(1, 3);
            assertEquals(2, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(4L, list.get(1));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            list.removeRange(0, 3);
            assertTrue(list.isEmpty());
        }
    }

    @Test
    public void testRemoveRange_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        list.removeRange(1, 1);
        assertEquals(3, list.size());
    }

    @Test
    public void testRepeat() {
        LongList list = LongList.repeat(5L, 3);
        assertEquals(3, list.size());
        assertEquals(5L, list.get(0));
        assertEquals(5L, list.get(2));
    }

    // replaceAll

    @Test
    public void testReplaceAll() {
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 1L, 3L, 1L);
            int count = list.replaceAll(1L, 99L);
            assertEquals(3, count);
            assertArrayEquals(new long[] { 99L, 2L, 99L, 3L, 99L }, list.toArray());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.replaceAll(x -> x * 2);
            assertEquals(2L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(6L, list.get(2));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });

            list.replaceAll(x -> x * 2);
            assertEquals(2L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(10L, list.get(4));
        }
    }

    @Test
    public void testReplaceAll_Empty() {
        LongList ll = LongList.of();
        assertEquals(0, ll.replaceAll(1L, 2L));
    }

    @Test
    public void testReplaceAll_Null() {
        LongList nonEmpty = LongList.of(1L, 2L, 3L);
        assertThrows(IllegalArgumentException.class, () -> nonEmpty.replaceAll((com.landawn.abacus.util.function.LongUnaryOperator) null));

        LongList empty = new LongList();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> empty.replaceAll((com.landawn.abacus.util.function.LongUnaryOperator) null));
    }

    @Test
    public void testReplaceIf() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            assertTrue(list.replaceIf(x -> x % 2 == 0, 99L));
            assertEquals(99L, list.get(1));
            assertEquals(99L, list.get(3));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            boolean result = list.replaceIf(x -> false, 10L);
            assertFalse(result);
        }
    }

    @Test
    public void testReplaceRange() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            LongList replacement = LongList.of(99L);
            list.replaceRange(1, 3, replacement);
            assertEquals(3, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(99L, list.get(1));
            assertEquals(4L, list.get(2));
        }
        {
            list = new LongList();
            LongList list = LongList.of(0L, 1L, 2L, 3L, 4L, 5L);
            LongList replacement = LongList.of(99L, 98L);
            list.replaceRange(2, 4, replacement);
            assertArrayEquals(new long[] { 0L, 1L, 99L, 98L, 4L, 5L }, list.toArray());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            long[] replacement = { 10L, 20L };

            list.replaceRange(1, 3, replacement);
            assertEquals(5, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(10L, list.get(1));
            assertEquals(20L, list.get(2));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L, 5L);
            ll.replaceRange(1, 4, new long[] { 20L, 30L });
            assertEquals(4, ll.size());
            assertEquals(20L, ll.get(1));
            assertEquals(30L, ll.get(2));
            assertEquals(5L, ll.get(3));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            list.replaceRange(1, 2, LongList.of(10L, 20L, 30L));
            assertEquals(5, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(10L, list.get(1));
            assertEquals(20L, list.get(2));
            assertEquals(30L, list.get(3));
            assertEquals(3L, list.get(4));
        }
    }

    @Test
    public void testReplaceRange_Empty() {
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L, 5L);
            ll.replaceRange(1, 3, new long[0]);
            assertEquals(3, ll.size());
            assertEquals(1L, ll.get(0));
            assertEquals(4L, ll.get(1));
            assertEquals(5L, ll.get(2));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            list.replaceRange(1, 3, new LongList());
            assertEquals(3, list.size());
            assertEquals(1L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(5L, list.get(2));
        }
    }

    @Test
    public void testRetainAll() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongList toRetain = LongList.of(2L, 3L, 4L);
            assertTrue(list.retainAll(toRetain));
            assertEquals(2, list.size());
            assertEquals(2L, list.get(0));
            assertEquals(3L, list.get(1));
        }
        {
            list = new LongList();
            LongList list = LongList.of(1L, 2L, 3L, 2L, 4L);
            LongList toRetain = LongList.of(2L, 4L, 5L);
            assertTrue(list.retainAll(toRetain));
            assertArrayEquals(new long[] { 2L, 2L, 4L }, list.toArray());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            assertTrue(list.retainAll(new long[] { 2L, 3L, 4L }));
            assertEquals(2, list.size());
        }
    }

    @Test
    public void testRetainAll_Empty() {
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            assertTrue(ll.retainAll(new long[0]));
            assertEquals(0, ll.size());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            assertTrue(list.retainAll(new LongList()));
            assertTrue(list.isEmpty());
        }
    }

    @Test
    public void testReverse() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.reverse(1, 3);
            assertEquals(1L, list.get(0));
            assertEquals(3L, list.get(1));
            assertEquals(2L, list.get(2));
            assertEquals(4L, list.get(3));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.reverse();
            assertEquals(3L, list.get(0));
            assertEquals(2L, list.get(1));
            assertEquals(1L, list.get(2));
        }
    }

    @Test
    public void testReverse_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        list.reverse(1, 1);
        assertEquals(1L, list.get(0));
        assertEquals(2L, list.get(1));
        assertEquals(3L, list.get(2));
    }

    @Test
    public void testReverseSort() {
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(2L);
            list.reverseSort();
            assertEquals(3L, list.get(0));
            assertEquals(2L, list.get(1));
            assertEquals(1L, list.get(2));
        }
        {
            list = new LongList();
            LongList ll = LongList.of(3L, 1L, 4L, 1L, 5L);
            ll.reverseSort();
            assertEquals(5L, ll.get(0));
            assertEquals(1L, ll.get(4));
        }
    }

    @Test
    public void testRotate() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            list.rotate(-2);
            assertEquals(3L, list.get(0));
            assertEquals(4L, list.get(1));
            assertEquals(5L, list.get(2));
            assertEquals(1L, list.get(3));
            assertEquals(2L, list.get(4));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.rotate(1);
            assertEquals(4L, list.get(0));
            assertEquals(1L, list.get(1));
        }
    }

    @Test
    public void testShuffle() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            java.util.Random rnd = new java.util.Random(12345);
            list.shuffle(rnd);
            assertEquals(3, list.size());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L, 4L, 5L);
            Random rnd = new Random(42);
            ll.shuffle(rnd);
            assertEquals(5, ll.size());
        }
        {
            list = new LongList();
            list.add(5L);
            list.shuffle();
            assertEquals(1, list.size());
            assertEquals(5L, list.get(0));
        }
    }

    @Test
    public void testShuffle_NullRandom() {
        assertThrows(IllegalArgumentException.class, () -> new LongList().shuffle(null));
        assertThrows(IllegalArgumentException.class, () -> LongList.of(1L).shuffle(null));
    }

    @Test
    public void reviewFixes20260906_descendingCopyClampsAgainstSizeNotTheBackingArray() {
        // LongList.of(array, size) keeps the WHOLE array as backing but reports the smaller size, so the slots
        // past size hold phantom values. A descending copy(from, to, step) starts at `from`, and
        // N.copyOfRange clamps against the backing array's LENGTH - so without copy()'s own
        // `N.min(size - 1, fromIndex)` clamp those phantoms would be handed to the caller.
        final LongList withSpareCapacity = LongList.of(new long[] { 1, 2, 3, 4, 5 }, 3);

        assertEquals(3, withSpareCapacity.size());
        assertEquals(5, withSpareCapacity.internalArray().length, "the test needs real spare capacity");

        assertEquals("[3, 2, 1]", withSpareCapacity.copy(3, -1, -1).toString(), "spare capacity must not leak into the result");
        assertEquals("[3, 2, 1]", withSpareCapacity.copy(2, -1, -1).toString(), "an in-range start is unaffected");

        // Ascending copies, and a copy over the whole logical range, are unchanged.
        assertEquals(withSpareCapacity.toString(), withSpareCapacity.copy(0, 3, 1).toString());
        assertEquals(3, withSpareCapacity.copy(0, 3, 1).size());

        // The source is not modified by any of this.
        assertEquals(3, withSpareCapacity.size());
    }

    @Test
    public void testSize() {
        assertEquals(0, list.size());
        list.add(1L);
        assertEquals(1, list.size());
    }

    @Test
    public void testSort() {
        {
            list = new LongList();
            LongList list = LongList.of(3L, 1L, 4L, 1L, 5L, 9L);
            list.sort();
            assertArrayEquals(new long[] { 1L, 1L, 3L, 4L, 5L, 9L }, list.toArray());
            list.reverseSort();
            assertArrayEquals(new long[] { 9L, 5L, 4L, 3L, 1L, 1L }, list.toArray());
        }
        {
            list = new LongList();
            list.add(3L);
            list.add(1L);
            list.add(2L);
            list.sort();
            assertEquals(1L, list.get(0));
            assertEquals(2L, list.get(1));
            assertEquals(3L, list.get(2));
        }
    }

    @Test
    public void testSplit() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            list.add(5L);
            List<LongList> chunks = list.split(0, 5, 2);
            assertEquals(3, chunks.size());
            assertEquals(2, chunks.get(0).size());
            assertEquals(2, chunks.get(1).size());
            assertEquals(1, chunks.get(2).size());
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L, 4L, 5L });
            List<LongList> chunks = list.split(0, 5, 2);
            assertEquals(3, chunks.size());
            assertEquals(2, chunks.get(0).size());
            assertEquals(2, chunks.get(1).size());
            assertEquals(1, chunks.get(2).size());
        }
    }

    @Test
    public void testSplit_Empty() {
        List<LongList> chunks = list.split(0, 0, 2);
        assertTrue(chunks.isEmpty());
    }

    // stream

    @Test
    public void reviewFixes20260911_streamSumAccumulatesInALongAndWrapsSilently() {
        // LongList has no sum() of its own; both javadoc examples route through LongStream.sum(), which
        // accumulates in a long and WRAPS, whereas the byte-identical IntList shape throws instead. The
        // examples now say so.
        assertEquals(12L, LongList.of(1L, 2L, 3L, 4L, 5L).stream().filter(x -> x > 2).sum());
        assertEquals(12L, LongList.of(1L, 2L, 3L, 4L, 5L, 6L).stream(2, 5).sum());

        final LongList overflowing = LongList.of(Long.MAX_VALUE, 1L);
        assertEquals(Long.MIN_VALUE, overflowing.stream().sum()); // ArrayLongStream path
        assertEquals(Long.MIN_VALUE, overflowing.stream().filter(x -> true).sum()); // IteratorLongStream path
        assertEquals(Long.MIN_VALUE, LongList.of(0L, Long.MAX_VALUE, 1L).stream(1, 3).sum());

        // The escape hatch the javadoc points at is exact.
        assertEquals("9223372036854775808", N.sumToBigInteger(overflowing.toArray()).toString());

        // ... and the contrast it draws with IntStream#sum() is real.
        assertThrows(ArithmeticException.class, () -> IntList.of(Integer.MAX_VALUE, 1).stream().sum());
    }

    @Test
    public void testStream() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.add(4L);
            LongStream stream = list.stream(1, 3);
            assertEquals(5L, stream.sum());
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            LongStream stream = list.stream();
            assertEquals(6L, stream.sum());
        }
    }

    @Test
    public void testStream_Empty() {
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            LongStream stream = list.stream(1, 1);
            assertEquals(0, stream.count());
        }
        {
            list = new LongList();
            LongStream stream = list.stream();
            assertEquals(0, stream.count());
        }
    }

    @Test
    public void testString() {
        list.add(Long.MIN_VALUE);
        list.add(0L);
        list.add(Long.MAX_VALUE);
        String str = list.toString();
        assertTrue(str.contains(String.valueOf(Long.MIN_VALUE)));
        assertTrue(str.contains("0"));
        assertTrue(str.contains(String.valueOf(Long.MAX_VALUE)));
    }

    @Test
    public void testSwap() {
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            list.add(3L);
            list.swap(0, 2);
            assertEquals(3L, list.get(0));
            assertEquals(1L, list.get(2));
        }
        {
            list = new LongList();
            list.addAll(new long[] { 1L, 2L, 3L });
            list.swap(1, 1);
            assertEquals(2L, list.get(1));
        }
    }

    @Test
    public void testSwap_OutOfBounds() {
        list.addAll(new long[] { 1L, 2L, 3L });
        assertThrows(IndexOutOfBoundsException.class, () -> list.swap(0, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> list.swap(-1, 0));
    }

    @Test
    public void testSymmetricDifference() {
        LongList receiver = LongList.of(1L, 9L);
        LongList other = LongList.of(1L, 2L, 1L);
        LongList expected = LongList.of(9L, 1L, 2L);
        assertEquals(expected, receiver.symmetricDifference(other));
        assertEquals(expected, receiver.symmetricDifference(other.toArray()));
        {
            list = new LongList();
            LongList list1 = LongList.of(1L, 2L, 2L, 3L);
            LongList list2 = LongList.of(2L, 3L, 4L);
            LongList symmDiff = list1.symmetricDifference(list2);
            symmDiff.sort();
            assertArrayEquals(new long[] { 1L, 2L, 4L }, symmDiff.toArray());
        }
        {
            list = new LongList();
            LongList ll = LongList.of(1L, 2L, 3L);
            LongList result = ll.symmetricDifference(new long[] { 2L, 4L });
            assertTrue(result.contains(1L));
            assertTrue(result.contains(3L));
            assertTrue(result.contains(4L));
            assertFalse(result.contains(2L));
        }
        {
            list = new LongList();
            list.add(1L);
            list.add(2L);
            LongList result = list.symmetricDifference(LongList.of(2L, 3L));
            assertEquals(2, result.size());
            assertTrue(result.contains(1L));
            assertTrue(result.contains(3L));
        }
    }

    @Test
    public void testSymmetricDifference_Empty() {
        list.addAll(new long[] { 1L, 2L, 3L });
        LongList result = list.symmetricDifference(new LongList());
        assertEquals(3, result.size());
    }

    @Test
    public void testTrim() {
        LongList list = new LongList(10);
        list.add(1L);
        list.add(2L);
        assertEquals(10, list.internalArray().length);
        list.trimToSize();
        assertEquals(2, list.internalArray().length);
        list.clear();
        assertEquals(0, list.size());
    }

    private static boolean naiveContainsAllG051(final long[] a, final long[] b) {
        for (final long x : b) {
            boolean found = false;
            for (final long y : a) {
                if (x == y) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static boolean naiveDisjointG051(final long[] a, final long[] b) {
        for (final long x : b) {
            for (final long y : a) {
                if (x == y) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- perf review 2026-09-26 G051 end ----

    @Test
    public void testReplaceRangeGrowsBackingArray() {
        final LongList list = LongList.of(1L);
        list.replaceRange(0, 1, LongList.of(7L, 8L, 9L));
        assertArrayEquals(new long[] { 7L, 8L, 9L }, list.toArray());

        final LongList list2 = LongList.of(1L);
        list2.replaceRange(0, 1, new long[] { 4L, 5L, 6L });
        assertArrayEquals(new long[] { 4L, 5L, 6L }, list2.toArray());
    }

    @Test
    public void testSetOperationsWithEmptySides() {
        final LongList empty = new LongList();
        final LongList list = LongList.of(1L, 2L, 2L);

        assertFalse(empty.containsAny(new long[] { 1L }));
        assertFalse(empty.containsAll(new long[] { 1L }));
        assertTrue(empty.disjoint(new long[] { 1L }));
        assertTrue(list.intersection(new long[0]).isEmpty());
        assertArrayEquals(new long[] { 1L, 2L, 2L }, list.difference(new long[0]).toArray());
        assertArrayEquals(new long[] { 1L, 2L, 2L }, empty.symmetricDifference(list).toArray());
        assertArrayEquals(new long[] { 1L, 2L, 2L }, list.symmetricDifference(new long[0]).toArray());
        assertArrayEquals(new long[] { 3L, 4L }, empty.symmetricDifference(new long[] { 3L, 4L }).toArray());
        assertEquals(0, empty.frequency(1L));
    }

    @Test
    public void testShuffleAndEqualsSelf() {
        final LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
        list.shuffle();
        final long[] sorted = list.toArray();
        Arrays.sort(sorted);
        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L, 5L }, sorted);
        assertTrue(list.equals(list));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testEmptyBackingArrayReuse() throws Exception {
        assertSame(N.EMPTY_LONG_ARRAY, LongList.random(0).internalArray());
        assertThrows(NegativeArraySizeException.class, () -> LongList.random(-1));

        final LongList trimmedEmpty = new LongList(16);
        trimmedEmpty.trimToSize();
        assertSame(N.EMPTY_LONG_ARRAY, trimmedEmpty.internalArray());

        final java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream oos = new java.io.ObjectOutputStream(baos)) {
            oos.writeObject(new LongList(8));
        }
        final LongList deserialized;
        try (java.io.ObjectInputStream ois = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(baos.toByteArray()))) {
            deserialized = (LongList) ois.readObject();
        }
        assertSame(N.EMPTY_LONG_ARRAY, deserialized.internalArray());

        final LongList empty = new LongList();
        assertSame(N.EMPTY_FLOAT_ARRAY, empty.toFloatList().internalArray());
        assertSame(N.EMPTY_DOUBLE_ARRAY, empty.toDoubleList().internalArray());
    }

    @Test
    public void testReplaceAllSameValueCountOnly() {
        final LongList target = LongList.of(1L, 2L, 2L, 3L, 2L);
        assertEquals(3, target.replaceAll(2L, 2L));
        assertEquals(0, target.replaceAll(9L, 9L));
        assertEquals(LongList.of(1L, 2L, 2L, 3L, 2L), target);
    }

    @Test
    public void testDisjointSizeSymmetry() {
        final LongList small = LongList.of(7L, 8L);
        final LongList largeDisjoint = LongList.range(10L, 30L);
        final LongList largeOverlap = LongList.range(5L, 25L);

        assertTrue(small.disjoint(largeDisjoint));
        assertTrue(largeDisjoint.disjoint(small));
        assertFalse(small.disjoint(largeOverlap));
        assertFalse(largeOverlap.disjoint(small));

        final LongList medium = LongList.of(100L, 101L, 102L, 103L);
        assertTrue(medium.disjoint(largeDisjoint));
        assertTrue(largeDisjoint.disjoint(medium));

        final LongList mediumOverlap = LongList.of(100L, 101L, 102L, 15L);
        assertFalse(mediumOverlap.disjoint(largeDisjoint));
        assertFalse(largeDisjoint.disjoint(mediumOverlap));
    }

    @Test
    public void testSwapSameAndDistinctIndices() {
        final LongList target = LongList.of(10L, 20L, 30L);
        target.swap(1, 1);
        assertEquals(LongList.of(10L, 20L, 30L), target);

        target.swap(0, 2);
        assertEquals(LongList.of(30L, 20L, 10L), target);

        assertThrows(IndexOutOfBoundsException.class, () -> target.swap(-1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> target.swap(0, 3));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testRemoveLastClearsSlotAndPops() {
        final LongList target = LongList.of(4L, 5L, 6L);
        final long[] raw = target.internalArray();
        assertEquals(6L, target.removeLast());
        assertEquals(2, target.size());
        assertEquals(0L, raw[2]);
        assertEquals(5L, target.removeLast());
        assertEquals(4L, target.removeLast());
        assertTrue(target.isEmpty());
        assertThrows(NoSuchElementException.class, target::removeLast);
    }

    @Test
    public void testRemoveAllOccurrences_EarlyExitEdgeCases() {
        final LongList absent = LongList.of(1L, 1L, 1L);
        assertFalse(absent.removeAllOccurrences(2L));
        assertArrayEquals(new long[] { 1L, 1L, 1L }, absent.toArray());

        final LongList prefixKept = LongList.of(1L, 1L, 2L, 3L, 2L);
        assertTrue(prefixKept.removeAllOccurrences(2L));
        assertArrayEquals(new long[] { 1L, 1L, 3L }, prefixKept.toArray());

        final LongList allRemoved = LongList.of(2L, 2L);
        assertTrue(allRemoved.removeAllOccurrences(2L));
        assertTrue(allRemoved.isEmpty());

        assertFalse(new LongList().removeAllOccurrences(2L));
    }

    @Test
    public void testRemoveAllAndRetainAll_EmptyReceiverOrArgumentEarlyExit() {
        // Empty receiver with a non-empty argument: batchRemove returns 0 before looking at the argument.
        final LongList empty = new LongList();
        assertFalse(empty.removeAll(LongList.of(1L, 2L)));
        assertFalse(empty.retainAll(LongList.of(1L, 2L)));
        assertFalse(empty.removeAll(new long[] { 1L, 2L }));
        assertFalse(empty.retainAll(new long[] { 1L, 2L }));
        assertFalse(empty.removeAll(empty));
        assertFalse(empty.retainAll(empty));
        assertFalse(empty.removeAll((LongList) null));
        assertFalse(empty.retainAll((LongList) null));
        assertFalse(empty.removeAll((long[]) null));
        assertFalse(empty.retainAll((long[]) null));
        assertTrue(empty.isEmpty());
        empty.add(1L);
        assertArrayEquals(new long[] { 1L }, empty.toArray());

        // Empty or null argument: removeAll leaves the list unchanged; retainAll removes every element.
        final LongList list = LongList.of(1L, 2L, 2L);
        assertFalse(list.removeAll(new LongList()));
        assertFalse(list.removeAll((LongList) null));
        assertFalse(list.removeAll(new long[0]));
        assertFalse(list.removeAll((long[]) null));
        assertArrayEquals(new long[] { 1L, 2L, 2L }, list.toArray());

        assertTrue(list.retainAll(new LongList()));
        assertTrue(list.isEmpty());
        assertFalse(list.retainAll(new LongList()));

        assertTrue(LongList.of(1L, 2L).retainAll((LongList) null));
        assertTrue(LongList.of(1L, 2L).retainAll(new long[0]));
        assertTrue(LongList.of(1L, 2L).retainAll((long[]) null));

        final LongList cleared = LongList.of(1L, 2L);
        assertTrue(cleared.retainAll(new long[0]));
        assertEquals(0, cleared.size());
        cleared.add(2L);
        assertArrayEquals(new long[] { 2L }, cleared.toArray());
    }

    @Test
    public void testSmallReceiverAgainstLargerArgumentSetOps() {
        final LongList large = LongList.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L, 20L, 40L);

        final LongList disjointRem = LongList.of(1L, 2L, 3L, 4L, 5L);
        assertFalse(disjointRem.removeAll(large));
        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L, 5L }, disjointRem.toArray());

        final LongList allRem = LongList.of(20L, 40L, 60L, 20L);
        assertTrue(allRem.removeAll(large));
        assertTrue(allRem.isEmpty());

        final LongList partRem = LongList.of(1L, 20L, 2L, 20L, 40L, 3L);
        assertTrue(partRem.removeAll(large));
        assertArrayEquals(new long[] { 1L, 2L, 3L }, partRem.toArray());

        final LongList disjointRet = LongList.of(1L, 2L, 3L, 4L);
        assertTrue(disjointRet.retainAll(large));
        assertTrue(disjointRet.isEmpty());

        final LongList allRet = LongList.of(20L, 40L, 60L, 20L);
        assertFalse(allRet.retainAll(large));

        final LongList partRet = LongList.of(1L, 20L, 2L, 20L, 40L, 3L);
        assertTrue(partRet.retainAll(large));
        assertArrayEquals(new long[] { 20L, 20L, 40L }, partRet.toArray());

        assertArrayEquals(new long[0], LongList.of(1L, 2L, 3L, 4L).intersection(large).toArray());
        assertArrayEquals(new long[] { 20L, 20L, 40L, 60L }, LongList.of(20L, 20L, 40L, 60L).intersection(large).toArray());
        assertArrayEquals(new long[] { 20L, 20L, 10L }, LongList.of(20L, 20L, 20L, 99L, 10L).intersection(large).toArray());

        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L }, LongList.of(1L, 2L, 3L, 4L).difference(large).toArray());
        assertArrayEquals(new long[0], LongList.of(20L, 20L, 40L, 60L).difference(large).toArray());
        assertArrayEquals(new long[] { 20L, 99L }, LongList.of(20L, 20L, 20L, 99L, 10L).difference(large).toArray());
    }

    @Test
    public void testReplaceRangeGrowthAndSinglePassSplit() {
        final LongList mid = new LongList(3);
        mid.add(10L);
        mid.add(99L);
        mid.add(50L);
        mid.replaceRange(1, 2, LongList.of(20L, 30L, 40L, 45L));
        assertArrayEquals(new long[] { 10L, 20L, 30L, 40L, 45L, 50L }, mid.toArray());

        final LongList prefix = new LongList(2);
        prefix.add(1L);
        prefix.add(2L);
        prefix.replaceRange(0, 1, new long[] { -3L, -2L, -1L, 0L, 1L });
        assertArrayEquals(new long[] { -3L, -2L, -1L, 0L, 1L, 2L }, prefix.toArray());

        final LongList toSplit = LongList.of(10L, 20L, 30L, 40L, 50L, 60L, 70L);
        assertThrows(IllegalArgumentException.class, () -> toSplit.split(0, 5, 0));
        assertTrue(toSplit.split(3, 3, 2).isEmpty());

        final List<LongList> chunks = toSplit.split(1, 6, 2);
        assertEquals(3, chunks.size());
        assertArrayEquals(new long[] { 20L, 30L }, chunks.get(0).toArray());
        assertArrayEquals(new long[] { 40L, 50L }, chunks.get(1).toArray());
        assertArrayEquals(new long[] { 60L }, chunks.get(2).toArray());
    }

    @Test
    public void testPrimitiveCountMapMultisetOpsAndBoundedSymmetricDifference() {
        final long base = 1L << 40;
        assertArrayEquals(new long[] { base + 9, base + 1, base + 2, base + 3, base + 2 },
                LongList.of(base + 1, base + 9).symmetricDifference(LongList.of(base + 1, base + 2, base + 1, base + 3, base + 2)).toArray());
        assertArrayEquals(new long[] { base + 2, base + 1, base + 5, base + 3 },
                LongList.of(base + 2).symmetricDifference(LongList.of(base + 2, base + 1, base + 2, base + 5, base + 3)).toArray());
        assertArrayEquals(new long[] { Long.MIN_VALUE, Long.MAX_VALUE, base + 1, base + 2 },
                LongList.of(Long.MIN_VALUE).symmetricDifference(LongList.of(Long.MAX_VALUE, base + 1, base + 2)).toArray());

        final LongList aLarge = new LongList(200);
        final LongList bMedium = new LongList(150);
        for (int i = 0; i < 160; i++) {
            aLarge.add(base + i);
        }
        for (int i = 40; i < 180; i++) {
            bMedium.add(base + i);
        }
        assertEquals(120, aLarge.intersection(bMedium).size());
        assertEquals(40, aLarge.difference(bMedium).size());
        assertEquals(60, aLarge.symmetricDifference(bMedium).size());

        // Long probe chains force a fallback to a boxed HashMap.
        final LongList.LongCountMap collidingMap = new LongList.LongCountMap(2_000);
        final long step = collidingKeyStep();
        final int distinct = 140;
        for (int i = 1; i <= distinct; i++) {
            collidingMap.increment(i * step);
            collidingMap.increment(i * step);
        }
        assertEquals(distinct, collidingMap.distinctSize());
        assertEquals(distinct * 2L, collidingMap.totalCount());
        assertEquals(2, collidingMap.getCount(step));
        assertEquals(0, collidingMap.getCount(-1L));
        assertTrue(collidingMap.decrementIfPositive(step));
        assertTrue(collidingMap.decrementOrAbsent(step));
        assertFalse(collidingMap.decrementOrAbsent(step));
        assertEquals(0, collidingMap.getCount(step));
        assertTrue(collidingMap.decrementOrAbsent(-1L));
    }

    // Invert the hash multiplier modulo 2^64. Multiples of this step hash back to
    // small integers with all high bits clear, so they share the initial slot.
    private static long collidingKeyStep() {
        long inverse = 0x9E3779B97F4A7C15L;

        for (int i = 0; i < 6; i++) {
            inverse *= 2 - 0x9E3779B97F4A7C15L * inverse;
        }

        return inverse;
    }

    @Test
    public void testCountMapFallbackWithCollidingKeysMatchesReference() {
        final int n = 300;
        final long[] a = new long[n + 50];
        final long[] b = new long[n];
        final long step = collidingKeyStep();

        for (int i = 0; i < n; i++) {
            a[i] = (i + 1) * step;
            b[i] = a[i % 200];
        }

        System.arraycopy(a, 0, a, n, a.length - n);

        final LongList listA = LongList.of(a);
        final LongList listB = LongList.of(b);

        final java.util.List<Long> expectedIntersection = new java.util.ArrayList<>();
        final java.util.List<Long> expectedDifference = new java.util.ArrayList<>();
        final java.util.Map<Long, Integer> bCounts = new java.util.HashMap<>();

        for (final long v : b) {
            bCounts.merge(v, 1, Integer::sum);
        }

        final java.util.Map<Long, Integer> remaining = new java.util.HashMap<>(bCounts);

        for (final long v : a) {
            final Integer c = remaining.get(v);

            if (c != null && c > 0) {
                remaining.put(v, c - 1);
                expectedIntersection.add(v);
            } else {
                expectedDifference.add(v);
            }
        }

        assertEquals(expectedIntersection, listA.intersection(listB).boxed());
        assertEquals(expectedDifference, listA.difference(listB).boxed());

        // symmetricDifference: the occurrences left over on either side, as multisets.
        final java.util.Map<Long, Integer> expectedSym = new java.util.HashMap<>();
        final java.util.Map<Long, Integer> aCounts = new java.util.HashMap<>();

        for (final long v : a) {
            aCounts.merge(v, 1, Integer::sum);
        }

        for (final Long k : aCounts.keySet()) {
            final int d = aCounts.get(k) - bCounts.getOrDefault(k, 0);

            if (d != 0) {
                expectedSym.put(k, Math.abs(d));
            }
        }

        for (final Long k : bCounts.keySet()) {
            if (!aCounts.containsKey(k)) {
                expectedSym.put(k, bCounts.get(k));
            }
        }

        final java.util.Map<Long, Integer> actualSym = new java.util.HashMap<>();

        for (final Long v : listA.symmetricDifference(listB).boxed()) {
            actualSym.merge(v, 1, Integer::sum);
        }

        assertEquals(expectedSym, actualSym);
        assertEquals(expectedSym, countsOf(listB.symmetricDifference(listA).boxed()));
    }

    private static java.util.Map<Long, Integer> countsOf(final java.util.List<Long> values) {
        final java.util.Map<Long, Integer> counts = new java.util.HashMap<>();

        for (final Long v : values) {
            counts.merge(v, 1, Integer::sum);
        }

        return counts;
    }

    @Test
    public void testReplaceRangeSelfAliasAndGrowthAtEnd() {
        // Self-alias: replacing [1, 2) with the list itself, with and without growth.
        final LongList self = LongList.of(1L, 2L, 3L);
        self.replaceRange(1, 2, self);
        assertEquals(LongList.of(1L, 1L, 2L, 3L, 3L), self);

        final LongList roomy = new LongList(16);
        roomy.addAll(LongList.of(1L, 2L, 3L));
        roomy.replaceRange(1, 2, roomy);
        assertEquals(LongList.of(1L, 1L, 2L, 3L, 3L), roomy);

        // Growth with toIndex == size: there is no suffix to move.
        final LongList tail = LongList.of(1L, 2L);
        tail.replaceRange(1, 2, LongList.of(3L, 3L, 3L, 3L));
        assertEquals(LongList.of(1L, 3L, 3L, 3L, 3L), tail);
        tail.add(2L);
        assertEquals(6, tail.size());
        assertEquals(2L, tail.get(5));
    }

    @Test
    public void testAddAllAtIndexGrowsInOnePassAndHandlesSelf() {
        // Growth path (array full) and in-place path (spare capacity) give the same result, including inserting the list itself.
        final LongList full = LongList.of(1L, 2L, 3L);
        full.addAll(1, full);
        assertEquals(LongList.of(1L, 1L, 2L, 3L, 2L, 3L), full);

        final LongList roomy = new LongList(32);
        roomy.addAll(LongList.of(1L, 2L, 3L));
        roomy.addAll(1, roomy);
        assertEquals(LongList.of(1L, 1L, 2L, 3L, 2L, 3L), roomy);

        final LongList arr = LongList.of(1L, 2L);
        arr.addAll(0, new long[] { 3L, 3L, 3L });
        assertEquals(LongList.of(3L, 3L, 3L, 1L, 2L), arr);
        arr.addAll(arr.size(), new long[] { 1L });
        assertEquals(LongList.of(3L, 3L, 3L, 1L, 2L, 1L), arr);
        assertThrows(IndexOutOfBoundsException.class, () -> arr.addAll(arr.size() + 1, new long[] { 1L }));
    }
}
