package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class NArrayMutationRegressionTest {
    @Test
    void everyBooleanReplacementCountsMatchesIncludingSelfReplacement() {
        assertEquals(0, N.replaceAll((boolean[]) null, false, true));
        assertEquals(0, N.replaceAll(new boolean[0], true, true));
        for (int bits = 0; bits < 256; bits++) {
            for (final boolean oldValue : new boolean[] { false, true }) {
                for (final boolean newValue : new boolean[] { false, true }) {
                    final boolean[] values = new boolean[8];
                    final boolean[] expected = new boolean[8];
                    int count = 0;
                    for (int i = 0; i < values.length; i++) {
                        values[i] = (bits & 1 << i) != 0;
                        expected[i] = values[i] == oldValue ? newValue : values[i];
                        count += values[i] == oldValue ? 1 : 0;
                    }
                    assertEquals(count, N.replaceAll(values, oldValue, newValue));
                    assertArrayEquals(expected, values);
                }
            }
        }
    }

    @Test
    void smallIntegerSlicesKeepFirstOccurrencesWithoutInspectingSurroundingKeys() {
        final Random random = new Random(81);
        for (int size = 0; size <= 10; size++) {
            for (int sample = 0; sample < 30; sample++) {
                final int[] ints = random.ints(size + 2, -3, 4).toArray();
                ints[0] = ints[1];
                ints[ints.length - 1] = ints[ints.length - 2];
                final long[] longs = Arrays.stream(ints).mapToLong(value -> value * 0x1_0000_0000L).toArray();
                final int[] distinctInts = Arrays.stream(ints, 1, size + 1).distinct().toArray();
                final long[] distinctLongs = Arrays.stream(longs, 1, size + 1).distinct().toArray();
                assertArrayEquals(distinctInts, N.removeDuplicates(ints, 1, size + 1, false));
                assertArrayEquals(distinctLongs, N.removeDuplicates(longs, 1, size + 1, false));
                assertEquals(distinctInts.length != size, N.containsDuplicates(ints, 1, size + 1, false));
                assertEquals(distinctLongs.length != size, N.containsDuplicates(longs, 1, size + 1, false));
            }
        }
    }

    @Test
    void movingSingleValuesAndWholeRangesByOneKeepsBothBlocksInOrder() {
        for (int from = 0; from < 6; from++) {
            for (int to = from + 1; to <= 6; to++) {
                for (int target = 0; target + to - from <= 6; target++) {
                    final List<Integer> expected = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
                    final Integer[] references = expected.toArray(Integer[]::new);
                    final List<Integer> block = new ArrayList<>(expected.subList(from, to));
                    expected.subList(from, to).clear();
                    expected.addAll(target, block);

                    final int[] numbers = { 0, 1, 2, 3, 4, 5 };
                    N.moveRange(numbers, from, to, target);
                    N.moveRange(references, from, to, target);
                    assertEquals(expected, Arrays.stream(numbers).boxed().toList());
                    assertEquals(expected, Arrays.asList(references));
                }
            }
        }
    }

    @Test
    void insertionSnapshotsAliasesAndSkippingPreservesLargePrefixAndSuffix() {
        final List<String> values = new ArrayList<>(Arrays.asList("a", "b", null, "d"));
        assertTrue(N.replaceRange(values, 1, 1, values.subList(1, 4)));
        assertEquals(Arrays.asList("a", "b", null, "d", "b", null, "d"), values);

        final List<Integer> source = new ArrayList<>();
        for (int i = 0; i < 24000; i++) {
            source.add(i);
        }
        final List<Integer> expected = new ArrayList<>(source);
        expected.subList(9300, 12345).clear();
        assertEquals(expected, N.skipRange(source, 9300, 12345));
        final List<Integer> result = new ArrayList<>();
        assertThrows(IndexOutOfBoundsException.class, () -> N.skipRange(source, 9300, 12345, size -> {
            source.subList(9000, source.size()).clear();
            return result;
        }));
        assertTrue(result.isEmpty());
    }

    @Test
    void denseDuplicateChecksCoverTheEntireSliceAtExtremeOffsets() {
        final int[] ints = new int[6147];
        final long[] longs = new long[ints.length];
        for (int i = 1; i < ints.length - 1; i++) {
            ints[i] = Integer.MIN_VALUE + i;
            longs[i] = Long.MAX_VALUE - i;
        }
        assertFalse(N.containsDuplicates(ints, 1, ints.length - 1, false));
        assertFalse(N.containsDuplicates(longs, 1, longs.length - 1, false));
        ints[ints.length - 2] = ints[1];
        longs[longs.length - 2] = longs[1];
        assertTrue(N.containsDuplicates(ints, 1, ints.length - 1, false));
        assertTrue(N.containsDuplicates(longs, 1, longs.length - 1, false));
    }

    @Test
    void removalHandlesDuplicatesGapsAndUnsortedDenseIndices() {
        checkRemoval(10, 3, 3, 3);
        checkRemoval(10, 5, 6, 6, 7);
        checkRemoval(10, 5, 5, 5, 7);
        checkRemoval(10, 8, 1, 6, 0, 8, 9);
        final Random random = new Random(142);
        for (final int size : new int[] { 3, 63, 64, 65, 257, 1024, 2048 }) {
            for (final int count : new int[] { 2, 63, 64, 65, 128, 512 }) {
                final int[] indices = random.ints(count, 0, size).toArray();
                checkRemoval(size, indices);
                Arrays.sort(indices);
                checkRemoval(size, indices);
            }
        }
    }

    private static void checkRemoval(final int size, final int... indices) {
        final int[] original = indices.clone();
        final BitSet removed = new BitSet(size);
        for (final int index : indices) {
            removed.set(index);
        }
        final List<Integer> values = new ArrayList<>(size);
        final List<Integer> expected = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            values.add(i);
            if (!removed.get(i)) {
                expected.add(i);
            }
        }
        final Integer[] boxed = values.toArray(Integer[]::new);
        final int[] primitive = values.stream().mapToInt(Integer::intValue).toArray();
        assertArrayEquals(expected.toArray(Integer[]::new), N.removeAt(boxed, indices));
        assertArrayEquals(expected.stream().mapToInt(Integer::intValue).toArray(), N.removeAt(primitive, indices));
        assertArrayEquals(values.toArray(Integer[]::new), boxed);
        assertArrayEquals(values.stream().mapToInt(Integer::intValue).toArray(), primitive);
        assertTrue(N.removeAt(values, indices));
        assertEquals(expected, values);
        assertArrayEquals(original, indices);
    }

    @Test
    void invalidIndicesFailBeforeMutationAndSubclassesRetainTheirIndexSnapshot() {
        final List<String> original = List.of("a", "b", "c", "d", "e");
        final List<String> values = new ArrayList<>(original);
        final int[] invalid = new int[64];
        invalid[0] = 10;
        invalid[3] = -1;
        invalid[63] = -7;
        assertEquals("Index -7 out of bounds for length 5", assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(values, invalid)).getMessage());
        assertEquals("Index -7 out of bounds for length 5", assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(new int[5], invalid)).getMessage());
        assertEquals(original, values);

        final int[] indices = { 1, 2, 3 };
        final List<String> custom = new ArrayList<>(original) {
            @Override
            public int size() {
                indices[0] = 0;
                return super.size();
            }

            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                throw new AssertionError("Custom removeIf need not visit in encounter order");
            }
        };
        assertTrue(N.removeAt(custom, indices));
        assertEquals(List.of("a", "e"), custom);
    }
}
