package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.RandomAccess;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.u.OptionalInt;

public class IndexTest extends IndexTestSupport {

    @Test
    public void testSequentialSearchStopsAtFirstCompleteWindowInEachDirection() {
        final List<Integer> reads = new ArrayList<>();
        final List<Integer> source = new AbstractList<>() {
            @Override
            public Integer get(final int index) {
                reads.add(index);
                return index % 4;
            }

            @Override
            public int size() {
                return 64;
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("Search should not materialize the source");
            }
        };

        final List<Integer> pattern = new LinkedList<>(List.of(9, 0, 1, 2, 8));
        assertEquals(4, Index.ofSubList(source, 1, pattern, 1, 3).orElseThrow());
        assertEquals(List.of(1, 2, 3, 4, 5, 6), reads);

        reads.clear();
        assertEquals(60, Index.lastOfSubList(source, pattern.subList(1, 4)).orElseThrow());
        assertEquals(List.of(63, 62, 61, 60), reads);

        reads.clear();
        assertFalse(Index.lastOfSubList(source, 2, List.of(3, 0, 1)).isPresent());
        assertEquals(List.of(4, 3, 2, 1, 0), reads);
    }

    @Test
    public void testRepeatedSubListCandidatesRespectSliceAndBounds() {
        final List<String> pattern = List.of("z", "x", "x", "y");

        for (final List<String> source : List.of(Collections.nCopies(1000, "x"), ImmutableList.wrap(Collections.nCopies(1000, "x")).reversed())) {
            assertEquals(18, Index.ofSubList(source, 18, pattern, 1, 2).orElseThrow());
            assertEquals(998, Index.lastOfSubList(source, 999, pattern, 1, 2).orElseThrow());
            assertEquals(5, Index.lastOfSubList(source, 5, pattern, 1, 2).orElseThrow());
            assertFalse(Index.ofSubList(source, 0, pattern, 1, 3).isPresent());
            assertFalse(Index.lastOfSubList(source, 2, pattern, 1, 3).isPresent());
            assertFalse(Index.ofSubList(source, 999, pattern, 1, 2).isPresent());
            assertFalse(Index.lastOfSubList(source, -1, pattern, 1, 2).isPresent());
        }

        final List<String> nulls = Collections.nCopies(12, null);
        assertEquals(3, Index.ofSubList(nulls, 3, Collections.nCopies(7, null)).orElseThrow());
        assertEquals(5, Index.lastOfSubList(nulls, Collections.nCopies(7, null)).orElseThrow());

        final AtomicInteger comparisons = new AtomicInteger();
        final Object custom = new Object() {
            @Override
            public boolean equals(final Object other) {
                comparisons.incrementAndGet();
                return this == other;
            }

            @Override
            public int hashCode() {
                return 1;
            }
        };
        assertFalse(Index.ofSubList(Collections.nCopies(9, custom), List.of("x", "y")).isPresent());
        assertEquals(8, comparisons.get());
    }

    @Test
    public void testSubarraySearchFinishesNearTheLastCandidate() {
        for (int extra = 5; extra <= 10; extra++) {
            final int[] source = new int[512 + extra];
            final int[] pattern = new int[514];
            pattern[512] = 1;
            assertFalse(Index.ofSubArray(source, 0, pattern, 1, 512).isPresent());
            assertFalse(Index.lastOfSubArray(source, Integer.MAX_VALUE, pattern, 1, 512).isPresent());
            source[source.length - 1] = 1;
            assertEquals(extra, Index.ofSubArray(source, 0, pattern, 1, 512).orElseThrow());

            // Backward candidates inspect the same prefix left-to-right, so shift the lone 1
            // to the end of the first candidate.
            source[source.length - 1] = 0;
            source[511] = 1;
            assertEquals(0, Index.lastOfSubArray(source, Integer.MAX_VALUE, pattern, 1, 512).orElseThrow());
        }
    }

    // allOf

    @Test
    public void testAllOf_LargeArray() {
        final int[] arr = new int[1000];
        Arrays.fill(arr, 42);
        arr[0] = 1;
        arr[500] = 1;
        arr[999] = 1;
        final BitSet result = Index.allOf(arr, 1);
        assertTrue(result.get(0));
        assertTrue(result.get(500));
        assertTrue(result.get(999));
        assertEquals(3, result.cardinality());
    }

