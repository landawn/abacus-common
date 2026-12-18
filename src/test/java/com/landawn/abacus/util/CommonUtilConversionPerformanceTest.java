package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class CommonUtilConversionPerformanceTest extends TestBase {
    @Test
    void integralArrayConversionsMatchScalarConversionsIncludingOverflow() {
        final Object[] sources = { new byte[] { 0, 127, -128 }, new short[] { 1, -2, -129, Short.MAX_VALUE }, new char[] { 0, 65, 128, Character.MAX_VALUE },
                new int[] { 1, -2, 127, -128, 128, 32767, 32768, Integer.MAX_VALUE, Integer.MIN_VALUE }, new long[] { 1, 47, -45 },
                new long[] { 1, 2, 3, Integer.MAX_VALUE + 1L, 1L << 53, (1L << 53) + 1, Long.MAX_VALUE, Long.MIN_VALUE } };
        for (final Object source : sources) {
            for (final Class<?> target : List.of(byte[].class, short[].class, int[].class, long[].class, float[].class, double[].class)) {
                final Class<?> component = target.getComponentType();
                final int length = java.lang.reflect.Array.getLength(source);
                final Object expected = java.lang.reflect.Array.newInstance(component, length);
                try {
                    for (int i = 0; i < length; i++) {
                        java.lang.reflect.Array.set(expected, i, N.convert(java.lang.reflect.Array.get(source, i), component));
                    }
                } catch (final ArithmeticException overflow) {
                    assertEquals(overflow.getMessage(), assertThrows(ArithmeticException.class, () -> N.convert(source, target)).getMessage());
                    continue;
                }

                assertTrue(Objects.deepEquals(expected, N.convert(source, target)), source.getClass() + " to " + target);
            }
        }
    }

    @Test
    void nullChecksRespectNullPermittingImplementationsAndAccessOrder() {
        N.checkKeyNotNull(Map.of(1, 2, 3, 4));
        N.checkValueNotNull(Map.of(1, 2, 3, 4));
        assertFalse(N.anyNull(Set.of(1, 2, 3)));
        assertTrue(N.anyNull(Collections.singleton(null)));
        assertTrue(N.anyNull(Arrays.asList(1, null, 2).stream().toList()));
        assertTrue(N.anyNull(new ArrayList<>(Arrays.asList(1, null, 2))));

        final Map<String, Integer> left = new LinkedHashMap<>(4, 0.75f, true);
        left.put("a", 1);
        left.put("b", null);
        left.put("c", 3);
        final Map<String, Integer> right = new LinkedHashMap<>(left);
        assertThrows(IllegalArgumentException.class, () -> N.checkValueNotNull(left));
        assertThrows(IllegalArgumentException.class, () -> N.checkValueNotNull(new IdentityHashMap<>(left)));
        assertTrue(N.equalsByKeys(left, right, left.keySet()));
        assertEquals(List.of("a", "b", "c"), List.copyOf(left.keySet()));
        right.remove("b");
        assertFalse(N.equalsByKeys(left, right, left.keySet()));
    }

    public record First(int shared, int extra) {
    }

    public record Second(int a, int b, int c, int d, int e, int f, int g, int h, int shared) {
    }

    @Test
    void wideBeanLookupsUseExactNames() {
        final Second other = new Second(1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertTrue(N.equalsByCommonProps(new First(9, 1), other));
        assertFalse(N.equalsByCommonProps(new First(0, 1), other));
    }

    @Test
    void nestedValuesObserveOnlyCompletedSiblingsInTheCallerBuffer() {
        final StringBuilder output = new StringBuilder("prefix");
        final List<String> observations = new ArrayList<>();
        final Object value = new Object() {
            @Override
            public String toString() {
                observations.add(output.toString());
                return "x";
            }
        };
        CommonUtil.toString(output, new Object[] { new Object[] { value }, List.of(value) });
        assertEquals("prefix[[x], [x]]", output.toString());
        assertEquals(List.of("prefix[", "prefix[[x], "), observations);
    }

    static class Outer {
        static int constructions;

        Outer() {
            constructions++;
        }

        class Inner {
            class Nested {
                Outer owner() {
                    return Outer.this;
                }
            }

            class NeedsArgument {
                NeedsArgument(final String value) {
                }
            }
        }
    }

    @Test
    void memberConstructionResolvesBeforeInvokingAndAlwaysBuildsFreshOwners() {
        final int initial = Outer.constructions;
        assertThrows(IllegalArgumentException.class, () -> N.newInstance(Outer.Inner.NeedsArgument.class));
        assertEquals(initial, Outer.constructions);
        final Outer.Inner.Nested first = N.newInstance(Outer.Inner.Nested.class);
        final Outer.Inner.Nested second = N.newInstance(Outer.Inner.Nested.class);
        assertNotSame(first.owner(), second.owner());
        assertEquals(initial + 2, Outer.constructions);
    }

    @Test
    void mutableListCopiesOwnTheirStorageAndRetainPartialBlocks() {
        final Integer[] source = new Integer[8_452];
        Arrays.setAll(source, i -> i);
        for (final int size : new int[] { 1, 4_095, 4_096, 4_097, 8_447 }) {
            final List<Integer> expected = Arrays.asList(source).subList(3, 3 + size);
            final List<Integer> copy = N.toList(source, 3, 3 + size);
            final List<Integer> supplied = N.toCollection(source, 3, 3 + size, IntFunctions.ofList());
            assertEquals(expected, copy);
            assertEquals(expected, supplied);
            final List<Integer> fromList = N.toCollection(copy, IntFunctions.ofList());
            copy.set(0, -1);
            supplied.set(0, -2);
            assertEquals(expected, fromList);
            assertEquals(3, source[3]);
        }
    }

    @Test
    void mixedListRowsRetainColumnOrder() {
        final Dataset rows = N.newDataset(List.of("key", "value"),
                List.of(new ArrayList<>(List.of(1, 11)), List.of(2, 22), Arrays.asList(3, null), Collections.nCopies(2, 4)));
        assertEquals(List.of(1, 2, 3, 4), rows.getColumn(0));
        assertEquals(Arrays.asList(11, 22, null, 4), rows.getColumn(1));
    }

    @Test
    void compactSortRespectsSignedOrderAndRangeEdges() {
        for (final int offset : new int[] { 0, 32_650, 65_280 }) {
            final char[] chars = new char[65_550];
            final short[] shorts = new short[chars.length];
            for (int i = 0; i < chars.length; i++) {
                chars[i] = (char) (offset + i * 73 % 256);
                shorts[i] = (short) (chars[i] + Short.MIN_VALUE);
            }
            final char[] expectedChars = chars.clone();
            final short[] expectedShorts = shorts.clone();
            Arrays.sort(expectedChars, 3, chars.length - 1);
            Arrays.sort(expectedShorts, 3, shorts.length - 1);
            N.sort(chars, 3, chars.length - 1);
            N.parallelSort(shorts, 3, shorts.length - 1);
            assertArrayEquals(expectedChars, chars);
            assertArrayEquals(expectedShorts, shorts);
        }

        final char[] wrap = new char[4096];
        wrap[1] = wrap[300] = Character.MAX_VALUE;
        final char[] expected = wrap.clone();
        Arrays.sort(expected);
        N.parallelSort(wrap);
        assertArrayEquals(expected, wrap);
    }

    @Test
    void permutationChecksPreserveMultiplicityWhenSumsWrap() {
        final int[] ints = new int[80];
        final long[] longs = new long[80];
        ints[0] = ints[79] = Integer.MIN_VALUE;
        longs[0] = longs[79] = Long.MIN_VALUE;
        assertFalse(N.containsSameElements(ints, new int[80]));
        assertFalse(N.containsSameElements(longs, new long[80]));

        final double[] doubles = new double[80];
        final double[] other = new double[80];
        doubles[0] = Double.longBitsToDouble(0x7ff8000000000001L);
        other[79] = Double.NaN;
        assertTrue(N.containsSameElements(doubles, other));
        doubles[1] = doubles[2] = -0d;
        assertFalse(N.containsSameElements(doubles, other));
        for (final int size : new int[] { 128, 255, 256 }) {
            final byte[] left = new byte[size];
            final byte[] right = new byte[size];
            left[0] = right[size - 1] = Byte.MIN_VALUE;
            assertTrue(N.containsSameElements(left, right));
            right[1] = Byte.MIN_VALUE;
            assertFalse(N.containsSameElements(left, right));
        }
    }

    @Test
    void copiesCyclesAndPaddingRetainBoundaries() {
        final ArrayList<Integer> values = new ArrayList<>();
        for (int i = 0; i < 257; i++) {
            values.add(i);
        }
        final List<Integer> cycle = N.cycle(values, 13);
        final List<Integer> partial = N.cycleToSize(values, cycle.size() - 5);
        assertEquals(257 * 13, cycle.size());
        for (int i = 0; i < cycle.size(); i++) {
            assertEquals(i % 257, cycle.get(i));
        }
        assertEquals(cycle.subList(0, cycle.size() - 5), partial);
        assertEquals(Collections.nCopies(1024, "x"), N.copyOfRange(Collections.nCopies(2048, "x"), 2047, -1, -2));

        final List<String> padded = new CopyOnWriteArrayList<>(List.of("a"));
        N.fill(padded, 4, 7, "x");
        assertEquals(Arrays.asList("a", null, null, null, "x", "x", "x"), padded);
    }

    @Test
    void newExtremeDiscardsOldTiesAndRetainsLaterTiesInOrder() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(4, 2);
        values.add(14, 2);
        values.add(10);
        values.add(20, 2);
        final Comparator<Integer> units = Comparator.comparingInt(value -> value % 10);
        assertArrayEquals(new int[] { 4, 5, 6 }, N.indicesOfMin(values, units));
        assertEquals(List.of(10, 20, 20), N.minAll(values, units));
        assertEquals(List.of(4, 4, 14, 14), N.maxAll(values, units));
        assertEquals(List.of(20, 20), N.maxAll(values));
    }
}
