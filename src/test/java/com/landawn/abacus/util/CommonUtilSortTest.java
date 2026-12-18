package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ForkJoinPool;

import org.junit.jupiter.api.Test;

public class CommonUtilSortTest extends CommonUtilTestSupport {

    @Test
    public void immutableRepetitionsRejectSortBeforeMaterializingBillionsOfEntries() {
        final int size = Integer.MAX_VALUE;
        final List<Integer> values = Collections.nCopies(size, 2);
        assertThrows(UnsupportedOperationException.class, () -> N.sort(values));
        assertThrows(UnsupportedOperationException.class, () -> N.reverseSort(values, 1, size - 1));
        assertThrows(UnsupportedOperationException.class, () -> N.parallelSort(values, 2, size - 3, Comparator.reverseOrder()));
        assertThrows(UnsupportedOperationException.class, () -> N.sort(ImmutableList.wrap(values), 1, size - 8));
        assertThrows(IndexOutOfBoundsException.class, () -> N.sort(values, -1, size, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.parallelSort(values, 1, size - 1, null));

        N.sort(values, size - 1, size);
        N.parallelSort(values, size, size);
        assertEquals(2, values.getLast());
    }

    @Test
    public void sortingSmallRepetitionsPreservesObservableComparisons() {
        final List<String> values = Collections.nCopies(6, "same");
        final IllegalStateException failure = new IllegalStateException();
        final Comparator<String> comparator = (left, right) -> {
            throw failure;
        };

        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.sort(values, comparator)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.parallelSort(values, 1, 4, comparator)));
        assertThrows(NullPointerException.class, () -> N.sort(Collections.<String> nCopies(5, null), Comparator.naturalOrder()));
    }

    @Test
    public void partialSortKeepsCopyOnWriteSublistAndItsReverseUsable() {
        for (int type = 0; type < 4; type++) {
            final List<Integer> root = new CopyOnWriteArrayList<>(List.of(0, 1, 4, 5, 3, 2, 6, 7));
            final List<Integer> range = root.subList(1, 7);
            final List<Integer> view = switch (type) {
                case 0 -> range;
                case 1 -> range.reversed();
                case 2 -> Collections.synchronizedList(range);
                default -> Collections.checkedList(range.reversed(), Integer.class);
            };
            final List<Integer> expected = new ArrayList<>(view);
            expected.subList(1, 4).sort(Comparator.naturalOrder());
            N.sort(view, 1, 4);
            assertEquals(expected, view);
            expected.subList(1, 4).sort(Comparator.reverseOrder());
            N.reverseSort(view, 1, 4);
            assertEquals(expected, view);
            expected.subList(2, 6).sort(Comparator.naturalOrder());
            N.parallelSort(view, 2, 6);
            assertEquals(expected, view);
            assertEquals(0, root.getFirst());
            assertEquals(7, root.getLast());
        }
    }

    @Test
    public void parallelSortWritesInViewOrder() {
        final List<Integer> ascending = ascending(1, 16_399);
        for (final List<Integer> view : List.of(new ArrayList<>(ascending).reversed(), new LinkedList<>(ascending).reversed(),
                new CopyOnWriteArrayList<>(ascending).reversed(), Arrays.asList(ascending.toArray(Integer[]::new)).reversed(),
                Collections.synchronizedList(new ArrayList<>(ascending).reversed()))) {
            N.parallelSort(view);
            assertEquals(ascending, view);

            final List<Integer> expected = new ArrayList<>(ascending);
            Collections.reverse(expected.subList(3, expected.size() - 3));
            N.parallelSort(view, 3, view.size() - 3, Comparator.reverseOrder());
            assertEquals(expected, view);
        }
    }

    @Test
    public void parallelSortKeepsTiesInEncounterOrderAcrossUnevenPartitions() {
        // The original index identifies each row even when a key spans multiple merge boundaries.
        record Row(int index, int key) {
        }
        final Row[] rows = new Row[65_545];
        final Random random = new Random(37);
        Arrays.setAll(rows, i -> new Row(i, random.nextInt(5)));
        final Row[] expected = rows.clone();
        final Comparator<Row> comparator = Comparator.comparingInt(Row::key);
        final List<Row> list = new ArrayList<>(Arrays.asList(rows));
        Arrays.sort(expected, 3, rows.length - 5, comparator);

        try (ForkJoinPool pool = new ForkJoinPool(3)) {
            pool.submit(() -> N.parallelSort(rows, 3, rows.length - 5, comparator)).join();
            pool.submit(() -> N.parallelSort(list, 3, list.size() - 5, comparator)).join();
        }

        assertArrayEquals(expected, rows);
        assertEquals(Arrays.asList(expected), list);
    }

    @Test
    public void aFailedParallelMergeKeepsEveryArrayElement() {
        org.junit.jupiter.api.Assumptions.assumeTrue(InternalUtil.CPU_CORES > 1);
        record Item(int key, int id) {
        }

        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            // The two halves have even and odd keys respectively. The first comparison of 2 with 3
            // occurs only after the merge has moved a right-hand element over a buffered left one.
            for (final int copies : new int[] { 1, 16 }) {
                final Item[] values = new Item[8193 + 2];
                for (int i = 0; i < 8193; i++) {
                    values[i + 1] = new Item(i < 4096 ? i / copies * 2 : (i - 4096) / copies * 2 + 1, i);
                }

                final Item[] before = values.clone();
                final IllegalStateException failure = new IllegalStateException("mid-merge");
                final IllegalStateException thrown = pool
                        .submit(() -> assertThrows(IllegalStateException.class, () -> N.parallelSort(values, 1, values.length - 1, (a, b) -> {
                            if (a.key() == 2 && b.key() == 3) {
                                throw failure;
                            }
                            return Integer.compare(a.key(), b.key());
                        })))
                        .join();

                assertSame(failure, thrown);
                Arrays.sort(values, 1, values.length - 1, Comparator.comparingInt(Item::id));
                assertArrayEquals(before, values);
            }
        }
    }

    @Test
    public void parallelSortWaitsForBothFailingComparisons() {
        final Integer[] values = new Integer[8193];
        Arrays.setAll(values, i -> i);
        values[0] = 1;
        values[1] = 0;
        final IllegalArgumentException first = new IllegalArgumentException("left");
        final IllegalArgumentException second = new IllegalArgumentException("right") {
            private static final long serialVersionUID = 1L;

            @Override
            public Throwable getCause() {
                throw new AssertionError("Failure handling must not call a comparator exception's cause accessor");
            }
        };

        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            final IllegalArgumentException failure = pool.submit(() -> assertThrows(IllegalArgumentException.class, () -> N.parallelSort(values, (a, b) -> {
                if (a >= values.length / 2) {
                    throw second;
                }

                if (a == 0 && b == 1) {
                    throw first;
                }

                return Integer.compare(a, b);
            }))).join();

            assertSame(first, failure);

            if (InternalUtil.CPU_CORES > 1) {
                assertEquals(1, failure.getSuppressed().length);
                assertSame(second, failure.getSuppressed()[0]);
            }
        }
    }

    @Test
    public void parallelSortPreservesWorkerFailuresAndAvoidsSelfSuppression() {
        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            for (final boolean both : new boolean[] { false, true }) {
                final AssertionError failure = new AssertionError("comparison failed");
                final Integer[] values = new Integer[8193];
                Arrays.setAll(values, i -> i);
                values[0] = 1;
                values[1] = 0;

                final AssertionError thrown = pool.submit(() -> assertThrows(AssertionError.class, () -> N.parallelSort(values, (a, b) -> {
                    if (a >= values.length / 2 || (both && a == 0 && b == 1)) {
                        throw failure;
                    }

                    return Integer.compare(a, b);
                }))).join();

                assertSame(failure, thrown);
                assertEquals(0, failure.getSuppressed().length);
            }
        }
    }

    @Test
    public void parallelSortRecordsRepeatedFailuresOnceInPartitionOrder() {
        final Integer[] values = new Integer[65_536];
        Arrays.setAll(values, i -> i);
        values[0] = 1;
        values[1] = 0;
        final IllegalStateException first = new IllegalStateException("first");
        final IllegalStateException second = new IllegalStateException("second");
        final IllegalStateException third = new IllegalStateException("third");
        final IllegalStateException earlier = new IllegalStateException("earlier");
        first.addSuppressed(earlier);

        // Two siblings fail with the same pair in opposite orders. Suppressing a sibling
        // in each worker would make the two exceptions suppress one another.
        final IllegalStateException[] failures = { first, second, second, first, third, second, earlier, first };
        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            final IllegalStateException thrown = pool.submit(() -> assertThrows(IllegalStateException.class, () -> N.parallelSort(values, (a, b) -> {
                if (a >= 8192 || (a == 0 && b == 1)) {
                    throw failures[a / 8192];
                }
                return Integer.compare(a, b);
            }))).join();

            assertSame(first, thrown);
            if (InternalUtil.CPU_CORES > 1) {
                assertArrayEquals(new Throwable[] { earlier, second, third }, thrown.getSuppressed());
            }
            assertEquals(0, earlier.getSuppressed().length);
            assertEquals(0, second.getSuppressed().length);
            assertEquals(0, third.getSuppressed().length);
        }
    }

    @Test
    public void parallelSortKeepsUndeclaredCheckedFailuresFromTheRightPartition() {
        final Integer[] values = new Integer[8193];
        Arrays.setAll(values, i -> i);
        values[0] = 1;
        values[1] = 0;
        final java.io.IOException failure = new java.io.IOException("worker");
        try (ForkJoinPool pool = new ForkJoinPool(2)) {
            final java.io.IOException thrown = pool.submit(() -> assertThrows(java.io.IOException.class, () -> N.parallelSort(values, (a, b) -> {
                if (a >= values.length / 2) {
                    throw ExceptionUtil.sneakyThrow(failure);
                }
                return Integer.compare(a, b);
            }))).join();
            assertSame(failure, thrown);
        }
    }

    @Test
    public void parallelSortHandlesDescendingKeysWithoutReversingTies() {
        final Integer[] values = new Integer[20_001];
        Arrays.setAll(values, i -> values.length - i);
        final Integer[] expected = values.clone();
        Arrays.sort(expected, Comparator.comparingInt(i -> i / 2));
        N.parallelSortByInt(values, i -> i / 2);
        assertArrayEquals(expected, values);
    }

    /**
     * {@code parallelSort} of a {@code CopyOnWriteArrayList} must not depend on its size.
     *
     * <p>Check both the original cutoff of 2000 and the parallel merge cutoff. An element-wise write-back
     * used to throw {@code UnsupportedOperationException} when the list was large enough to use a copy.</p>
     */
    @Test
    public void testParallelSort_CopyOnWriteArrayListAboveThreshold() {
        for (final int n : new int[] { 2000, 2001, 5000, 8192, 8193 }) {
            final List<Integer> cow = descendingCopyOnWrite(n);

            CommonUtil.parallelSort(cow, Comparator.<Integer> naturalOrder());

            assertEquals(ascending(1, n), new ArrayList<>(cow));
        }
    }

    /**
     * A small subrange is sorted through the list view even on multicore machines.
     */
    @Test
    public void testParallelSort_PartialRangeOfCopyOnWriteArrayList() {
        final List<Integer> cow = descendingCopyOnWrite(10);

        CommonUtil.parallelSort(cow, 1, 9, Comparator.<Integer> naturalOrder());

        assertEquals(Arrays.asList(10, 2, 3, 4, 5, 6, 7, 8, 9, 1), new ArrayList<>(cow));
    }

    // sort

    @Test
    public void testSort_arrays() {
        CommonUtil.sort((boolean[]) null);
        CommonUtil.sort(new boolean[0]);
        boolean[] bools = { true, false, true, false, false };
        CommonUtil.sort(bools);
        assertArrayEquals(new boolean[] { false, false, false, true, true }, bools);
        boolean[] already = { false, false, true, true };
        CommonUtil.sort(already);
        assertArrayEquals(new boolean[] { false, false, true, true }, already);

        CommonUtil.sort((char[]) null);
        CommonUtil.sort(new char[0]);
        char[] chars = { 'd', 'b', 'a', 'c' };
        CommonUtil.sort(chars);
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, chars);

        CommonUtil.sort((byte[]) null);
        byte[] bytes = { 4, 2, 1, 3 };
        CommonUtil.sort(bytes);
        assertArrayEquals(new byte[] { 1, 2, 3, 4 }, bytes);

        CommonUtil.sort((short[]) null);
        short[] shorts = { 4, 2, 1, 3 };
        CommonUtil.sort(shorts);
        assertArrayEquals(new short[] { 1, 2, 3, 4 }, shorts);

        CommonUtil.sort((int[]) null);
        CommonUtil.sort(new int[0]);
        int[] ints = { 3, 1, 4, 1, 5 };
        CommonUtil.sort(ints);
        assertTrue(CommonUtil.isSorted(ints));
        assertTrue(CommonUtil.equals(ints, new int[] { 1, 1, 3, 4, 5 }));

        CommonUtil.sort((long[]) null);
        long[] longs = { 4L, 2L, 1L, 3L };
        CommonUtil.sort(longs);
        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L }, longs);

        CommonUtil.sort((float[]) null);
        float[] floats = { 4.0f, 2.0f, 1.0f, 3.0f };
        CommonUtil.sort(floats);
        assertArrayEquals(new float[] { 1.0f, 2.0f, 3.0f, 4.0f }, floats);

        CommonUtil.sort((double[]) null);
        double[] doubles = { 4.0, 2.0, 1.0, 3.0 };
        CommonUtil.sort(doubles);
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0 }, doubles);

        CommonUtil.sort((Object[]) null);
        CommonUtil.sort(new Object[0]);
        String[] strings = { "c", "a", "b" };
        CommonUtil.sort(strings);
        assertTrue(CommonUtil.equals(strings, new String[] { "a", "b", "c" }));
        String[] withNulls = { "b", null, "a", null };
        CommonUtil.sort(withNulls);
        assertArrayEquals(new String[] { null, null, "a", "b" }, withNulls);

        String[] byLength = { "aaa", "b", "cc" };
        CommonUtil.sort(byLength, Comparator.comparing(String::length));
        assertArrayEquals(new String[] { "b", "cc", "aaa" }, byLength);
    }

    @Test
    public void testSort_listAndBy() {
        CommonUtil.sort((List<String>) null);
        CommonUtil.sort(new ArrayList<String>());
        List<String> list = new ArrayList<>(Arrays.asList("c", "a", "b"));
        CommonUtil.sort(list);
        assertEquals(Arrays.asList("a", "b", "c"), list);

        List<String> ranged = new ArrayList<>(Arrays.asList("e", "d", "c", "b", "a"));
        CommonUtil.sort(ranged, 1, 4);
        assertEquals(Arrays.asList("e", "b", "c", "d", "a"), ranged);

        List<String> byCmp = new ArrayList<>(Arrays.asList("aaa", "b", "cc"));
        CommonUtil.sort(byCmp, Comparator.comparing(String::length));
        assertEquals(Arrays.asList("b", "cc", "aaa"), byCmp);

        List<String> rangedCmp = new ArrayList<>(Arrays.asList("d", "b", "a", "c", "e"));
        CommonUtil.sort(rangedCmp, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList("d", "a", "b", "c", "e"), rangedCmp);

        List<Integer> full = new ArrayList<>(Arrays.asList(3, 1, 4, 1, 5));
        CommonUtil.sort(full, 0, full.size(), Comparator.naturalOrder());
        assertEquals(Arrays.asList(1, 1, 3, 4, 5), full);

        List<String> empty = new ArrayList<>();
        CommonUtil.sort(empty, 0, 0, Comparator.naturalOrder());
        assertTrue(empty.isEmpty());

        List<String> rejectNull = new ArrayList<>(Arrays.asList("d", "b", "a", "c", "e"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.sort(rejectNull, 1, 4, (Comparator<String>) null));
        assertEquals(Arrays.asList("d", "b", "a", "c", "e"), rejectNull);

        List<String> byLength = new ArrayList<>(Arrays.asList("e", "aaa", "b", "cc", "d"));
        CommonUtil.sort(byLength, 1, 4, Comparator.comparing(String::length));
        assertEquals(Arrays.asList("e", "b", "cc", "aaa", "d"), byLength);

        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.sort(new ArrayList<Integer>(), 1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.sort((List<Integer>) null, 1, 3));
        CommonUtil.sort(new ArrayList<Integer>(), 0, 0);
        List<Integer> validRange = new ArrayList<>(Arrays.asList(3, 1, 2));
        CommonUtil.sort(validRange, 0, 3);
        assertEquals(Arrays.asList(1, 2, 3), validRange);

        List<String> by = new ArrayList<>(Arrays.asList("apple", "pie", "a", "dog"));
        CommonUtil.sortBy(by, String::length);
        assertEquals("a", by.get(0));
        assertEquals(3, by.get(1).length());
        assertEquals("apple", by.get(3));

        List<String> byInt = new ArrayList<>(Arrays.asList("apple", "zoo", "a", "be"));
        CommonUtil.sortByInt(byInt, String::length);
        assertEquals("a", byInt.get(0));
        assertEquals(2, byInt.get(1).length());
        assertEquals("apple", byInt.get(3));

        List<String> byLong = new ArrayList<>(Arrays.asList("apple", "pie", "a"));
        CommonUtil.sortByLong(byLong, s -> (long) s.length());
        assertEquals(Arrays.asList("a", "pie", "apple"), byLong);

        List<String> byFloat = new ArrayList<>(Arrays.asList("apple", "pie", "a"));
        CommonUtil.sortByFloat(byFloat, s -> (float) s.length());
        assertEquals(Arrays.asList("a", "pie", "apple"), byFloat);

        List<String> byDouble = new ArrayList<>(Arrays.asList("apple", "pie", "a"));
        CommonUtil.sortByDouble(byDouble, s -> (double) s.length());
        assertEquals(Arrays.asList("a", "pie", "apple"), byDouble);
    }

    /**
     * A partial-range sort of a {@code CopyOnWriteArrayList} must not throw.
     *
     * <p>{@code CopyOnWriteArrayList} does not support {@code listIterator().set(E)}, which an element-wise write-back once
     * used. Since 2026-09-24 (C-108) a range is sorted through {@code list.subList(from, to).sort(cmp)}, a single bulk
     * write (one array copy on a copy-on-write list) instead of one {@code set} per element; a full-range sort delegates to
     * {@code list.sort}.</p>
     */
    @Test
    public void testSort_PartialRangeOfCopyOnWriteArrayList() {
        final List<Integer> full = new CopyOnWriteArrayList<>(Arrays.asList(5, 4, 3, 2, 1));
        CommonUtil.sort(full, 0, 5, Comparator.<Integer> naturalOrder());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), new ArrayList<>(full));

        final List<Integer> partial = new CopyOnWriteArrayList<>(Arrays.asList(5, 4, 3, 2, 1));
        CommonUtil.sort(partial, 1, 4, Comparator.<Integer> naturalOrder());
        assertEquals(Arrays.asList(5, 2, 3, 4, 1), new ArrayList<>(partial));
    }

    /** The non-{@code RandomAccess} write-back branch must still sort a partial range correctly. */
    @Test
    public void testSort_PartialRangeOfLinkedList() {
        final List<Integer> list = new LinkedList<>(Arrays.asList(5, 4, 3, 2, 1));
        CommonUtil.sort(list, 1, 4, Comparator.<Integer> naturalOrder());
        assertEquals(Arrays.asList(5, 2, 3, 4, 1), new ArrayList<>(list));
    }

    @Test
    public void testSort_range() {
        boolean[] bools = { true, true, false, true, false };
        CommonUtil.sort(bools, 1, 4);
        assertArrayEquals(new boolean[] { true, false, true, true, false }, bools);
        boolean[] emptyRange = { true, false };
        CommonUtil.sort(emptyRange, 1, 1);
        assertArrayEquals(new boolean[] { true, false }, emptyRange);
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.sort(bools, -1, 2));

        char[] chars = { 'd', 'c', 'b', 'a', 'e' };
        CommonUtil.sort(chars, 1, 4);
        assertArrayEquals(new char[] { 'd', 'a', 'b', 'c', 'e' }, chars);

        byte[] bytes = { 5, 3, 2, 1, 4 };
        CommonUtil.sort(bytes, 1, 4);
        assertArrayEquals(new byte[] { 5, 1, 2, 3, 4 }, bytes);

        short[] shorts = { 5, 3, 2, 1, 4 };
        CommonUtil.sort(shorts, 1, 4);
        assertArrayEquals(new short[] { 5, 1, 2, 3, 4 }, shorts);

        int[] ints = { 5, 3, 2, 1, 4 };
        CommonUtil.sort(ints, 1, 4);
        assertArrayEquals(new int[] { 5, 1, 2, 3, 4 }, ints);

        long[] longs = { 5L, 3L, 2L, 1L, 4L };
        CommonUtil.sort(longs, 1, 4);
        assertArrayEquals(new long[] { 5L, 1L, 2L, 3L, 4L }, longs);

        float[] floats = { 5.0f, 3.0f, 2.0f, 1.0f, 4.0f };
        CommonUtil.sort(floats, 1, 4);
        assertArrayEquals(new float[] { 5.0f, 1.0f, 2.0f, 3.0f, 4.0f }, floats);

        double[] doubles = { 5.0, 3.0, 2.0, 1.0, 4.0 };
        CommonUtil.sort(doubles, 1, 4);
        assertArrayEquals(new double[] { 5.0, 1.0, 2.0, 3.0, 4.0 }, doubles);

        String[] strings = { "e", "d", "c", "b", "a" };
        CommonUtil.sort(strings, 1, 4);
        assertArrayEquals(new String[] { "e", "b", "c", "d", "a" }, strings);

        String[] byLength = { "e", "aaa", "b", "cc", "d" };
        CommonUtil.sort(byLength, 1, 4, Comparator.comparing(String::length));
        assertArrayEquals(new String[] { "e", "b", "cc", "aaa", "d" }, byLength);
    }

    /**
     * The two overloads that delegate to {@code sort(List, int, int, Comparator)} inherit the fix.
     *
     * <p>{@code sort(List, int, int)} forwards with the natural comparator and {@code reverseSort(List, int, int)}
     * with the reversed one, so both used to throw {@code UnsupportedOperationException} on a partial range of a
     * copy-on-write list too.</p>
     */
    @Test
    public void testSortAndReverseSort_PartialRangeOfCopyOnWriteArrayList_DelegatingOverloads() {
        final List<Integer> natural = new CopyOnWriteArrayList<>(Arrays.asList(5, 4, 3, 2, 1));
        CommonUtil.sort(natural, 1, 4);
        assertEquals(Arrays.asList(5, 2, 3, 4, 1), new ArrayList<>(natural));

        final List<Integer> reversed = new CopyOnWriteArrayList<>(Arrays.asList(1, 2, 3, 4, 5));
        CommonUtil.reverseSort(reversed, 1, 4);
        assertEquals(Arrays.asList(1, 4, 3, 2, 5), new ArrayList<>(reversed));
    }

    private static List<Integer> descendingCopyOnWrite(final int n) {
        final List<Integer> values = new ArrayList<>(n);

        for (int i = n; i > 0; i--) {
            values.add(i);
        }

        return new CopyOnWriteArrayList<>(values);
    }

    private static List<Integer> ascending(final int fromInclusive, final int toInclusive) {
        final List<Integer> expected = new ArrayList<>();

        for (int i = fromInclusive; i <= toInclusive; i++) {
            expected.add(i);
        }

        return expected;
    }

}
