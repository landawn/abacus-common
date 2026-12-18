package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class CommonUtilLastTest extends CommonUtilTestSupport {

    @Test
    public void reverseLookupsUseTheActualEndOfAGrowingSnapshot() {
        class GrowingList extends CopyOnWriteArrayList<String> {
            private static final long serialVersionUID = 1L;

            GrowingList() {
                super(List.of("first", "second"));
            }

            @Override
            public ListIterator<String> listIterator(final int index) {
                // The size was read just before this write. The snapshot includes the appended item.
                add("new");
                return super.listIterator(index);
            }
        }

        assertEquals("new", Nulls.lastNonNull(new GrowingList()));
        assertEquals("new", N.lastElement(new GrowingList()).get());
        assertEquals("new", N.lastOrDefaultIfEmpty(new GrowingList(), "missing"));
        assertEquals("new", N.lastNonNull(new GrowingList()).get());
        assertEquals("new", N.findLast(new GrowingList(), value -> true).get());
        assertEquals("new", N.findLastNonNull(new GrowingList(), value -> true).get());
        assertEquals(2, N.findLastIndex(new GrowingList(), value -> true).get());
        assertEquals(2, N.lastIndexOf(new GrowingList(), "new"));
        assertEquals(-1, N.lastIndexOf(new GrowingList(), "new", 1));
        assertEquals(List.of("new"), N.lastElements(new GrowingList(), 1));
    }

    @Test
    public void virtualListWindowsVisitOnlyTheRequestedSuffix() {
        final int end = Integer.MAX_VALUE;
        final List<Integer> virtual = new AbstractList<>() {
            @Override
            public int size() {
                return end;
            }

            @Override
            public Integer get(final int index) {
                if (index < end - 3 || index >= end) {
                    throw new AssertionError("Read outside the selected suffix");
                }
                return index;
            }
        };

        final List<Integer> view = Collections.unmodifiableList(virtual);
        final List<Integer> suffix = N.lastElements(view, 3);
        assertEquals(List.of(end - 3, end - 2, end - 1), suffix);
        suffix.clear();
        assertEquals(end, view.size());
        assertThrows(ArithmeticException.class, () -> N.firstElements(view, end));
        assertThrows(ArithmeticException.class, () -> N.lastElements(view, end - 1));
    }

    // lastElement

    @Test
    public void testLastElement() {
        List<String> list = Arrays.asList("a", "b", "c");
        com.landawn.abacus.util.u.Nullable<String> result = CommonUtil.lastElement(list);
        assertTrue(result.isPresent());
        assertEquals("c", result.get());
    }

    @Test
    public void testLastElementFromIterable() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastElement(list).get());

        Assertions.assertFalse(CommonUtil.lastElement(Collections.emptyList()).isPresent());

        Assertions.assertFalse(CommonUtil.lastElement((Iterable<String>) null).isPresent());

        ArrayList<String> arrayList = new ArrayList<>(list);
        Assertions.assertEquals("c", CommonUtil.lastElement(arrayList).get());

        Set<String> set = new LinkedHashSet<>(list);
        Assertions.assertEquals("c", CommonUtil.lastElement(set).get());

        Deque<String> deque = new ArrayDeque<>(list);
        Assertions.assertEquals("c", CommonUtil.lastElement(deque).get());
    }

    @Test
    public void testLastElementFromIterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastElement(list.iterator()).get());

        Assertions.assertFalse(CommonUtil.lastElement(Collections.emptyIterator()).isPresent());

        Assertions.assertFalse(CommonUtil.lastElement((Iterator<String>) null).isPresent());
    }

    @Test
    public void finalSelectionChecksEachPositionOnce() {
        final Iterable<String> source = () -> new Iterator<>() {
            private final Iterator<String> data = Arrays.asList("a", "b", null).iterator();
            private boolean ready;

            @Override
            public boolean hasNext() {
                assertFalse(ready, "another availability check before consuming the selected element");
                ready = data.hasNext();
                return ready;
            }

            @Override
            public String next() {
                ready = false;
                return data.next();
            }
        };

        assertNull(N.lastElement(source).get());
        assertNull(N.lastOrDefaultIfEmpty(source.iterator(), "empty"));
        assertEquals("b", N.lastNonNull(source).get());
        assertNull(Nulls.lastElement(source.iterator()));
        assertEquals("b", Nulls.lastNonNull(source.iterator()));
        assertTrue(N.lastElement((Iterable<?>) Collections::emptyIterator).isEmpty());
        assertNull(N.firstElement((Iterable<String>) () -> Collections.<String> singleton(null).iterator()).get());
    }

    // lastElements

    @Test
    public void testLastElements() {
        List<String> list = Arrays.asList("a", "b", "c", "d");
        List<String> result = CommonUtil.lastElements(list, 2);
        assertEquals(2, result.size());
        assertEquals("c", result.get(0));
        assertEquals("d", result.get(1));
    }

    @Test
    public void testLastElements_Array() {
        String[] arr = { "a", "b", "c", "d", "e" };
        List<String> last3 = CommonUtil.lastElements(arr, 3);
        assertEquals(Arrays.asList("c", "d", "e"), last3);
        List<String> lastAll = CommonUtil.lastElements(arr, 10);
        assertEquals(5, lastAll.size());
        List<String> lastNone = CommonUtil.lastElements(arr, 0);
        assertTrue(lastNone.isEmpty());
        List<String> fromNull = CommonUtil.lastElements((String[]) null, 2);
        assertTrue(fromNull.isEmpty());
    }

    @Test
    public void testLastElementsFromIterable() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");

        Assertions.assertEquals(Arrays.asList("c", "d", "e"), CommonUtil.lastElements(list, 3));
        Assertions.assertEquals(Arrays.asList("a", "b", "c", "d", "e"), CommonUtil.lastElements(list, 5));
        Assertions.assertEquals(Arrays.asList("a", "b", "c", "d", "e"), CommonUtil.lastElements(list, 10));
        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements(list, 0));

        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements(Collections.emptyList(), 5));

        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements((Iterable<String>) null, 5));

        Assertions.assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastElements(list, -1));

        Set<String> set = new LinkedHashSet<>(list);
        Assertions.assertEquals(Arrays.asList("c", "d", "e"), CommonUtil.lastElements(set, 3));
    }

    @Test
    public void testLastElementsFromIterator() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");

        Assertions.assertEquals(Arrays.asList("c", "d", "e"), CommonUtil.lastElements(list.iterator(), 3));
        Assertions.assertEquals(Arrays.asList("a", "b", "c", "d", "e"), CommonUtil.lastElements(list.iterator(), 5));
        Assertions.assertEquals(Arrays.asList("a", "b", "c", "d", "e"), CommonUtil.lastElements(list.iterator(), 10));
        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements(list.iterator(), 0));

        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements(Collections.emptyIterator(), 5));

        Assertions.assertEquals(Collections.emptyList(), CommonUtil.lastElements((Iterator<String>) null, 5));

        Assertions.assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastElements(list.iterator(), -1));
    }

    @Test
    public void testLastElementsPreservesNullsAndMutability() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", null, "c"));

        assertEquals(Arrays.asList("a", null, "c"), CommonUtil.lastElements(set, 3));
        assertEquals(Arrays.asList("a", null, "c"), CommonUtil.lastElements(set, 9));
        assertEquals(Collections.singletonList("c"), CommonUtil.lastElements(set, 1));
        assertEquals(Arrays.asList(null, null), CommonUtil.lastElements(Arrays.asList(null, null, null).iterator(), 2));

        // The returned window is mutable and stores a real null.
        final List<String> window = CommonUtil.lastElements(Arrays.asList("a", null, "c").iterator(), 3);
        assertNull(window.get(1));
        window.set(0, "z");
        assertEquals(Arrays.asList("z", null, "c"), window);

        // A window wider than the initial capacity keeps every element in order.
        final List<Integer> source = new ArrayList<>();

        for (int i = 0; i < 3000; i++) {
            source.add(i % 7 == 0 ? null : i); // many nulls: the iterator overload sees them all
        }

        assertEquals(source.subList(1000, 3000), CommonUtil.lastElements(source.iterator(), 2000));

        // the same for a non-List Collection (a Set holds one null, so the elements are distinct here)
        final List<Integer> distinct = new ArrayList<>();

        for (int i = 0; i < 3000; i++) {
            distinct.add(i == 5 ? null : i);
        }

        assertEquals(distinct.subList(1000, 3000), CommonUtil.lastElements(new LinkedHashSet<>(distinct), 2000));
    }

    @Test
    public void testLastElementsSupportsNullElements() {
        final Set<String> set = new LinkedHashSet<>(Arrays.asList("a", null, "c"));

        assertEquals(Arrays.asList(null, "c"), CommonUtil.lastElements(set, 2));
        assertEquals(Arrays.asList(null, "c"), CommonUtil.lastElements(Arrays.asList("a", null, "c").iterator(), 2));
    }

    @Test
    public void tailOfGrowingMultisetUsesTheCountsObservedDuringTraversal() {
        final LinkedHashMap<String, MutableInt> entries = new LinkedHashMap<>() {
            @Override
            public Set<Map.Entry<String, MutableInt>> entrySet() {
                // Emulate an insertion between reading the previous total and taking the iterator.
                if (size() == 1) {
                    put("later", MutableInt.of(3));
                }
                return super.entrySet();
            }
        };
        entries.put("first", MutableInt.of(1));
        final Multiset<String> counts = new Multiset<>(entries);
        assertEquals(List.of("later", "later"), N.lastElements(ImmutableCollection.wrap(counts), 2));
        assertEquals(4, counts.sumOfOccurrences());
    }

    @Test
    public void testLastElementsCopiesTheWholeMultisetWhenTheLimitCoversIt() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", 2);
        counts.add(null, 2);
        counts.add("b");
        for (final int limit : new int[] { 5, Integer.MAX_VALUE }) {
            final List<String> result = N.lastElements(ImmutableCollection.wrap(counts), limit);
            assertEquals(Arrays.asList("a", "a", null, null, "b"), result);
            result.clear();
            assertEquals(5, counts.sumOfOccurrences());
        }
    }

    @Test
    public void testLastElementsConsumesOnlyTheRemainingArray() {
        final ObjIterator<String> input = ObjIterator.of("consumed", "skip", null, "last");
        assertEquals("consumed", input.next());
        assertEquals(Arrays.asList(null, "last"), N.lastElements(input, 2));
        assertFalse(input.hasNext());
    }

    @Test
    public void testLastElementsGrowsAWrappedWindowWhileEvictingPartOfARun() {
        // The first run is gone when the last ten single values arrive. Each replaces a copy in the
        // second run without freeing a storage slot, so the wrapped buffer must grow in encounter order.
        final List<Integer> singles = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            singles.add(i);
        }
        final ObjIterator<Integer> joined = Iterators.concat(Iterators.repeat(1, 40), Iterators.repeat(null, 40), singles.iterator());
        final List<Integer> expected = new ArrayList<>(Collections.nCopies(30, null));
        expected.addAll(singles);
        assertEquals(expected, N.lastElements(joined, 70));
        assertFalse(joined.hasNext());
    }

    @Test
    public void testLastElementsExpandsRunsAfterWindowWrapAndPartialEvictions() {
        final List<Integer> singles = new ArrayList<>();
        for (int i = 0; i < 85; i++) {
            singles.add(i);
        }
        final List<Integer> expected = new ArrayList<>(singles);
        expected.addAll(Collections.nCopies(74, null));
        expected.addAll(singles);
        expected.addAll(Collections.nCopies(64, -1));
        expected.addAll(singles);

        for (int n = 1; n <= expected.size() + 1; n++) {
            final ObjIterator<Integer> source = Iterators.concat(singles.iterator(), Iterators.repeat(null, 74), singles.iterator(), Iterators.repeat(-1, 64),
                    singles.iterator());
            assertEquals(expected.subList(Math.max(0, expected.size() - n), expected.size()), N.lastElements(source, n), "n=" + n);
            assertFalse(source.hasNext());
        }
    }

    @Test
    public void testLastElementsTracksEveryBoundAcrossIndexedCyclesAndAliases() {
        final ObjIterator<Integer> cycle = Iterators.cycle(List.of(1, 2, 3), 100);
        final ObjIterator<Integer> parent = cycle.skip(7).limit(190);
        final ObjIterator<Integer> child = ObjIterator.defer(() -> parent).limit(120);
        final ObjIterator<Integer> joined = Iterators.concat(Iterators.repeat(0, 40), child, ObjIterator.of(9));
        assertEquals(List.of(1, 2, 3, 1, 9), N.lastElements(joined, 5));
        assertEquals(2, parent.next());
        assertEquals(69, parent.count());
        assertEquals(103, cycle.count());

        final ObjIterator<Integer> array = Iterators.cycle(1, 2, 3, 4);
        assertEquals(List.of(3, 4, 1), N.lastElements(array.limit(101), 3));
        assertEquals(2, array.next());
        assertEquals(List.of(2, 3, 1, 2, 3), N.lastElements(Iterators.cycle(List.of(1, 2, 3), 7).skip(5), 5));
    }

    @Test
    public void testLastElementsPreservesScalarReadsAndFailurePosition() {
        final List<Integer> visits = new ArrayList<>();
        final ObjIterator<Integer> input = Iterators.concat(Iterators.repeat(4, 100), ObjIterator.of(5, 6));
        final Iterator<Integer> mapped = input.map(value -> {
            visits.add(value);
            if (value == 5) {
                throw new IllegalStateException();
            }
            return value;
        });

        assertTrue(N.lastElements(mapped, 0).isEmpty());
        assertTrue(visits.isEmpty());
        assertThrows(IllegalStateException.class, () -> N.lastElements(mapped, 3));
        assertEquals(101, visits.size());
        assertEquals(6, input.next());
    }

    @Test
    public void testLastElementsHandlesBoundedAndReplayedCycles() {
        final List<Integer> period = Arrays.asList(1, null, 3);
        final List<Integer> expected = Arrays.asList(null, 3, 1, null, 3);
        assertEquals(expected, N.lastElements(Iterators.cycle(period, Long.MAX_VALUE), 5));
        assertEquals(expected, N.lastElements(Iterators.cycle((Iterable<Integer>) period::iterator, Long.MAX_VALUE), 5));
        assertEquals(expected, N.lastElements(Iterators.cycle(new ArrayList<>(period), Long.MAX_VALUE), 5));
        assertEquals(List.of(3, 1, 2, 3, 1), N.lastElements(Iterators.cycleToSize(new ArrayDeque<>(List.of(1, 2, 3)), Long.MAX_VALUE), 5));
    }

    @Test
    public void testLastElementsRespectsTheOpenRoundOfALiveCollection() {
        // Leave room for one insertion so the deque can grow without moving its storage.
        final ArrayDeque<Integer> values = new ArrayDeque<>(8);
        values.addAll(List.of(1, 2, 3));
        final ObjIterator<Integer> ordinary = Iterators.cycle(values, 2);
        final ObjIterator<Integer> cycle = Iterators.cycle(values, 2);
        values.add(4);

        // An open iterator can still cover just three values. Compare against scalar
        // traversal because a deque may also detect the structural change.
        final List<Integer> expected = new ArrayList<>();
        try {
            while (ordinary.hasNext()) {
                expected.add(ordinary.next());
            }
        } catch (final java.util.ConcurrentModificationException ex) {
            assertThrows(java.util.ConcurrentModificationException.class, () -> N.lastElements(cycle, 7));
            return;
        }
        assertEquals(expected.subList(Math.max(0, expected.size() - 7), expected.size()), N.lastElements(cycle, 7));
    }

    @Test
    public void testLastEntry() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        com.landawn.abacus.util.u.Optional<Map.Entry<String, Integer>> entry = CommonUtil.lastEntry(map);
        assertTrue(entry.isPresent());
        assertEquals("b", entry.get().getKey());
        assertEquals(Integer.valueOf(2), entry.get().getValue());
    }

    // lastIndexOf

    @Test
    public void testLastIndexOf() {
        assertEquals(4, CommonUtil.lastIndexOf(new boolean[] { true, false, true, false, true }, true));
        assertEquals(-1, CommonUtil.lastIndexOf((boolean[]) null, true));
        assertEquals(2, CommonUtil.lastIndexOf(new boolean[] { true, false, true, false, true }, true, 3));

        assertEquals(4, CommonUtil.lastIndexOf(new char[] { 'a', 'b', 'c', 'd', 'c' }, 'c'));
        assertEquals(-1, CommonUtil.lastIndexOf(new char[] {}, 'c'));
        assertEquals(2, CommonUtil.lastIndexOf(new char[] { 'a', 'b', 'c', 'd', 'c' }, 'c', 3));

        assertEquals(4, CommonUtil.lastIndexOf(new byte[] { 1, 2, 3, 4, 3 }, (byte) 3));
        assertEquals(4, CommonUtil.lastIndexOf(new short[] { 1, 2, 3, 4, 3 }, (short) 3));
        assertEquals(4, CommonUtil.lastIndexOf(new int[] { 1, 2, 3, 4, 3 }, 3));
        assertEquals(-1, CommonUtil.lastIndexOf((int[]) null, 3));
        assertEquals(2, CommonUtil.lastIndexOf(new int[] { 1, 2, 3, 4, 3 }, 3, 3));
        assertEquals(4, CommonUtil.lastIndexOf(new long[] { 1L, 2L, 3L, 4L, 3L }, 3L));
        assertEquals(4, CommonUtil.lastIndexOf(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 3.0f }, 3.0f));
        assertEquals(4, CommonUtil.lastIndexOf(new double[] { 1.0, 2.0, 3.0, 4.0, 3.0 }, 3.0));

        String[] arr = { "a", "b", "c", "d", "c" };
        assertEquals(4, CommonUtil.lastIndexOf(arr, "c"));
        assertEquals(3, CommonUtil.lastIndexOf(new String[] { "a", null, "c", null }, null));
        assertEquals(2, CommonUtil.lastIndexOf(arr, "c", 3));

        List<String> list = Arrays.asList("a", "b", "c", "b", "d");
        assertEquals(3, CommonUtil.lastIndexOf(list, "b"));
        assertEquals(-1, CommonUtil.lastIndexOf((Collection<?>) null, "c"));
        assertEquals(3, CommonUtil.lastIndexOf(list, "b", 4));
        assertEquals(1, CommonUtil.lastIndexOf(list, "b", 2));
        assertEquals(-1, CommonUtil.lastIndexOf(new ArrayList<>(), "a", 0));
        assertEquals(2, CommonUtil.lastIndexOf(new LinkedList<>(Arrays.asList("a", "b", "c", "d", "c")), "c", 3));
    }

    @Test
    public void testLastIndexOf_tolerance() {
        float[] floats = { 1.0f, 2.0f, 3.001f, 4.0f, 3.002f };
        assertEquals(4, CommonUtil.lastIndexOf(floats, 3.0f, floats.length - 1, 0.01f));
        assertEquals(2, CommonUtil.lastIndexOf(floats, 3.0f, 3, 0.01f));
        assertEquals(-1, CommonUtil.lastIndexOf(floats, 3.0f, 3, 0.0001f));
        assertEquals(-1, CommonUtil.lastIndexOf((float[]) null, 3.0f, 0, 0.01f));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf(floats, 3.0f, floats.length - 1, -0.01f));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf((float[]) null, 1.0f, 0, -0.01f));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf(new float[0], 1.0f, -1, Float.NaN));

        double[] doubles = { 1.0, 2.0, 3.001, 4.0, 3.002 };
        assertEquals(4, CommonUtil.lastIndexOf(doubles, 3.0, doubles.length - 1, 0.01));
        assertEquals(2, CommonUtil.lastIndexOf(doubles, 3.0, 3, 0.01));
        assertEquals(-1, CommonUtil.lastIndexOf(doubles, 3.0, 3, 0.0001));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf((double[]) null, 1.0, 0, -0.01));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf(new double[0], 1.0, -1, Double.NaN));
    }

    @Test
    public void testLastIndexOf_toleranceStartIndexFromBackClamping() {
        final float[] floats = { 1.0f, 2.0f, 1.0f };
        assertEquals(-1, CommonUtil.lastIndexOf(floats, 1.0f, -1, 0.01f));
        assertEquals(-1, CommonUtil.lastIndexOf(floats, 1.0f, -100, 0.01f));
        assertEquals(2, CommonUtil.lastIndexOf(floats, 1.0f, floats.length, 0.01f));
        assertEquals(2, CommonUtil.lastIndexOf(floats, 1.0f, 99, 0.01f));
        assertEquals(0, CommonUtil.lastIndexOf(floats, 1.0f, 1, 0.01f));
        assertEquals(-1, CommonUtil.lastIndexOf((float[]) null, 1.0f, 1, 0.01f));

        final double[] doubles = { 1.0d, 2.0d, 1.0d };
        assertEquals(-1, CommonUtil.lastIndexOf(doubles, 1.0d, -1, 0.01d));
        assertEquals(-1, CommonUtil.lastIndexOf(doubles, 1.0d, -100, 0.01d));
        assertEquals(2, CommonUtil.lastIndexOf(doubles, 1.0d, doubles.length, 0.01d));
        assertEquals(2, CommonUtil.lastIndexOf(doubles, 1.0d, 99, 0.01d));
        assertEquals(0, CommonUtil.lastIndexOf(doubles, 1.0d, 1, 0.01d));
        assertEquals(-1, CommonUtil.lastIndexOf((double[]) null, 1.0d, 1, 0.01d));
    }

    @Test
    public void testLastIndexOfIgnoreCase() {
        String[] arr = { "Apple", "Banana", "apple" };
        assertEquals(2, CommonUtil.lastIndexOfIgnoreCase(arr, "APPLE"));
        assertEquals(-1, CommonUtil.lastIndexOfIgnoreCase(arr, "grape"));
    }

    @Test
    public void testLastIndexOfIgnoreCase_withStartIndex() {
        String[] arr = { "A", "B", "C", "D", "c" };
        Assertions.assertEquals(2, CommonUtil.lastIndexOfIgnoreCase(arr, "C", 3));
        Assertions.assertEquals(-1, CommonUtil.lastIndexOfIgnoreCase(arr, "C", -1));
    }

    @Test
    public void testLastIndexOfSubList() {
        List<Integer> list = Arrays.asList(1, 2, 3, 2, 3, 4);
        List<Integer> subList = Arrays.asList(2, 3);
        assertEquals(3, CommonUtil.lastIndexOfSubList(list, subList));

        assertEquals(0, Strings.lastIndexOf("", ""));
        assertEquals(0, "".lastIndexOf(""));
        assertEquals(0, Collections.lastIndexOfSubList(CommonUtil.emptyList(), CommonUtil.emptyList()));
        assertEquals(0, CommonUtil.lastIndexOfSubList(CommonUtil.emptyList(), CommonUtil.emptyList()));
        assertEquals(0, Index.lastOfSubList(CommonUtil.emptyList(), CommonUtil.emptyList()).orElseThrow());
        assertEquals(0, Index.lastOfSubList(CommonUtil.emptyList(), 0, CommonUtil.emptyList()).orElseThrow());
        assertEquals(Collections.lastIndexOfSubList(CommonUtil.emptyList(), CommonUtil.emptyList()),
                CommonUtil.lastIndexOfSubList(CommonUtil.emptyList(), CommonUtil.emptyList()));
    }

    @Test
    public void testLastIndexOfSubList_withStartIndex() {
        List<String> source = Arrays.asList("a", "b", "c", "d", "c", "d");
        List<String> sub = Arrays.asList("c", "d");
        Assertions.assertEquals(2, CommonUtil.lastIndexOfSubList(source, sub, 3));
        Assertions.assertEquals(-1, CommonUtil.lastIndexOfSubList(source, sub, 1));
    }

    // lastNonNull

    @Test
    public void testLastNonNull() {
        com.landawn.abacus.util.u.Optional<String> result = CommonUtil.lastNonNull(null, "first", null, "second", null);
        assertTrue(result.isPresent());
        assertEquals("second", result.get());
    }

    @Test
    public void testLastNonNull2() {
        assertEquals("b", CommonUtil.lastNonNull("a", "b").get());
        assertEquals("a", CommonUtil.lastNonNull("a", null).get());
        assertFalse(CommonUtil.lastNonNull(null, null).isPresent());
    }

    @Test
    public void testLastNonNull_Iterable_Deque() {
        // LinkedList implements Deque and supports null; descendingIterator is used
        java.util.LinkedList<String> deque = new java.util.LinkedList<>(Arrays.asList(null, "first", null, "last"));
        com.landawn.abacus.util.u.Optional<String> result = CommonUtil.lastNonNull(deque);
        assertTrue(result.isPresent());
        assertEquals("last", result.get());
    }

    @Test
    public void testLastNonNull_Iterable_Deque_AllNull() {
        java.util.LinkedList<String> deque = new java.util.LinkedList<>(Arrays.asList(null, null));
        com.landawn.abacus.util.u.Optional<String> result = CommonUtil.lastNonNull(deque);
        assertFalse(result.isPresent());
    }

    @Test
    public void testLastNonNull_Iterable_LinkedHashSet_uncovered() {
        LinkedHashSet<String> set = new LinkedHashSet<>(Arrays.asList("a", "b", "c"));
        com.landawn.abacus.util.u.Optional<String> result = CommonUtil.lastNonNull(set);
        assertTrue(result.isPresent());
        assertEquals("c", result.get());
    }

    @Test
    public void testLastNonNullIterable() {
        List<String> list = Arrays.asList("a", "b", null, "d", null);
        Assertions.assertEquals("d", CommonUtil.lastNonNull(list).get());

        Assertions.assertFalse(CommonUtil.lastNonNull(Collections.emptyList()).isPresent());

        Assertions.assertFalse(CommonUtil.lastNonNull((Iterable<String>) null).isPresent());

        List<String> allNulls = Arrays.asList(null, null, null);
        Assertions.assertFalse(CommonUtil.lastNonNull(allNulls).isPresent());

        ArrayList<String> arrayList = new ArrayList<>(list);
        Assertions.assertEquals("d", CommonUtil.lastNonNull(arrayList).get());

    }

    @Test
    public void testLastNonNullIterator() {
        List<String> list = Arrays.asList("a", "b", null, "d", null);
        Assertions.assertEquals("d", CommonUtil.lastNonNull(list.iterator()).get());

        Assertions.assertFalse(CommonUtil.lastNonNull(Collections.emptyIterator()).isPresent());

        Assertions.assertFalse(CommonUtil.lastNonNull((Iterator<String>) null).isPresent());

        List<String> allNulls = Arrays.asList(null, null, null);
        Assertions.assertFalse(CommonUtil.lastNonNull(allNulls.iterator()).isPresent());
    }

    @Test
    public void testLastNonNullThree() {
        Assertions.assertEquals("c", CommonUtil.lastNonNull("a", "b", "c").get());

        Assertions.assertEquals("b", CommonUtil.lastNonNull("a", "b", null).get());

        Assertions.assertEquals("a", CommonUtil.lastNonNull("a", null, null).get());

        Assertions.assertFalse(CommonUtil.lastNonNull(null, null, null).isPresent());
    }

    @Test
    public void testLastNonNullTwo() {
        Assertions.assertEquals("b", CommonUtil.lastNonNull("a", "b").get());

        Assertions.assertEquals("b", CommonUtil.lastNonNull(null, "b").get());

        Assertions.assertEquals("a", CommonUtil.lastNonNull("a", null).get());

        Assertions.assertFalse(CommonUtil.lastNonNull(null, null).isPresent());
    }

    @Test
    public void testLastNonNullVarargs() {
        Assertions.assertEquals("d", CommonUtil.lastNonNull("a", "b", null, "d", null).get());

        Assertions.assertFalse(CommonUtil.lastNonNull(new String[] {}).isPresent());

        Assertions.assertFalse(CommonUtil.lastNonNull((String[]) null).isPresent());

        Assertions.assertFalse(CommonUtil.lastNonNull(new String[] { null, null, null }).isPresent());
    }

    @Test
    public void testLastNonNullOrDefault_Array() {
        String[] arr = { "first", "second", null, null };
        assertEquals("second", CommonUtil.lastNonNullOrDefault(arr, "default"));
        String[] allNull = { null, null };
        assertEquals("default", CommonUtil.lastNonNullOrDefault(allNull, "default"));
        assertEquals("default", CommonUtil.lastNonNullOrDefault((String[]) null, "default"));
    }

    // lastOrDefaultIfEmpty

    @Test
    public void testLastOrDefaultIfEmpty() {
        List<String> list = Arrays.asList("a", "b");
        assertEquals("b", CommonUtil.lastOrDefaultIfEmpty(list, "default"));
        assertEquals("default", CommonUtil.lastOrDefaultIfEmpty(new ArrayList<>(), "default"));
    }

    @Test
    public void testLastOrDefaultIfEmptyArray() {
        String[] arr = { "a", "b", "c" };
        Assertions.assertEquals("c", CommonUtil.lastOrDefaultIfEmpty(arr, "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty(new String[] {}, "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty((String[]) null, "default"));
    }

    @Test
    public void testLastOrDefaultIfEmptyIterable() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastOrDefaultIfEmpty(list, "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty(Collections.emptyList(), "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty((Iterable<String>) null, "default"));

        ArrayList<String> arrayList = new ArrayList<>(list);
        Assertions.assertEquals("c", CommonUtil.lastOrDefaultIfEmpty(arrayList, "default"));

        Deque<String> deque = new ArrayDeque<>(list);
        Assertions.assertEquals("c", CommonUtil.lastOrDefaultIfEmpty(deque, "default"));
    }

    @Test
    public void testLastOrDefaultIfEmptyIterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastOrDefaultIfEmpty(list.iterator(), "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty(Collections.emptyIterator(), "default"));

        Assertions.assertEquals("default", CommonUtil.lastOrDefaultIfEmpty((Iterator<String>) null, "default"));
    }

    // lastOrNullIfEmpty

    @Test
    public void testLastOrNullIfEmpty() {
        List<String> list = Arrays.asList("a", "b");
        assertEquals("b", CommonUtil.lastOrNullIfEmpty(list));
        assertNull(CommonUtil.lastOrNullIfEmpty(new ArrayList<>()));
    }

    @Test
    public void testLastOrNullIfEmptyArray() {
        String[] arr = { "a", "b", "c" };
        Assertions.assertEquals("c", CommonUtil.lastOrNullIfEmpty(arr));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty(new String[] {}));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty((String[]) null));
    }

    @Test
    public void testLastOrNullIfEmptyIterable() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastOrNullIfEmpty(list));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty(Collections.emptyList()));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty((Iterable<String>) null));
    }

    @Test
    public void testLastOrNullIfEmptyIterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        Assertions.assertEquals("c", CommonUtil.lastOrNullIfEmpty(list.iterator()));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty(Collections.emptyIterator()));

        Assertions.assertNull(CommonUtil.lastOrNullIfEmpty((Iterator<String>) null));
    }

}
