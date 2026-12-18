package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

public class IterablesSliceTest extends IterablesTestSupport {

    // Slice

    @Test
    public void wrappedCompactSlicesSearchAndCopyOnlyTheirOwnRange() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", Integer.MAX_VALUE - 2);
        counts.add("b", 4);
        final ImmutableCollection<String> source = ImmutableCollection.wrap(counts);
        assertFalse(N.slice(source, 0, Integer.MAX_VALUE - 2).contains("b"));
        assertTrue(N.slice(source, 1, Integer.MAX_VALUE).contains("b"));
        final ImmutableCollection<String> tail = N.slice(source, Integer.MAX_VALUE - 3, Integer.MAX_VALUE);
        assertArrayEquals(new String[] { "a", "b", "b" }, tail.toArray(String[]::new));
        counts.setCount("a", 1);
        assertTrue(tail.isEmpty());

        final ImmutableCollection<String> repeated = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        assertFalse(N.slice(repeated, 0, Integer.MAX_VALUE).contains("missing"));
        assertArrayEquals(new String[] { "x", "x" }, N.slice(repeated, Integer.MAX_VALUE - 2, Integer.MAX_VALUE).toArray(String[]::new));
    }

    @Test
    public void sliceMembershipUsesTheProbeForEquality() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp timestamp = new java.sql.Timestamp(1234);
        for (final Collection<java.util.Date> backing : List.of(new ArrayList<>(List.of(date, timestamp)), List.of(date, timestamp),
                new java.util.ArrayDeque<>(List.of(date, timestamp)))) {
            final Iterables.Slice<java.util.Date> dates = new Iterables.Slice<>(backing, 0, 1);
            final Iterables.Slice<java.util.Date> timestamps = new Iterables.Slice<>(backing, 1, 2);
            assertFalse(dates.contains(timestamp));
            assertFalse(dates.containsAll(List.of(timestamp)));
            assertTrue(timestamps.contains(date));
            assertTrue(timestamps.containsAll(List.of(date, timestamp)));
        }
    }

    @Test
    public void sliceMembershipRespectsTheEndOfRepeatedRunsAndCustomEquality() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("start");
        source.add("middle", 100_000);
        source.add("end");
        final Collection<String> middle = N.slice(source, 5, 100_001);
        assertFalse(middle.contains("end"));
        assertFalse(middle.contains("start"));
        assertTrue(middle.contains("middle"));
        assertTrue(N.slice(source, 5, 100_002).contains("end"));

        // A custom probe can observe every comparison, even against one repeated reference.
        final IllegalArgumentException failure = new IllegalArgumentException();
        final Object probe = new Object() {
            private int calls;

            @Override
            public boolean equals(final Object value) {
                if (++calls == 3) {
                    throw failure;
                }
                return this == value;
            }

            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }
        };
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> middle.contains(probe)));
    }

    @Test
    public void emptyCollectionViewsReturnFreshArraysAndReuseSuppliedArrays() {
        final Set<Integer> empty = Iterables.powerSet(Set.of(1)).iterator().next();
        final Collection<Integer> source = new LinkedHashSet<>(List.of(1, 2));
        final Collection<Integer> slice = N.slice(source, 1, 2);
        source.clear();

        for (final Collection<Integer> view : List.of(empty, slice)) {
            assertTrue(view.isEmpty());
            assertNotSame(view.toArray(), view.toArray());
            final Integer[] supplied = { 1, 2 };
            assertSame(supplied, view.toArray(supplied));
            assertArrayEquals(new Integer[] { null, 2 }, supplied);
        }
    }

    @Test
    public void iteratorDefersTheOffsetUntilTheFirstReadOfAMultisetSlice() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", 8);
        source.add("b", 8);
        final Collection<String> slice = N.slice(source, 5, 9);
        final Iterator<String> before = slice.iterator();
        source.setCount("a", 6); // Nonstructural update before the iterator has visited any entry.
        assertEquals("a", before.next());
        assertEquals("b", before.next());

        final Iterator<String> shorter = slice.iterator();
        source.setCount("a", 1);
        source.setCount("b", 3);
        assertFalse(shorter.hasNext());
        assertTrue(slice.isEmpty());

        source.setCount("a", 8);
        final Iterator<String> active = slice.iterator();
        source.add("c");
        assertThrows(ConcurrentModificationException.class, active::next);
    }

    @Test
    public void sliceCopiesPartialRunsIntoFreshAndSuppliedArrays() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", 100);
        source.add(null, 80);
        source.add("b", 90);
        final List<String> values = new ArrayList<>(source);
        for (final int start : new int[] { 0, 1, 50, 99, 100, 101, 150, 179, 180, 200, 269 }) {
            for (final int end : new int[] { start + 1, Math.min(start + 71, values.size()), 270 }) {
                final Collection<String> slice = N.slice(source, start, end);
                final String[] expected = values.subList(start, end).toArray(new String[0]);
                assertArrayEquals(expected, slice.toArray());
                assertArrayEquals(expected, slice.toArray(String[]::new));

                final String[] exact = new String[expected.length];
                assertSame(exact, slice.toArray(exact));
                assertArrayEquals(expected, exact);
                final String[] larger = new String[expected.length + 2];
                Arrays.fill(larger, "unchanged");
                assertSame(larger, slice.toArray(larger));
                assertArrayEquals(expected, Arrays.copyOf(larger, expected.length));
                assertNull(larger[expected.length]);
                assertEquals("unchanged", larger[expected.length + 1]);
            }
        }

        final Multiset<Object> heterogeneous = new Multiset<>(LinkedHashMap.class);
        heterogeneous.add("prefix", 100);
        heterogeneous.add(42, 50);
        final Collection<Object> mixed = N.slice(heterogeneous, 1, 149);
        final String[] supplied = new String[150];
        Arrays.fill(supplied, "old");
        assertThrows(ArrayStoreException.class, () -> mixed.toArray(supplied));
        assertEquals("prefix", supplied[98]);
        assertEquals("old", supplied[99]);
    }

    @Test
    public void oversizedArrayCopiesFailBeforeAllocatingAndTheSliceStaysLive() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("value", Integer.MAX_VALUE);
        final ImmutableCollection<String> slice = N.slice(source, 0, Integer.MAX_VALUE);
        final String[] supplied = { "keep" };
        assertThrows(ArithmeticException.class, slice::toArray);
        assertThrows(ArithmeticException.class, () -> slice.toArray(supplied));
        assertThrows(NullPointerException.class, () -> slice.toArray((String[]) null));
        assertEquals("keep", supplied[0]);
        source.setCount("value", 1);
        assertSame(supplied, slice.toArray(supplied));
        assertEquals("value", supplied[0]);
    }

    @Test
    public void testMultisetSliceSkipsWholeRunsAndStaysLive() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", Integer.MAX_VALUE - 2);
        source.add("b", 4);
        final ImmutableCollection<String> slice = N.slice(source, Integer.MAX_VALUE - 3, Integer.MAX_VALUE);

        // Every traversal starts inside a run of over two billion occurrences and ends inside the next run.
        final List<String> expected = List.of("a", "b", "b");
        assertEquals(expected, slice.iterator().toList());
        assertTrue(slice.contains("b"));
        assertFalse(slice.contains("missing"));
        assertEquals(expected.toString(), slice.toString());
        assertArrayEquals(expected.toArray(), slice.toArray());
        assertArrayEquals(expected.toArray(), slice.toArray(new String[0]));
        final List<String> visited = new ArrayList<>();
        slice.forEach(visited::add);
        assertEquals(expected, visited);

        source.setCount("a", Integer.MAX_VALUE - 6);
        assertEquals(List.of("b"), slice.iterator().toList());
        source.clear();
        assertFalse(slice.contains("b"));
        assertEquals("[]", slice.toString());
    }

    @Test
    public void testSlice_ContainsAll() {
        List<String> list = Arrays.asList("a", "b", "c", "d");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 1, 3);
        assertTrue(slice.containsAll(Arrays.asList("b", "c")));
        assertFalse(slice.containsAll(Arrays.asList("b", "c", "d")));
        assertTrue(slice.containsAll(Arrays.asList()));
    }

    @Test
    public void testSlice_FromArray() {
        String[] array = { "x", "y", "z", "w" };
        Iterables.Slice<String> slice = new Iterables.Slice<>(array, 0, 3);
        assertEquals(3, slice.size());
        assertTrue(slice.contains("x"));
        assertTrue(slice.contains("y"));
        assertTrue(slice.contains("z"));
        assertFalse(slice.contains("w"));
    }

    @Test
    public void testSlice_FromCollection_NonList() {
        // Use HashSet (non-List) with known contents
        TreeSet<String> set = new TreeSet<>(Arrays.asList("a", "b", "c", "d", "e"));
        Iterables.Slice<String> slice = new Iterables.Slice<>(set, 1, 4);
        assertEquals(3, slice.size());
        assertFalse(slice.isEmpty());
    }

    @Test
    public void testSlice_FromList() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 1, 4);
        assertEquals(3, slice.size());
        assertFalse(slice.isEmpty());
        assertTrue(slice.contains("b"));
        assertTrue(slice.contains("c"));
        assertTrue(slice.contains("d"));
        assertFalse(slice.contains("a"));
        assertFalse(slice.contains("e"));
    }

    @Test
    public void testSlice_FromTail() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 3, 5);
        assertEquals(2, slice.size());
        assertTrue(slice.contains("d"));
        assertTrue(slice.contains("e"));
        assertFalse(slice.contains("c"));
    }

    @Test
    public void testSlice_FullList() {
        List<Integer> list = Arrays.asList(10, 20, 30);
        Iterables.Slice<Integer> slice = new Iterables.Slice<>(list, 0, 3);
        assertEquals(3, slice.size());
        Object[] arr = slice.toArray();
        assertEquals(10, arr[0]);
        assertEquals(20, arr[1]);
        assertEquals(30, arr[2]);
    }

    @Test
    public void testSlice_IsEmpty_EmptySlice() {
        List<String> list = Arrays.asList("a", "b", "c");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 1, 1);
        assertTrue(slice.isEmpty());
        assertEquals(0, slice.size());
    }

    @Test
    public void testSlice_Iterator() {
        List<String> list = Arrays.asList("a", "b", "c", "d");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 1, 3);
        Iterator<String> iter = slice.iterator();
        assertTrue(iter.hasNext());
        assertEquals("b", iter.next());
        assertEquals("c", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testSlice_Iterator_Empty() {
        List<String> list = Arrays.asList("a", "b", "c");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 2, 2);
        Iterator<String> iter = slice.iterator();
        assertFalse(iter.hasNext());
    }

    @Test
    public void testSlice_NullListIsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> new Iterables.Slice<>((List<String>) null, 0, 0));
        assertEquals(0, new Iterables.Slice<>((Collection<String>) null, 0, 0).size());
    }

    @Test
    public void testSlice_ToArray() {
        List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
        Iterables.Slice<Integer> slice = new Iterables.Slice<>(list, 1, 4);
        Object[] arr = slice.toArray();
        assertEquals(3, arr.length);
        assertEquals(2, arr[0]);
        assertEquals(3, arr[1]);
        assertEquals(4, arr[2]);
    }

    @Test
    public void testSlice_ToArray_Typed() {
        List<String> list = Arrays.asList("a", "b", "c", "d");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 0, 3);
        String[] arr = slice.toArray(new String[0]);
        assertEquals(3, arr.length);
        assertEquals("a", arr[0]);
        assertEquals("b", arr[1]);
        assertEquals("c", arr[2]);
        assertThrows(NullPointerException.class, () -> slice.toArray((String[]) null));
        assertThrows(NullPointerException.class, () -> slice.containsAll(null));
    }

    @Test
    public void testSlice_ToArray_Typed_LargerArray() {
        List<String> list = Arrays.asList("a", "b", "c");
        Iterables.Slice<String> slice = new Iterables.Slice<>(list, 0, 2);
        String[] arr = slice.toArray(new String[5]);
        // arr[2] should be null sentinel
        assertNull(arr[2]);
    }

    @Test
    public void testSlice_toString_directConstruction() {
        assertEquals("[b, c, d]", new Iterables.Slice<>(Arrays.asList("a", "b", "c", "d", "e"), 1, 4).toString());
        assertEquals("[x, y, z]", new Iterables.Slice<>(new String[] { "x", "y", "z", "w" }, 0, 3).toString());
        assertEquals("[]", new Iterables.Slice<>(Arrays.asList("a", "b", "c"), 1, 1).toString());
    }

    // slice

    @Test
    public void testSlice_growingBackingCollectionStillHonoursTheOriginalRange() {
        final Set<Integer> backing = new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5));
        final Collection<Integer> slice = CommonUtil.slice(backing, 1, 4);

        backing.add(6);
        backing.add(7);

        assertEquals(3, slice.size());
        assertArrayEquals(new Object[] { 2, 3, 4 }, slice.toArray());
    }

    @Test
    public void testSlice_sizeStaysConsistentWithIteratorWhenBackingCollectionShrinks() {
        final Set<Integer> backing = new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5));
        final Collection<Integer> slice = CommonUtil.slice(backing, 1, 4); // non-List source: the range is applied lazily

        assertEquals(3, slice.size());
        assertEquals("[2, 3, 4]", slice.toString());
        assertArrayEquals(new Object[] { 2, 3, 4 }, slice.toArray());

        backing.remove(5);
        backing.remove(4);
        backing.remove(3); // backing is now [1, 2]; only element 2 is still inside [1, 4)

        // size() used to keep reporting 3, so toArray() called next() three times and blew up with
        // NoSuchElementException. It must now agree with what the iterator actually yields.
        assertEquals(1, slice.size());
        assertFalse(slice.isEmpty());
        assertEquals("[2]", slice.toString());
        assertArrayEquals(new Object[] { 2 }, slice.toArray());
        assertArrayEquals(new Integer[] { 2 }, slice.toArray(new Integer[0]));

        backing.remove(2);
        backing.remove(1); // backing is now empty

        assertEquals(0, slice.size());
        assertTrue(slice.isEmpty());
        assertEquals("[]", slice.toString());
        assertArrayEquals(new Object[0], slice.toArray());
        assertArrayEquals(new Integer[0], slice.toArray(new Integer[0]));
    }

    @Test
    public void testSlice_toArrayWithLargerArrayNullTerminatesAtTheRealCount() {
        final Set<Integer> backing = new LinkedHashSet<>(Arrays.asList(1, 2, 3, 4, 5));
        final Collection<Integer> slice = CommonUtil.slice(backing, 1, 4);

        assertArrayEquals(new Integer[] { 2, 3, 4, null, 9 }, slice.toArray(new Integer[] { 9, 9, 9, 9, 9 }));

        backing.remove(4);
        backing.remove(3); // backing is now [1, 2, 5]; positions 1 and 2 fall inside [1, 4)

        assertEquals(2, slice.size());
        assertArrayEquals(new Integer[] { 2, 5, null, 9, 9 }, slice.toArray(new Integer[] { 9, 9, 9, 9, 9 }));

        backing.remove(5); // backing is now [1, 2]: only position 1 is left inside the range

        assertEquals(1, slice.size());
        assertArrayEquals(new Integer[] { 2, null, 9, 9, 9 }, slice.toArray(new Integer[] { 9, 9, 9, 9, 9 }));
    }

    @Test
    public void testSlice_toString_agreesWithIterationOrder() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e"));

        for (int from = 0; from <= set.size(); from++) {
            for (int to = from; to <= set.size(); to++) {
                final ImmutableCollection<String> slice = CommonUtil.slice(set, from, to);
                assertEquals(new ArrayList<>(slice).toString(), slice.toString(), "slice [" + from + ", " + to + ")");
                assertEquals(to - from, slice.size());
            }
        }
    }

    @Test
    public void testSlice_toString_emptySlice() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e"));
        final ImmutableCollection<String> slice = CommonUtil.slice(set, 2, 2);

        assertEquals(0, slice.size());
        assertTrue(slice.isEmpty());
        assertEquals("[]", slice.toString());
    }

    @Test
    public void testSlice_toString_listPathStillCorrect() {
        assertEquals("[b, c, d]", CommonUtil.slice(Arrays.asList("a", "b", "c", "d", "e"), 1, 4).toString());
    }

    @Test
    public void testSlice_toString_nonListCollection_rendersOnlyTheSlice() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e"));

        assertEquals("[b, c, d]", CommonUtil.slice(set, 1, 4).toString());
        assertEquals("[a, b, c]", CommonUtil.slice(set, 0, 3).toString());
        assertEquals("[e]", CommonUtil.slice(set, 4, 5).toString());
        assertEquals("[a, b, c, d, e]", CommonUtil.slice(set, 0, 5).toString());
    }

    @Test
    public void testSlice_toString_withNullElement() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", null, "c"));

        assertEquals("[null, c]", CommonUtil.slice(set, 1, 3).toString());
        assertEquals("[a, null]", CommonUtil.slice(set, 0, 2).toString());
    }

    @Test
    public void testSliceNonListCollectionComputesSizeOnce() {
        final int[] sizeCalls = { 0 };
        final Collection<String> counting = new java.util.AbstractCollection<>() {
            private final List<String> backing = Arrays.asList("a", "b", "c", "d");

            @Override
            public Iterator<String> iterator() {
                return backing.iterator();
            }

            @Override
            public boolean isEmpty() {
                return backing.isEmpty(); // O(1), as for ConcurrentLinkedQueue: not counted
            }

            @Override
            public int size() {
                sizeCalls[0]++;
                return backing.size();
            }
        };

        final ImmutableCollection<String> slice = N.slice(counting, 1, 3);
        assertEquals(1, sizeCalls[0], "N.slice validates once and must not have the Slice constructor recompute size()");
        assertEquals(Arrays.asList("b", "c"), new ArrayList<>(slice));

        sizeCalls[0] = 0;
        assertThrows(IndexOutOfBoundsException.class, () -> N.slice(counting, 1, 5));
        assertEquals(1, sizeCalls[0]);
    }
}