    @Test
    public void testAllOf_MixedNullElements() {
        final Object[] arr = new Object[100];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = (i % 3 == 0) ? null : "value" + (i % 5);
        }
        assertEquals(34, Index.allOf(arr, (Object) null).cardinality());
        assertEquals(13, Index.allOf(arr, "value0").cardinality());
    }

    @Test
    public void testAllOf_NullPredicate() {
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(new String[] { "a" }, (Predicate<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(new String[] { "a" }, (Predicate<String>) null, 0));
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(Arrays.asList("a"), (Predicate<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(Arrays.asList("a"), (Predicate<String>) null, 0));
    }

    @Test
    @Tag("slow-test")
    public void testOf_IteratorPastIntegerMaxValue() {
        assertThrows(ArithmeticException.class, () -> Index.of(reviewFixes20260906TargetAfter(Integer.MAX_VALUE + 1L), "target"));
        assertEquals(OptionalInt.of(3), Index.of(reviewFixes20260906TargetAfter(3L), "target"));
        assertFalse(Index.of(Arrays.asList("a", "b").iterator(), "target").isPresent());
    }

    // last

    @Test
    public void testLast_CollectionCopiesWithoutDescendingIterator() {
        final ReviewFixes20260906CountingCollection<String> forLast = new ReviewFixes20260906CountingCollection<>(Arrays.asList("a", "b", "c"));
        assertEquals(OptionalInt.of(1), Index.last(forLast, "b"));
        // CommonUtil.lastIndexOf scans forward in O(1) extra memory when no descendingIterator() is available, without copying via toArray().
        assertEquals(0, forLast.toArrayCalls);

        final ReviewFixes20260906CountingCollection<String> forOf = new ReviewFixes20260906CountingCollection<>(Arrays.asList("a", "b", "c"));
        assertEquals(OptionalInt.of(1), Index.of(forOf, "b"));
        assertEquals(0, forOf.toArrayCalls);

        final ReviewFixes20260906CountingCollection<String> forAllOf = new ReviewFixes20260906CountingCollection<>(Arrays.asList("a", "b", "c"));
        assertEquals(1, Index.allOf(forAllOf, "b").cardinality());
        assertEquals(0, forAllOf.toArrayCalls);

        final ReviewFixes20260906DescendingCollection<String> descending = new ReviewFixes20260906DescendingCollection<>(Arrays.asList("a", "b", "c"));
        assertEquals(OptionalInt.of(1), Index.last(descending, "b"));
        assertEquals(0, descending.toArrayCalls);
        assertEquals(1, descending.descendingIteratorCalls);

        assertEquals(OptionalInt.of(1), Index.last(new ArrayList<>(Arrays.asList("a", "b", "c")), "b"));
    }

    @Test
    public void testLast_EmptySubstring() {
        assertEquals(OptionalInt.of(3), Index.last("abc", ""));
        assertEquals(OptionalInt.of(3), Index.last("abc", "", 10));
        assertEquals(OptionalInt.of(2), Index.last("abc", "", 2));
        assertFalse(Index.last("abc", "", -1).isPresent());
        assertEquals(OptionalInt.of(3), Index.lastOfIgnoreCase("abc", ""));
        assertEquals(OptionalInt.of(3), Index.lastOfIgnoreCase("abc", "", 10));
        assertEquals(OptionalInt.of(0), Index.last("", ""));
        assertEquals("abc".lastIndexOf(""), Index.last("abc", "").orElse(-1));

        assertEquals(OptionalInt.of(2), Index.last("abc", 'c', 10));
        assertEquals(OptionalInt.of(0), Index.last(new String[] { "a" }, "a", 10));

        assertEquals(OptionalInt.of(0), Index.of("abc", ""));
        assertEquals(OptionalInt.of(3), Index.of("abc", "", 10));
        assertEquals(OptionalInt.of(0), Index.ofIgnoreCase("", ""));
        assertEquals(OptionalInt.of(3), Index.ofIgnoreCase("abc", "", 10));
    }

    @Test
    public void testLast_NegativeStartIndexFromBack_ElementSearches() {
        final int[] ints = { 1, 2, 3, 2, 1 };
        assertFalse(Index.last(ints, 2, -1).isPresent());
        assertFalse(Index.last(ints, 2, -5).isPresent());
        assertFalse(Index.last(new boolean[] { true }, true, -1).isPresent());
        assertFalse(Index.last(new char[] { 'a' }, 'a', -1).isPresent());
        assertFalse(Index.last(new byte[] { 1 }, (byte) 1, -1).isPresent());
        assertFalse(Index.last(new short[] { 1 }, (short) 1, -1).isPresent());
        assertFalse(Index.last(new long[] { 1L }, 1L, -1).isPresent());
        assertFalse(Index.last(new float[] { 1f }, 1f, -1).isPresent());
        assertFalse(Index.last(new double[] { 1d }, 1d, -1).isPresent());
        assertFalse(Index.last(new String[] { "a" }, "a", -1).isPresent());
        assertFalse(Index.last(Arrays.asList("a"), "a", -1).isPresent());
        assertFalse(Index.last("aaa", 'a', -1).isPresent());
        assertFalse(Index.last("aaa", "a", -1).isPresent());
    }

    @Test
    public void testLast_StartIndexFromBackBeyondEnd() {
        final int[] ints = { 1, 2, 3, 2, 1 };
        assertEquals(3, Index.last(ints, 2, 100).getAsInt());
        assertEquals(3, Index.last(ints, 2, ints.length - 1).getAsInt());
        assertEquals(3, Index.last(ints, 2).getAsInt());
    }

    @Test
    public void lastOfSubArray_emptyPatternMatchesAtLength() {
        final int[] src = { 1, 2, 3 };
        assertEquals(3, Index.lastOfSubArray(src, new int[0]).orElseThrow());
        assertEquals(3, Index.lastOfSubArray(src, 3, new int[0]).orElseThrow());
        assertEquals(1, Index.lastOfSubArray(src, 1, new int[0]).orElseThrow());
        assertTrue(Index.lastOfSubArray(src, -1, new int[0]).isEmpty());
    }

    @Test
    public void testLastOfSubArray_NegativeStartIndexFromBack() {
        final char[] source = { 'a', 'b', 'c' };
        assertFalse(Index.lastOfSubArray(source, -1, new char[] { 'a' }).isPresent());
        assertFalse(Index.lastOfSubArray(source, -1, new char[0]).isPresent());
        assertFalse(Index.lastOfSubList(Arrays.asList("a", "b"), -1, Arrays.asList("a")).isPresent());
        assertFalse(Index.lastOfSubList(Arrays.asList("a", "b"), -1, Collections.emptyList()).isPresent());
    }

    @Test
    public void testOf_EmptyAndNullInputs() {
        assertFalse(Index.of(new boolean[0], true).isPresent());
        assertFalse(Index.of(new char[0], 'a').isPresent());
        assertFalse(Index.of(new byte[0], (byte) 1).isPresent());
        assertFalse(Index.of(new short[0], (short) 1).isPresent());
        assertFalse(Index.of(new int[0], 1).isPresent());
        assertFalse(Index.of(new long[0], 1L).isPresent());
        assertFalse(Index.of(new float[0], 1.0f).isPresent());
        assertFalse(Index.of(new double[0], 1.0d).isPresent());
        assertFalse(Index.of(new Object[0], "x").isPresent());
        assertFalse(Index.of((int[]) null, 1).isPresent());
        assertFalse(Index.last(new int[0], 1).isPresent());
        assertFalse(Index.last((int[]) null, 1).isPresent());
        assertFalse(Index.last(new Object[0], "x").isPresent());
        assertEquals(0, Index.allOf(new int[0], 1).cardinality());
        assertEquals(0, Index.allOf((int[]) null, 1).cardinality());
        assertEquals(0, Index.allOf(new Object[0], "x").cardinality());

        final List<String> emptyList = new ArrayList<>();
        assertFalse(Index.of(emptyList, "a").isPresent());
        assertFalse(Index.last(emptyList, "a").isPresent());
        assertTrue(Index.allOf(emptyList, "a").isEmpty());
    }

    @Test
    public void testOf_FromIndex_OutOfRange() {
        final int[] array = { 1, 2, 3, 4, 5 };
        assertFalse(Index.of(array, 3, 100).isPresent());
        assertEquals(0, Index.allOf(array, 3, 100).cardinality());

        assertEquals(0, Index.of(array, 1, -10).orElse(-1));
        final BitSet bitSet = Index.allOf(array, 1, -10);
        assertEquals(1, bitSet.cardinality());
        assertTrue(bitSet.get(0));
    }

    @Test
    public void testOf_Infinity() {
        final double[] arr = { 1.0, Double.POSITIVE_INFINITY, 3.0, Double.NEGATIVE_INFINITY, 5.0 };
        assertEquals(OptionalInt.of(1), Index.of(arr, Double.POSITIVE_INFINITY));
        assertEquals(OptionalInt.of(3), Index.of(arr, Double.NEGATIVE_INFINITY));
    }

    @Test
    public void testOf_NaN() {
        final double[] arr = { 1.0, Double.NaN, 3.0, Double.NaN, 5.0 };
        assertEquals(OptionalInt.of(1), Index.of(arr, Double.NaN));
        assertEquals(OptionalInt.of(3), Index.last(arr, Double.NaN));

        final BitSet result = Index.allOf(arr, Double.NaN);
        assertTrue(result.get(1));
        assertTrue(result.get(3));
        assertFalse(result.get(0));
        assertFalse(result.get(2));
        assertFalse(result.get(4));
    }

    @Test
    public void testOf_NegativeFromIndexTreatedAsZero() {
        final int[] ints = { 1, 2, 3, 2, 1 };
        assertEquals(1, Index.of(ints, 2, -5).getAsInt());
        assertEquals("{1, 3}", Index.allOf(ints, 2, -5).toString());
        assertEquals(1, Index.of(Arrays.asList("a", "b", "c"), "b", -3).getAsInt());
        assertEquals("{1}", Index.allOf(Arrays.asList("a", "b", "c"), "b", -3).toString());
        assertEquals("{1}", Index.allOf(new LinkedList<>(Arrays.asList("a", "b", "c")), "b", -3).toString());
    }

    @Test
    public void testOf_ToleranceValidatedBeforeEarlyReturn() {
        assertThrows(IllegalArgumentException.class, () -> Index.of((float[]) null, 1f, 0, -1f));
        assertThrows(IllegalArgumentException.class, () -> Index.last(new float[0], 1f, -1, Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(new float[0], 1f, 0, -1f));
        assertThrows(IllegalArgumentException.class, () -> Index.of((double[]) null, 1d, 0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Index.last(new double[0], 1d, -1, -1d));
        assertThrows(IllegalArgumentException.class, () -> Index.allOf(new double[0], 1d, 0, Double.NaN));

        // the same fault must be reported the same way whether it surfaces through Index or through N
        assertEquals(assertThrows(IllegalArgumentException.class, () -> CommonUtil.indexOf((float[]) null, 1f, 0, -1f)).getMessage(),
                assertThrows(IllegalArgumentException.class, () -> Index.of((float[]) null, 1f, 0, -1f)).getMessage());
        assertEquals(assertThrows(IllegalArgumentException.class, () -> CommonUtil.lastIndexOf(new double[0], 1d, -1, -1d)).getMessage(),
                assertThrows(IllegalArgumentException.class, () -> Index.last(new double[0], 1d, -1, -1d)).getMessage());
        assertEquals(assertThrows(IllegalArgumentException.class, () -> CommonUtil.indexOf(new float[0], 1f, 0, -1f)).getMessage(),
                assertThrows(IllegalArgumentException.class, () -> Index.allOf(new float[0], 1f, 0, -1f)).getMessage());
        assertEquals(assertThrows(IllegalArgumentException.class, () -> CommonUtil.indexOf(new double[0], 1d, 0, Double.NaN)).getMessage(),
                assertThrows(IllegalArgumentException.class, () -> Index.allOf(new double[0], 1d, 0, Double.NaN)).getMessage());
    }

    // ofSubArray

    @Test
    public void testOfSubArray() {
        final int[] a = { 1, 2, 3, 1, 2, 2, 3, 1, 2, 2, 3 };
        int[] b = { 1, 2, 2, 3 };
        assertEquals(3, Index.ofSubArray(a, 0, b, 0, b.length).orElse(-1));
        assertEquals(7, Index.lastOfSubArray(a, 100, b, 0, b.length).orElse(-1));

        b = new int[] { 1, 2, 2, 2, 3 };
        assertEquals(-1, Index.ofSubArray(a, 0, b, 0, b.length).orElse(-1));
        assertEquals(4, Index.ofSubArray(a, 1, b, 2, 3).orElse(-1));
        assertEquals(-1, Index.ofSubList(CommonUtil.toList(a), 0, CommonUtil.toList(b), 0, b.length).orElse(-1));
        assertEquals(4, Index.ofSubList(CommonUtil.toList(a), 1, CommonUtil.toList(b), 2, 3).orElse(-1));

        assertEquals(-1, Index.lastOfSubArray(a, 0, b, 0, b.length).orElse(-1));
        assertEquals(8, Index.lastOfSubArray(a, a.length - 1, b, 2, 3).orElse(-1));
        assertEquals(8, Index.lastOfSubArray(a, a.length - 2, b, 2, 3).orElse(-1));
        assertEquals(8, Index.lastOfSubArray(a, a.length - 3, b, 2, 3).orElse(-1));
        assertEquals(4, Index.lastOfSubArray(a, a.length - 4, b, 2, 3).orElse(-1));
        assertEquals(8, Index.lastOfSubList(CommonUtil.toList(a), a.length - 1, CommonUtil.toList(b), 2, 3).orElse(-1));
        assertEquals(4, Index.lastOfSubList(CommonUtil.toList(a), a.length - 4, CommonUtil.toList(b), 2, 3).orElse(-1));

        assertEquals(8, Index.last(Strings.join(a, ""), Strings.join(b, 2, 5, ""), a.length - 1).orElse(-1));
        assertEquals(8, Index.last(Strings.join(a, ""), Strings.join(b, 2, 5, ""), a.length - 2).orElse(-1));
        assertEquals(4, Index.last(Strings.join(a, ""), Strings.join(b, 2, 5, ""), a.length - 4).orElse(-1));
    }

    @Test
    public void testOfSubArray_EmptyPatternMatchesAtLength() {
        final char[] chars = { 'a', 'b', 'c' };
        final String string = "abc";

        assertEquals(string.lastIndexOf(""), Index.lastOfSubArray(chars, new char[0]).getAsInt());
        assertEquals(string.lastIndexOf("", 0), Index.lastOfSubArray(chars, 0, new char[0]).getAsInt());
        assertEquals(string.lastIndexOf("", 9), Index.lastOfSubArray(chars, 9, new char[0]).getAsInt());
        assertEquals(string.indexOf(""), Index.ofSubArray(chars, new char[0]).getAsInt());
        assertEquals(string.indexOf("", 1), Index.ofSubArray(chars, 1, new char[0]).getAsInt());
        assertEquals(string.indexOf("", 9), Index.ofSubArray(chars, 9, new char[0]).getAsInt());
        assertEquals(string.indexOf("", -1), Index.ofSubArray(chars, -1, new char[0]).getAsInt());

        final List<String> list = Arrays.asList("a", "b", "c");
        assertEquals(3, Index.lastOfSubList(list, Collections.emptyList()).getAsInt());
        assertEquals(0, Index.ofSubList(list, Collections.emptyList()).getAsInt());
    }

    @Test
    public void ofSubArray_emptyPatternMatchesAtZero() {
        assertEquals(0, Index.ofSubArray(new int[] { 1, 2 }, new int[0]).orElseThrow());
        assertEquals(0, Index.ofSubArray(new int[0], new int[0]).orElseThrow());
        assertEquals(0, Index.ofSubList(List.of("a"), List.of()).orElseThrow());
    }

    @Test
    public void testOfSubArray_EmptyTarget_FromIndexClamping() {
        final int[] source = { 1, 2, 3 };
        final int[] sub = { 9 };

        assertEquals(OptionalInt.of(0), Index.ofSubArray(new int[0], new int[0]));
        assertEquals(OptionalInt.of(0), Index.lastOfSubArray(new int[0], new int[0]));
        assertEquals(OptionalInt.of(0), Index.ofSubList(Collections.emptyList(), Collections.emptyList()));
        assertEquals(OptionalInt.of(0), Index.lastOfSubList(Collections.emptyList(), Collections.emptyList()));
        assertEquals(OptionalInt.of(0), Index.of("", ""));
        assertEquals(OptionalInt.of(0), Index.last("", ""));
        assertEquals(OptionalInt.of(3), Index.of("abc", "", Integer.MAX_VALUE));
        assertEquals(OptionalInt.of(3), Index.last("abc", "", Integer.MAX_VALUE));
        assertEquals(OptionalInt.of(2), Index.last(source, 3, Integer.MAX_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> Index.ofSubArray((int[]) null, 0, sub, 1, 1));

        assertEquals(OptionalInt.of(3), Index.ofSubArray(source, 5, sub, 0, 0));
        assertEquals(OptionalInt.of(3), Index.ofSubArray(source, 3, sub, 0, 0));
        assertEquals(OptionalInt.of(2), Index.ofSubArray(source, 2, sub, 0, 0));
        assertEquals(OptionalInt.of(0), Index.ofSubArray(source, -1, sub, 0, 0));
        assertEquals(OptionalInt.of(0), Index.ofSubArray(source, new int[0]));
        assertFalse(Index.ofSubArray(source, 3, sub, 0, 1).isPresent());
        assertFalse(Index.ofSubArray(source, 5, sub, 0, 1).isPresent());
        assertFalse(Index.ofSubArray((int[]) null, 5, new int[0], 0, 0).isPresent());

        assertEquals(OptionalInt.of(3), Index.lastOfSubArray(source, 5, sub, 0, 0));
        assertEquals(OptionalInt.of(2), Index.lastOfSubArray(source, 2, sub, 0, 0));
        assertEquals(OptionalInt.of(0), Index.lastOfSubArray(source, 0, sub, 0, 0));
        assertFalse(Index.lastOfSubArray(source, -1, sub, 0, 0).isPresent());
        assertEquals(OptionalInt.of(3), Index.lastOfSubArray(source, new int[0]));

        final List<Integer> sourceList = Arrays.asList(1, 2, 3);
        final List<Integer> subList = Arrays.asList(9);
        assertEquals(OptionalInt.of(3), Index.ofSubList(sourceList, 5, subList, 0, 0));
        assertEquals(OptionalInt.of(0), Index.ofSubList(sourceList, -1, subList, 0, 0));
        assertFalse(Index.ofSubList(sourceList, 3, subList, 0, 1).isPresent());
        assertEquals(OptionalInt.of(3), Index.lastOfSubList(sourceList, 5, subList, 0, 0));
        assertFalse(Index.lastOfSubList(sourceList, -1, subList, 0, 0).isPresent());
    }

    @Test
    public void testOfSubArray_MatchesJdkOverRandomInputs() {
        final java.util.Random rnd = new java.util.Random(20260831L);

        for (int it = 0; it < 5000; it++) {
            final int n = rnd.nextInt(8);
            final int m = rnd.nextInt(4);
            final char[] source = new char[n];
            final char[] pattern = new char[m];

            for (int j = 0; j < n; j++) {
                source[j] = (char) ('a' + rnd.nextInt(3));
            }
            for (int j = 0; j < m; j++) {
                pattern[j] = (char) ('a' + rnd.nextInt(3));
            }

            final int from = rnd.nextInt(10) - 2;
            final String s = new String(source);
            final String t = new String(pattern);

            assertEquals(s.indexOf(t, from), Index.ofSubArray(source, from, pattern).orElse(-1), () -> s + " / " + t + " @" + from);
            assertEquals(s.lastIndexOf(t, from), Index.lastOfSubArray(source, from, pattern).orElse(-1), () -> s + " / " + t + " @" + from);
        }
    }

    // ofSubList

    @Test
    public void testOfSubList_AgreesAcrossRandomAccessAndSequential() {
        final java.util.Random rnd = new java.util.Random(20260831L);

        for (int it = 0; it < 5000; it++) {
            final List<Integer> source = new ArrayList<>();
            final List<Integer> pattern = new ArrayList<>();

            for (int j = 0, n = rnd.nextInt(7); j < n; j++) {
                source.add(rnd.nextInt(3));
            }
            for (int j = 0, m = rnd.nextInt(4); j < m; j++) {
                pattern.add(rnd.nextInt(3));
            }

            final int from = rnd.nextInt(9) - 2;

            assertEquals(Index.ofSubList(source, from, pattern), Index.ofSubList(new LinkedList<>(source), from, new LinkedList<>(pattern)),
                    () -> source + " / " + pattern + " @" + from);
            assertEquals(Index.lastOfSubList(source, from, pattern), Index.lastOfSubList(new LinkedList<>(source), from, new LinkedList<>(pattern)),
                    () -> source + " / " + pattern + " @" + from);
            assertEquals(Collections.indexOfSubList(source, pattern), Index.ofSubList(source, pattern).orElse(-1));
            assertEquals(Collections.lastIndexOfSubList(source, pattern), Index.lastOfSubList(source, pattern).orElse(-1));
        }
    }

    // G046-01: RandomAccess source + sequential pattern (and the reverse) must agree with the all-RandomAccess path.
    @Test
    public void testOfSubList_mixedRandomAccessAgreesWithRandomAccess() {
        final java.util.Random rnd = new java.util.Random(20260926L);

        for (int it = 0; it < 20000; it++) {
            final List<Integer> source = new ArrayList<>();
            final List<Integer> pattern = new ArrayList<>();

            for (int j = 0, n = rnd.nextInt(8); j < n; j++) {
                source.add(rnd.nextInt(4) == 0 ? null : rnd.nextInt(3));
            }
            for (int j = 0, m = rnd.nextInt(5); j < m; j++) {
                pattern.add(rnd.nextInt(4) == 0 ? null : rnd.nextInt(3));
            }

            final int from = rnd.nextInt(12) - 3;
            final int startIndexOfSubList = pattern.isEmpty() ? 0 : rnd.nextInt(pattern.size() + 1);
            final int sizeToMatch = rnd.nextInt(pattern.size() - startIndexOfSubList + 1);
            final List<Integer> llSource = new LinkedList<>(source);
            final List<Integer> llPattern = new LinkedList<>(pattern);
            final java.util.function.Supplier<String> msg = () -> source + " / " + pattern + " @" + from + " [" + startIndexOfSubList + ", +" + sizeToMatch
                    + "]";

            final OptionalInt expectedFirst = Index.ofSubList(source, from, pattern, startIndexOfSubList, sizeToMatch);
            assertEquals(expectedFirst, Index.ofSubList(source, from, llPattern, startIndexOfSubList, sizeToMatch), msg);
            assertEquals(expectedFirst, Index.ofSubList(llSource, from, pattern, startIndexOfSubList, sizeToMatch), msg);
            assertEquals(expectedFirst, Index.ofSubList(llSource, from, llPattern, startIndexOfSubList, sizeToMatch), msg);

            final OptionalInt expectedLast = Index.lastOfSubList(source, from, pattern, startIndexOfSubList, sizeToMatch);
            assertEquals(expectedLast, Index.lastOfSubList(source, from, llPattern, startIndexOfSubList, sizeToMatch), msg);
            assertEquals(expectedLast, Index.lastOfSubList(llSource, from, pattern, startIndexOfSubList, sizeToMatch), msg);
            assertEquals(expectedLast, Index.lastOfSubList(llSource, from, llPattern, startIndexOfSubList, sizeToMatch), msg);

            assertEquals(Index.ofSubList(source, from, pattern), Index.ofSubList(source, from, llPattern), msg);
            assertEquals(Index.lastOfSubList(source, from, pattern), Index.lastOfSubList(source, from, llPattern), msg);
            assertEquals(Collections.indexOfSubList(source, pattern), Index.ofSubList(source, llPattern).orElse(-1), msg);
            assertEquals(Collections.lastIndexOfSubList(source, pattern), Index.lastOfSubList(source, llPattern).orElse(-1), msg);
        }
    }

    // G046-01: the sequence of element equals(...) calls (receiver and argument) is the same for every list kind.
    @Test
    public void testOfSubList_mixedRandomAccessSameEqualsCallSequence() {
        final List<String> calls = new ArrayList<>();

        final class Element {
            final String name;

            Element(final String name) {
                this.name = name;
            }

            @Override
            public boolean equals(final Object obj) {
                calls.add(name + "=" + (obj instanceof Element e ? e.name : String.valueOf(obj)));
                return obj instanceof Element e && name.charAt(0) == e.name.charAt(0);
            }

            @Override
            public int hashCode() {
                return name.charAt(0);
            }
        }

        final List<Element> source = new ArrayList<>();
        for (final String name : new String[] { "a0", "b1", "a2", "b3", "c4", "a5", "b6", "c7" }) {
            source.add(new Element(name));
        }
        final List<Element> pattern = Arrays.asList(new Element("a_"), new Element("b_"), new Element("c_"));
        final List<Element> llPattern = new LinkedList<>(pattern);

        for (int from = -1; from <= 9; from++) {
            calls.clear();
            final OptionalInt first = Index.ofSubList(source, from, pattern, 0, 3);
            final List<String> firstCalls = new ArrayList<>(calls);
            calls.clear();
            assertEquals(first, Index.ofSubList(source, from, llPattern, 0, 3));
            assertEquals(firstCalls, calls);

            calls.clear();
            final OptionalInt last = Index.lastOfSubList(source, from, pattern, 1, 2);
            final List<String> lastCalls = new ArrayList<>(calls);
            calls.clear();
            assertEquals(last, Index.lastOfSubList(source, from, llPattern, 1, 2));
            assertEquals(lastCalls, calls);
        }

        assertEquals(OptionalInt.of(2), Index.ofSubList(source, 0, llPattern, 0, 3));
        assertEquals(OptionalInt.of(5), Index.ofSubList(source, 3, llPattern, 0, 3));
        assertEquals(OptionalInt.of(5), Index.lastOfSubList(source, 8, llPattern, 0, 3));
        assertEquals(OptionalInt.of(6), Index.lastOfSubList(source, 8, llPattern, 1, 2));
    }

    // G046-01: argument validation of the pattern slice is unchanged when the pattern is sequential.
    @Test
    public void testOfSubList_mixedRandomAccessValidation() {
        final List<Integer> source = new ArrayList<>(Arrays.asList(1, 2, 3, 1, 2));
        final List<Integer> llPattern = new LinkedList<>(Arrays.asList(1, 2));

        assertThrows(IndexOutOfBoundsException.class, () -> Index.ofSubList(source, 0, llPattern, 1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> Index.lastOfSubList(source, 5, llPattern, 1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> Index.ofSubList(source, 0, llPattern, -1, 1));
        assertEquals(OptionalInt.of(3), Index.ofSubList(source, 1, llPattern, 0, 2));
        assertEquals(OptionalInt.of(3), Index.lastOfSubList(source, 10, llPattern, 0, 2));
        assertEquals(OptionalInt.of(0), Index.lastOfSubList(source, 2, llPattern, 0, 2));
        assertEquals(OptionalInt.of(4), Index.ofSubList(source, 2, llPattern, 1, 1));
        assertFalse(Index.ofSubList(source, 4, llPattern, 0, 2).isPresent());
        assertFalse(Index.lastOfSubList(source, -1, llPattern, 0, 2).isPresent());
        assertFalse(Index.ofSubList(source, 0, (List<Integer>) null, 0, 0).isPresent());
    }

    @Test
    public void testOfSubList_NonRandomAccess() {
        final List<String> raSource = Arrays.asList("a", "b", "c", "b", "c", "d");
        final List<String> raSub = Arrays.asList("b", "c");
        final List<String> llSource = new LinkedList<>(raSource);
        final List<String> llSub = new LinkedList<>(raSub);

        assertEquals(OptionalInt.of(1), Index.ofSubList(llSource, llSub));
        assertEquals(OptionalInt.of(3), Index.ofSubList(llSource, 2, llSub));
        assertEquals(OptionalInt.of(3), Index.ofSubList(llSource, 2, llSub, 0, 2));
        assertFalse(Index.ofSubList(llSource, 4, llSub, 0, 2).isPresent());

        assertEquals(OptionalInt.of(3), Index.lastOfSubList(llSource, llSub));
        assertEquals(OptionalInt.of(1), Index.lastOfSubList(llSource, 2, llSub));
        assertEquals(OptionalInt.of(1), Index.lastOfSubList(llSource, 2, llSub, 0, 2));
        assertEquals(OptionalInt.of(3), Index.lastOfSubList(llSource, 10, llSub, 0, 2));
        assertFalse(Index.lastOfSubList(llSource, 0, llSub, 0, 2).isPresent());

        assertEquals(Index.ofSubList(raSource, 2, raSub), Index.ofSubList(llSource, 2, llSub));
        assertEquals(Index.lastOfSubList(raSource, 2, raSub), Index.lastOfSubList(llSource, 2, llSub));
    }

    // ---- perf review 2026-09-26 G046 end ----

    @Test
    public void testAllOf_SequentialCollectionAvoidsSizeAndFindsElementsBeyondReportedSize() {
        final AtomicInteger sizeCalls = new AtomicInteger();
        final List<String> backing = Arrays.asList("a", "b", "c", "b", "d");
        final Collection<String> sequential = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return backing.isEmpty();
            }

            @Override
            public Iterator<String> iterator() {
                return backing.iterator();
            }

            @Override
            public int size() {
                sizeCalls.incrementAndGet();
                return 1; // Deliberately stale/under-reported size
            }
        };

        final BitSet expectedAll = new BitSet();
        expectedAll.set(1);
        expectedAll.set(3);

        final BitSet expectedFrom2 = new BitSet();
        expectedFrom2.set(3);

        assertEquals(expectedAll, Index.allOf(sequential, "b"));
        assertEquals(expectedFrom2, Index.allOf(sequential, "b", 2));
        assertEquals(new BitSet(), Index.allOf(sequential, "missing"));
        assertEquals(new BitSet(), Index.allOf(sequential, "b", 10));

        assertEquals(expectedAll, Index.allOf(sequential, "b"::equals));
        assertEquals(expectedFrom2, Index.allOf(sequential, "b"::equals, 2));
        assertEquals(new BitSet(), Index.allOf(sequential, "missing"::equals));
        assertEquals(new BitSet(), Index.allOf(sequential, "b"::equals, 10));

        assertEquals(0, sizeCalls.get());
    }

    @Test
    public void testAllOf_RandomAccessListSaturatedAtIntegerMaxValueUsesIteratorFallback() {
        final List<String> backing = Arrays.asList("a", "target", "b");
        class SaturatedRandomAccessList extends AbstractList<String> implements RandomAccess {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public String get(final int index) {
                throw new AssertionError("Indexed loop should not be used when size() == Integer.MAX_VALUE");
            }

            @Override
            public Iterator<String> iterator() {
                return backing.iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        }

        final List<String> saturated = new SaturatedRandomAccessList();
        final BitSet expected = new BitSet();
        expected.set(1);

        assertEquals(expected, Index.allOf(saturated, "target"));
        assertEquals(expected, Index.allOf(saturated, "target", 1));
        assertEquals(new BitSet(), Index.allOf(saturated, "target", 2));
        assertEquals(expected, Index.allOf(saturated, "target"::equals));
        assertEquals(expected, Index.allOf(saturated, "target"::equals, 1));
        assertEquals(new BitSet(), Index.allOf(saturated, "target"::equals, 2));
    }

    @Test
    @Tag("slow-test")
    public void testAllOf_CollectionPastIntegerMaxValue() {
        final Collection<Object> huge = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Object> iterator() {
                return reviewFixes20260906TargetAfter(Integer.MAX_VALUE + 1L);
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertThrows(ArithmeticException.class, () -> Index.allOf(huge, "target"));
        assertThrows(ArithmeticException.class, () -> Index.allOf(huge, "target", Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> Index.allOf(huge, "target"::equals));
        assertThrows(ArithmeticException.class, () -> Index.allOf(huge, "target"::equals, Integer.MAX_VALUE));
    }

    @Test
    public void testAllOf_PrimitiveArraysMultiWordBitSetAndMutateEmpty() {
        final int len = 200;
        final int[] matchPositions = { 0, 63, 64, 127, 128, 199 };

        final boolean[] booleans = new boolean[len];
        final byte[] bytes = new byte[len];
        final char[] chars = new char[len];
        final short[] shorts = new short[len];
        final int[] ints = new int[len];
        final long[] longs = new long[len];
        final float[] floats = new float[len];
        final double[] doubles = new double[len];

        for (final int pos : matchPositions) {
            booleans[pos] = true;
            bytes[pos] = 7;
            chars[pos] = 'Z';
            shorts[pos] = 77;
            ints[pos] = 777;
            longs[pos] = 7777L;
            floats[pos] = 10.05f;
            doubles[pos] = 10.05d;
        }

        final BitSet expectedAll = new BitSet();
        for (final int pos : matchPositions) {
            expectedAll.set(pos);
        }

        assertEquals(expectedAll, Index.allOf(booleans, true, -5));
        assertEquals(expectedAll, Index.allOf(bytes, (byte) 7, 0));
        assertEquals(expectedAll, Index.allOf(chars, 'Z', 0));
        assertEquals(expectedAll, Index.allOf(shorts, (short) 77, 0));
        assertEquals(expectedAll, Index.allOf(ints, 777, 0));
        assertEquals(expectedAll, Index.allOf(longs, 7777L, 0));
        assertEquals(expectedAll, Index.allOf(floats, 10.05f, 0));
        assertEquals(expectedAll, Index.allOf(floats, 10.0f, 0, 0.1f));
        assertEquals(expectedAll, Index.allOf(doubles, 10.05d, 0));
        assertEquals(expectedAll, Index.allOf(doubles, 10.0d, 0, 0.1d));

        final BitSet expectedFrom64 = new BitSet();
        expectedFrom64.set(64);
        expectedFrom64.set(127);
        expectedFrom64.set(128);
        expectedFrom64.set(199);

        assertEquals(expectedFrom64, Index.allOf(booleans, true, 64));
        assertEquals(expectedFrom64, Index.allOf(bytes, (byte) 7, 64));
        assertEquals(expectedFrom64, Index.allOf(chars, 'Z', 64));
        assertEquals(expectedFrom64, Index.allOf(shorts, (short) 77, 64));
        assertEquals(expectedFrom64, Index.allOf(ints, 777, 64));
        assertEquals(expectedFrom64, Index.allOf(longs, 7777L, 64));
        assertEquals(expectedFrom64, Index.allOf(floats, 10.05f, 64));
        assertEquals(expectedFrom64, Index.allOf(floats, 10.0f, 64, 0.1f));
        assertEquals(expectedFrom64, Index.allOf(doubles, 10.05d, 64));
        assertEquals(expectedFrom64, Index.allOf(doubles, 10.0d, 64, 0.1d));

        final BitSet empty1 = Index.allOf(ints, -1, 0);
        final BitSet empty2 = Index.allOf(ints, 777, len);
        assertNotSame(empty1, empty2);
        empty1.set(130);
        assertTrue(empty1.get(130));
        assertTrue(empty2.isEmpty());
    }

    @Test
    public void testOfSubListAndLastOfSubList_AllFourRandomAccessMatrixEqualsSequence() {
        final List<String> calls = new ArrayList<>();
        final class TraceElem {
            private final String id;

            TraceElem(final String id) {
                this.id = id;
            }

            @Override
            public boolean equals(final Object obj) {
                calls.add(id + "=" + (obj instanceof TraceElem other ? other.id : String.valueOf(obj)));
                return obj instanceof TraceElem other && id.charAt(0) == other.id.charAt(0);
            }

            @Override
            public int hashCode() {
                return id.charAt(0);
            }
        }

        final TraceElem[] srcArr = { new TraceElem("a0"), new TraceElem("b1"), new TraceElem("a2"), new TraceElem("b3"), new TraceElem("c4"),
                new TraceElem("a5"), new TraceElem("b6"), new TraceElem("c7") };
        final TraceElem[] patArr = { new TraceElem("x_"), new TraceElem("a_"), new TraceElem("b_"), new TraceElem("c_") };

        final List<List<TraceElem>> sources = Arrays.asList(new ArrayList<>(Arrays.asList(srcArr)), new LinkedList<>(Arrays.asList(srcArr)));
        final List<List<TraceElem>> patterns = Arrays.asList(new ArrayList<>(Arrays.asList(patArr)), new LinkedList<>(Arrays.asList(patArr)));

        for (final int[] slice : new int[][] { { 1, 3 }, { 1, 2 }, { 2, 1 }, { 0, 4 } }) {
            final int start = slice[0];
            final int size = slice[1];

            for (int from = -1; from <= srcArr.length + 1; from++) {
                calls.clear();
                final OptionalInt expectedFwd = Index.ofSubArray(srcArr, from, patArr, start, size);
                final List<String> expectedFwdCalls = new ArrayList<>(calls);

                calls.clear();
                final OptionalInt expectedBwd = Index.lastOfSubArray(srcArr, from, patArr, start, size);
                final List<String> expectedBwdCalls = new ArrayList<>(calls);

                for (final List<TraceElem> src : sources) {
                    for (final List<TraceElem> pat : patterns) {
                        calls.clear();
                        assertEquals(expectedFwd, Index.ofSubList(src, from, pat, start, size));
                        assertEquals(expectedFwdCalls, calls);

                        calls.clear();
                        assertEquals(expectedBwd, Index.lastOfSubList(src, from, pat, start, size));
                        assertEquals(expectedBwdCalls, calls);
                    }
                }
            }
        }
    }

    @Test
    public void testTolerance_PositiveInfinityMatchesOppositeInfinitiesAndRejectsNaN() {
        final float[] fArr = { Float.NaN, Float.NEGATIVE_INFINITY, -10.0f, Float.POSITIVE_INFINITY };
        assertEquals(OptionalInt.of(1), Index.of(fArr, Float.POSITIVE_INFINITY, 0, Float.POSITIVE_INFINITY));
        assertEquals(OptionalInt.of(3), Index.last(fArr, Float.NEGATIVE_INFINITY, 3, Float.POSITIVE_INFINITY));
        final BitSet expectedFloat = new BitSet();
        expectedFloat.set(1);
        expectedFloat.set(2);
        expectedFloat.set(3);
        assertEquals(expectedFloat, Index.allOf(fArr, Float.POSITIVE_INFINITY, 0, Float.POSITIVE_INFINITY));

        final BitSet expectedFloatNaN = new BitSet();
        expectedFloatNaN.set(0);
        assertEquals(expectedFloatNaN, Index.allOf(fArr, Float.NaN, 0, Float.POSITIVE_INFINITY));

        final double[] dArr = { Double.NaN, Double.NEGATIVE_INFINITY, -10.0d, Double.POSITIVE_INFINITY };
        assertEquals(OptionalInt.of(1), Index.of(dArr, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY));
        assertEquals(OptionalInt.of(3), Index.last(dArr, Double.NEGATIVE_INFINITY, 3, Double.POSITIVE_INFINITY));
        final BitSet expectedDouble = new BitSet();
        expectedDouble.set(1);
        expectedDouble.set(2);
        expectedDouble.set(3);
        assertEquals(expectedDouble, Index.allOf(dArr, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY));

        final BitSet expectedDoubleNaN = new BitSet();
        expectedDoubleNaN.set(0);
        assertEquals(expectedDoubleNaN, Index.allOf(dArr, Double.NaN, 0, Double.POSITIVE_INFINITY));
    }

    @Test
    public void testOfSubList_SingleElementFastPathAvoidsToArrayOnSequentialList() {
        final class NoCopySequentialList<E> extends java.util.AbstractSequentialList<E> {
            private final List<E> backing;
            int toArrayCalls;

            NoCopySequentialList(final List<E> backing) {
                this.backing = backing;
            }

            @Override
            public java.util.ListIterator<E> listIterator(final int index) {
                return backing.listIterator(index);
            }

            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public Object[] toArray() {
                toArrayCalls++;
                return super.toArray();
            }

            @Override
            public <T> T[] toArray(final T[] a) {
                toArrayCalls++;
                return super.toArray(a);
            }
        }

        final NoCopySequentialList<String> src = new NoCopySequentialList<>(Arrays.asList("a", "b", "c", "b", "d"));
        final NoCopySequentialList<String> singleNeedle = new NoCopySequentialList<>(Arrays.asList("b"));

        assertEquals(OptionalInt.of(1), Index.ofSubList(src, singleNeedle));
        assertEquals(OptionalInt.of(1), Index.ofSubList(src, 0, singleNeedle));
        assertEquals(OptionalInt.of(3), Index.ofSubList(src, 2, singleNeedle));
        assertEquals(OptionalInt.empty(), Index.ofSubList(src, 4, singleNeedle));
        assertEquals(0, src.toArrayCalls);
        assertEquals(0, singleNeedle.toArrayCalls);

        assertEquals(OptionalInt.of(3), Index.lastOfSubList(src, singleNeedle));
        assertEquals(OptionalInt.of(1), Index.lastOfSubList(src, 2, singleNeedle));
        assertEquals(OptionalInt.empty(), Index.lastOfSubList(src, 0, singleNeedle));
        assertEquals(0, src.toArrayCalls);
        assertEquals(0, singleNeedle.toArrayCalls);
    }

    @Test
    @Tag("slow-test")
    public void testOfAndLastPastIntegerMaxValueOccurrencesOverflowProtection() {
        // Scans more than 2^31 occurrences (~30 s), so it stays out of the default unit run.
        final Multiset<String> ms = new Multiset<>(java.util.LinkedHashMap.class);
        ms.add("a", Integer.MAX_VALUE);
        ms.add("c", 1);
        ms.add("b", 1);

        assertEquals(OptionalInt.of(0), Index.of(ms, "a"));
        assertThrows(ArithmeticException.class, () -> Index.of(ms, "b"));
        assertThrows(ArithmeticException.class, () -> Index.last(ms, "b"));
        assertEquals(OptionalInt.of(5), Index.last(ms, "a", 5));
        assertEquals(OptionalInt.empty(), Index.last(ms, "b", 5));
    }

    @Test
    public void testOfAndLastCollectionSaturatedSizeOverflowProtection() {
        // Saturated Collection whose size() caps at Integer.MAX_VALUE must not shift indices in last(...)
        final java.util.Collection<String> saturatedColl = new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<String> iterator() {
                return Arrays.asList("x", "y", "z").iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        assertEquals(OptionalInt.of(1), Index.last(saturatedColl, "y", 2));
        assertEquals(OptionalInt.of(1), Index.last(saturatedColl, "y"));
    }
}
