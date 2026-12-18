package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;

import org.junit.jupiter.api.Test;

public class CommonUtilIndicesTest extends CommonUtilTestSupport {

    @Test
    public void testExtremeIndicesExpandOnlyWinningMultisetRuns() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("middle", Integer.MAX_VALUE);
        values.add("a");
        final int[] comparisons = { 0 };
        final Comparator<String> byName = (left, right) -> {
            // 2 calls for (middle:MAX, a:1) x 2 + 3 calls (including self-check on repeated winner "a") x 2 = 10.
            if (++comparisons[0] > 10) {
                throw new AssertionError("Repeated comparisons expanded the first run");
            }
            return left.compareTo(right);
        };

        assertArrayEquals(new int[] { Integer.MAX_VALUE }, CommonUtil.indicesOfMin(values, byName));
        assertArrayEquals(new int[] { Integer.MAX_VALUE }, CommonUtil.indicesOfMax(values, byName.reversed()));
        values.add("a");
        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMin(values, byName));
        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMax(values, byName.reversed()));
    }

    @Test
    public void testTiedMultisetRunsPreserveTheirOwnPositionsAndValues() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("middle", 3);
        values.add("a", 2);
        values.add("z", 2);
        values.add("A", 3);
        final Comparator<String> order = String.CASE_INSENSITIVE_ORDER;
        assertArrayEquals(new int[] { 3, 4, 7, 8, 9 }, CommonUtil.indicesOfMin(values, order));
        assertArrayEquals(new int[] { 5, 6 }, CommonUtil.indicesOfMax(values, order));
        assertEquals(List.of("a", "a", "A", "A", "A"), N.minAll(values, order));
        assertEquals(List.of("z", "z"), N.maxAll(values, order));

        final Multiset<String> nulls = new Multiset<>();
        nulls.add(null, 2);
        assertThrows(NullPointerException.class, () -> CommonUtil.indicesOfMax(nulls, Comparator.naturalOrder()));
        assertArrayEquals(new int[] { 0, 1 }, CommonUtil.indicesOfMin(nulls));
    }

    @Test
    public void testMultisetRejectsUnrepresentableResultArraysBeforeExpansion() {
        final Multiset<String> values = new Multiset<>();
        values.add("only", Integer.MAX_VALUE);

        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMin(values));
        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfMax(values));
        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfAll(values, "only"));
        assertThrows(ArithmeticException.class, () -> N.minAll(values));
        assertThrows(ArithmeticException.class, () -> N.maxAll(values));
    }

    @Test
    public void testMultisetIndicesAtIntegerLimit() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", Integer.MAX_VALUE);
        values.add("b", 1);

        assertArrayEquals(new int[] { Integer.MAX_VALUE }, CommonUtil.indicesOfAll(values, "b"));
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 1 }, CommonUtil.indicesOfAll(values, "a", Integer.MAX_VALUE - 1));
        values.add("b");
        assertThrows(ArithmeticException.class, () -> CommonUtil.indicesOfAll(values, "b"));
        assertArrayEquals(new int[0], CommonUtil.indicesOfAll(values, "c"));

        // The predicate may be stateful. Only the skipped prefix may be processed by count.
        final List<String> tested = new ArrayList<>();
        assertArrayEquals(new int[] { Integer.MAX_VALUE }, CommonUtil.indicesOfAll(values, s -> {
            tested.add(s);
            return tested.size() == 1;
        }, Integer.MAX_VALUE));
        assertEquals(List.of("b", "b"), tested);
    }

    @Test
    public void mixedMatchLengthsAndLateWinnersRetainExactPositions() {
        final Integer[] values = { 1, 1, 2, 1, 3, 1, 1, 1, 0, 2, 0, 0, 1, 0, 0, 0, 3, 0 };
        final int[] expected = { 8, 10, 11, 13, 14, 15, 17 };
        final List<Integer> list = new LinkedList<>(Arrays.asList(values));
        final int[] calls = { 0 };
        final Comparator<Integer> compare = (a, b) -> {
            calls[0]++;
            return Integer.compare(a, b);
        };

        assertArrayEquals(expected, N.indicesOfMin(values, compare));
        assertEquals(values.length - 1, calls[0]);
        assertArrayEquals(expected, N.indicesOfMax(list, compare.reversed()));
        assertEquals(2 * (values.length - 1), calls[0]);

        calls[0] = 0;
        assertArrayEquals(expected, N.indicesOfAll(values, value -> {
            assertEquals(values[calls[0]++], value);
            return value == 0;
        }));
        assertEquals(values.length, calls[0]);
        assertArrayEquals(expected, N.indicesOfAll(list, 0));
        assertArrayEquals(new int[] { 1, 3, 5, 6, 7, 12 }, N.indicesOfAll(Arrays.asList(values), 1, 1));
    }

    @Test
    public void consecutiveMatchesCanIncludeTheLargestIntPosition() {
        final int end = Integer.MAX_VALUE;
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", end - 3);
        values.add("b", 4);

        final int[] expected = { end - 3, end - 2, end - 1, end };
        assertArrayEquals(expected, N.indicesOfAll(values, "b"));
        assertArrayEquals(expected, N.indicesOfAll(values, "b"::equals, end - 5));
        assertArrayEquals(new int[] { end - 4, end - 3, end - 2, end - 1, end }, N.indicesOfAll(values, v -> true, end - 4));
        assertArrayEquals(new int[] { end }, N.indicesOfAll(values, "b", end));
    }

    @Test
    public void testIndicesOfAll() {
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfAll(new String[] { "a", "b", "c", "b", "d", "b" }, "b"));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new String[] { "a", "b" }, "z"));
        assertArrayEquals(new int[] { 1, 3 }, CommonUtil.indicesOfAll(new String[] { "a", null, "b", null }, (String) null));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new String[0], "a"));
        assertArrayEquals(new int[] { 3, 5 }, CommonUtil.indicesOfAll(new String[] { "a", "b", "c", "b", "d", "b" }, "b", 2));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new String[] { "a", "b", "c", "b" }, "b", 10));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfAll(new String[] { "a", "b", "c", "b", "d", "b" }, "b", -1));

        String[] fruits = { "apple", "banana", "apricot", "cherry", "avocado" };
        assertArrayEquals(new int[] { 0, 2, 4 }, CommonUtil.indicesOfAll(fruits, s -> s.startsWith("a")));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfAll(fruits, s -> s.startsWith("a"), 1));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(fruits, s -> s.startsWith("a"), 10));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new String[0], s -> true));

        List<String> list = Arrays.asList("a", "b", "c", "b", "d", "b");
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfAll(list, "b"));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new ArrayList<>(), "a"));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfAll(new LinkedList<>(list), "b"));
        assertArrayEquals(new int[] { 3, 5 }, CommonUtil.indicesOfAll(list, "b", 2));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(list, "b", 10));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(Arrays.asList(1, 2, 3, 4), 9, 0));

        LinkedList<String> linked = new LinkedList<>(Arrays.asList("a", "b", "a", "c", "a"));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfAll(linked, "a", 1));

        List<String> words = Arrays.asList("apple", "banana", "apricot", "cherry", "avocado");
        assertArrayEquals(new int[] { 0, 2, 4 }, CommonUtil.indicesOfAll(words, s -> s.startsWith("a")));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfAll(words, s -> s.startsWith("a"), 1));
        assertArrayEquals(new int[] { 0, 2, 4 }, CommonUtil.indicesOfAll(new LinkedList<>(words), s -> s.startsWith("a")));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(new ArrayList<String>(), s -> true));
        assertArrayEquals(new int[] { 3, 5 }, CommonUtil.indicesOfAll(Arrays.asList(1, 4, 3, 6, 5, 8), n -> n % 2 == 0, 2));
        assertArrayEquals(new int[] { 2, 3 },
                CommonUtil.indicesOfAll(new LinkedList<>(Arrays.asList("ab", "cd", "ef", "gh")), s -> s.startsWith("e") || s.startsWith("g"), 1));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfAll(Arrays.asList(1, 3, 5, 7), n -> n % 2 == 0, 0));
    }

    @Test
    public void testIndicesOfMinMax() {
        assertArrayEquals(new int[] { 1, 3 }, CommonUtil.indicesOfMin(Arrays.asList(5, 1, 3, 1, 2)));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfMin(new Integer[] { 3, 1, 4, 1, 5, 1 }));
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMin(new Integer[] { 5 }));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfMin(new Integer[0]));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfMin(Arrays.asList(3, 1, 4, 1, 5, 1)));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfMin(new ArrayList<Integer>()));
        assertArrayEquals(new int[] { 1, 3, 5 },
                CommonUtil.indicesOfMin(new String[] { "cat", "a", "dog", "a", "bird", "a" }, Comparator.comparing(String::length)));
        assertArrayEquals(new int[] { 1, 3, 5 },
                CommonUtil.indicesOfMin(Arrays.asList("cat", "a", "dog", "a", "bird", "a"), Comparator.comparing(String::length)));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.indicesOfMin(new String[] { null, "a" }, null));

        assertArrayEquals(new int[] { 1, 3 }, CommonUtil.indicesOfMax(Arrays.asList(1, 5, 3, 5, 2)));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfMax(new Integer[] { 3, 5, 4, 5, 1, 5 }));
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMax(new Integer[] { 5 }));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfMax(new Integer[0]));
        assertArrayEquals(new int[] { 1, 3, 5 }, CommonUtil.indicesOfMax(Arrays.asList(3, 5, 4, 5, 1, 5)));
        assertArrayEquals(new int[] {}, CommonUtil.indicesOfMax(new ArrayList<Integer>()));
        assertArrayEquals(new int[] { 1, 3, 5 },
                CommonUtil.indicesOfMax(new String[] { "a", "cat", "b", "dog", "c", "dog" }, Comparator.comparing(String::length)));
        assertArrayEquals(new int[] { 1, 3, 5 },
                CommonUtil.indicesOfMax(Arrays.asList("a", "cat", "b", "dog", "c", "dog"), Comparator.comparing(String::length)));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.indicesOfMax(new String[] { "a", null }, null));

        Integer[] withNull = { 2, null, 1 };
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMin(withNull));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.indicesOfMin(withNull, null));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMin(Arrays.asList(2, null, 1)));
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMax(new Integer[] { 5, null, 1 }));
        assertArrayEquals(new int[] { 1, 3 }, CommonUtil.indicesOfMin(new Integer[] { 3, 1, 4, 1, 5 }));
    }
}
