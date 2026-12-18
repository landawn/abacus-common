package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

public class CommonUtilRepeatTest extends CommonUtilTestSupport {

    @Test
    public void repeatedBlocksPreserveValuesAndMutableListStorage() {
        for (final int length : new int[] { 0, 1, 255, 256, 257, 511, 1_917, 2_048, 4_097 }) {
            for (final Object value : new Object[] { null, new Object() }) {
                final List<Object> expected = Collections.nCopies(length, value);
                final List<Object> list = N.repeat(value, length);
                assertEquals(expected, list);
                assertEquals(expected, Iterators.repeat(value, length).toList());
                assertEquals(expected, ObjListIterator.of(expected).toList());
                list.add("end");
                assertEquals("end", list.getLast());

                final ArrayList<Object> prefixed = new ArrayList<>();
                prefixed.add("first");
                N.appendCopies(prefixed, value, length);
                assertEquals("first", prefixed.getFirst());
                assertEquals(expected, prefixed.subList(1, length + 1));
            }
        }
    }

    @Test
    public void cyclesPreservePartialFinalPeriodsAcrossBlockBoundaries() {
        for (final int period : new int[] { 1, 3, 31, 32, 33, 255, 256, 257 }) {
            final List<Integer> input = new ArrayList<>();
            for (int i = 0; i < period; i++) {
                input.add(i % 5 == 0 ? null : i);
            }

            for (final int extra : new int[] { 0, 1, 255, 256, 257, 2_047, 2_048, 2_049 }) {
                final List<Integer> expected = new ArrayList<>(input);
                for (int i = 0; i < extra; i++) {
                    expected.add(input.get(i % period));
                }

                assertEquals(expected, N.cycleToSize(input, expected.size()));
                final int full = expected.size() / period;
                assertEquals(expected.subList(0, full * period), N.cycle(input, full));
            }
        }
    }

    @Test
    public void repeatedRunsCanReuseStorageAcrossValuesAndNulls() {
        final List<Object> input = Arrays.asList(new Object(), null, new Object(), null, new Object(), null, null, new Object());
        for (final int n : new int[] { 1, 31, 32, 33, 255, 256, 257, 2_049 }) {
            final List<Object> expected = new ArrayList<>();
            for (final Object element : input) {
                expected.addAll(Collections.nCopies(n, element));
            }
            assertEquals(expected, N.repeatElements(input, n));

            expected.add(2 * n, null);
            expected.add(0, input.getFirst());
            final List<Object> result = N.repeatElementsToSize(input, expected.size());
            assertEquals(expected, result);
            result.clear();
            assertEquals(8, input.size());
        }
    }

    @Test
    public void growingArrayListsPreserveExistingEntriesAndNullGaps() {
        final List<String> list = new ArrayList<>(List.of("first"));
        N.fill(list, 1_025, 4_100, "value");
        assertEquals("first", list.getFirst());
        assertEquals(Collections.nCopies(1_024, null), list.subList(1, 1_025));
        assertEquals(Collections.nCopies(3_075, "value"), list.subList(1_025, 4_100));
        assertTrue(N.padRight(list, 8_199, "last"));
        assertEquals(Collections.nCopies(4_099, "last"), list.subList(4_100, 8_199));
    }

    @Test
    public void testRepeat() {
        assertEquals(Arrays.asList("a", "a", "a"), CommonUtil.repeat("a", 3));
        assertEquals(Arrays.asList('a', 'a', 'a'), CommonUtil.repeat('a', 3));
        assertEquals(5, CommonUtil.repeat("x", 5).size());
        assertTrue(CommonUtil.repeat("x", 0).isEmpty());
        assertEquals(Arrays.asList(null, null, null), CommonUtil.repeat(null, 3));
    }

    @Test
    public void testCycle() {
        assertEquals(Arrays.asList("a", "b", "a", "b", "a", "b"), CommonUtil.cycle(Arrays.asList("a", "b"), 3));
        assertEquals(Arrays.asList("a", "b", "a", "b", "a"), CommonUtil.cycleToSize(Arrays.asList("a", "b"), 5));
        assertEquals(Arrays.asList("a", "b", "c", "a", "b", "c"), CommonUtil.cycleToSize(Arrays.asList("a", "b", "c"), 6));
        assertTrue(CommonUtil.cycle(Arrays.asList("a", "b", "c"), 0).isEmpty());
        assertTrue(CommonUtil.cycle(new ArrayList<>(), 3).isEmpty());
        assertTrue(CommonUtil.cycleToSize(Arrays.asList("a", "b", "c"), 0).isEmpty());
    }

    @Test
    public void testRepeatElements() {
        assertEquals(Arrays.asList("a", "a", "a", "b", "b", "b"), CommonUtil.repeatElements(Arrays.asList("a", "b"), 3));
        assertTrue(CommonUtil.repeatElements(Arrays.asList("a", "b", "c"), 0).isEmpty());
        assertTrue(CommonUtil.repeatElements(new ArrayList<>(), 3).isEmpty());

        assertEquals(Arrays.asList("a", "a", "a", "b", "b"), CommonUtil.repeatElementsToSize(Arrays.asList("a", "b"), 5));
        assertEquals(Arrays.asList("a", "a", "b", "b", "c", "c"), CommonUtil.repeatElementsToSize(Arrays.asList("a", "b", "c"), 6));
        assertEquals(Arrays.asList(1, 1, 2, 2, 3), CommonUtil.repeatElementsToSize(Arrays.asList(1, 2, 3), 5));
        assertEquals(Arrays.asList(1, 1, 1, 2, 2, 2), CommonUtil.repeatElementsToSize(Arrays.asList(1, 2), 6));
        assertTrue(CommonUtil.repeatElementsToSize(Arrays.asList("a", "b", "c"), 0).isEmpty());
        assertEquals(0, CommonUtil.repeatElementsToSize(Arrays.asList(1, 2, 3), 0).size());
    }
}
