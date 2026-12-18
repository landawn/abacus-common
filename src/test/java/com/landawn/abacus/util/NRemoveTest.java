package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Vector;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

public class NRemoveTest extends NTestSupport {

    private static <T> List<List<T>> reversedViews(final List<T> values) {
        return List.of(new ArrayList<>(values).reversed(), new LinkedList<>(values).reversed(), new Vector<>(values).reversed(),
                new CopyOnWriteArrayList<>(values).reversed(), new CopyOnWriteArrayList<>(values).subList(0, values.size()).reversed(),
                Collections.synchronizedList(new ArrayList<>(values).reversed()), Collections.synchronizedList(new CopyOnWriteArrayList<>(values).reversed()),
                new ArrayList<>(values).reversed().subList(0, values.size()));
    }

    @Test
    public void removeAtUsesViewPositionsAndOriginalIndices() {
        for (final List<Integer> view : reversedViews(List.of(1, 2, 3, 4, 5, 6, 7))) {
            assertTrue(N.removeAt(view, 2, 1, 2));
            assertEquals(List.of(7, 4, 3, 2, 1), view);
        }
    }

    @Test
    public void removeRangeUsesViewPositionsAcrossBulkRemovalThreshold() {
        for (final List<Integer> view : reversedViews(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9))) {
            assertTrue(N.removeRange(view, 1, 5));
            assertEquals(List.of(9, 4, 3, 2, 1), view);
            assertTrue(N.removeRange(view, 0, 3));
            assertEquals(List.of(2, 1), view);
        }
    }

    @Test
    public void removeAllMatchesSetAgainstTheSameViewPositions() {
        final String first = new String("x");
        final String second = new String("x");
        final Set<String> selected = new IdentityHashSet<>();
        selected.add(first);

        for (final List<String> view : reversedViews(List.of(first, second, "y", first, "z"))) {
            assertTrue(N.removeAll(view, selected));
            assertEquals(List.of("z", "y", "x"), view);
            assertSame(second, view.getLast());
        }
    }

    @Test
    public void deduplicationKeepsFirstReferenceInViewOrder() {
        final String first = new String("x");
        final String second = new String("x");

        for (final List<String> view : reversedViews(List.of(first, "a", second, "b"))) {
            assertTrue(N.removeDuplicates(view));
            assertEquals(List.of("b", "x", "a"), view);
            assertSame(second, view.get(1));
        }

        for (final List<String> view : reversedViews(List.of(first, second, "b"))) {
            assertTrue(N.removeDuplicates(view, true));
            assertSame(second, view.getLast());
        }
    }

    @Test
    public void wrappedArrayListRemovesDuplicatesWithoutRepeatedShifts() {
        class CountingList extends ArrayList<Integer> {
            private static final long serialVersionUID = 1L;
            int removals;

            @Override
            public Integer remove(final int index) {
                removals++;
                return super.remove(index);
            }
        }

        final CountingList values = new CountingList();
        for (final List<Integer> view : List.of(Collections.checkedList(values, Integer.class), Collections.synchronizedList(values))) {
            values.clear();
            values.addAll(List.of(3, 1, 3, 2, 1));
            assertTrue(N.removeDuplicates(view));
            assertEquals(List.of(3, 1, 2), values);
            assertEquals(0, values.removals);
        }
    }

    @Test
    public void removeRangeKeepsCopyOnWriteSublistUsable() {
        final List<Integer> root = new CopyOnWriteArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6));
        final List<Integer> view = root.subList(1, 6);
        assertTrue(N.removeRange(view, 1, 3));
        assertEquals(List.of(1, 4, 5), view);
        assertEquals(List.of(0, 1, 4, 5, 6), root);
    }

    @Test
    public void duplicateRemovalUsesTheFirstRetainedRepresentative() {
        final Date first = new java.sql.Timestamp(17);
        final Date plain = new Date(17);
        final Date equalToFirst = new java.sql.Timestamp(17);
        final Date[] input = { first, plain, equalToFirst };
        assertEquals(1, N.distinct(input).size());

        for (final boolean sorted : new boolean[] { false, true }) {
            final Date[] distinct = N.removeDuplicates(input, sorted);
            assertEquals(1, distinct.length);
            assertSame(first, distinct[0]);

            final ArrayDeque<Date> forward = new ArrayDeque<>(List.of(first, plain));
            assertTrue(N.removeDuplicates(forward, sorted));
            assertEquals(1, forward.size());
            assertSame(first, forward.getFirst());

            final ArrayDeque<Date> reverse = new ArrayDeque<>(List.of(plain, first));
            assertFalse(N.removeDuplicates(reverse, sorted));
            assertSame(plain, reverse.getFirst());
            assertSame(first, reverse.getLast());
        }
    }

    @Test
    public void twoElementFallbackDoesNotRepeatEqualityAfterIteratorRemovalFails() {
        final int[] comparisons = { 0 };
        final class Key {
            @Override
            public boolean equals(final Object other) {
                comparisons[0]++;
                return other instanceof Key;
            }

            @Override
            public int hashCode() {
                return 1;
            }
        }

        final ArrayDeque<Key> queue = new ArrayDeque<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<Key> iterator() {
                return ObjIterator.of(super.iterator());
            }
        };
        final Key first = new Key();
        queue.add(first);
        queue.add(new Key());
        assertTrue(N.removeDuplicates(queue));
        assertEquals(1, comparisons[0]);
        assertEquals(1, queue.size());
        assertSame(first, queue.getFirst());
    }

    @Test
    public void removeSortedPrimitiveDuplicatesKeepsFirstValueOfEachRun() {
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, N.removeDuplicates(new char[] { '!', 'a', 'b', 'b', 'c', 'c', 'd' }, 1, 6, true));
        assertArrayEquals(new byte[] { -1, 0, 1 }, N.removeDuplicates(new byte[] { -2, -1, -1, 0, 1, 1, 2 }, 1, 6, true));
        assertArrayEquals(new short[] { -1, 0, 1 }, N.removeDuplicates(new short[] { -2, -1, -1, 0, 1, 1, 2 }, 1, 6, true));
        assertArrayEquals(new int[] { -1, 0, 1 }, N.removeDuplicates(new int[] { -2, -1, -1, 0, 1, 1, 2 }, 1, 6, true));
        assertArrayEquals(new long[] { -1, 0, 1 }, N.removeDuplicates(new long[] { -2, -1, -1, 0, 1, 1, 2 }, 1, 6, true));

        final int[] distinct = { 1, 2, 3 };
        final int[] copy = N.removeDuplicates(distinct, true);
        assertNotSame(distinct, copy);
        assertArrayEquals(distinct, copy);
        assertArrayEquals(new int[] { 0 }, N.removeDuplicates(new int[100_000], true));
        assertArrayEquals(new int[] { 1, 2, 1 }, N.removeDuplicates(new int[] { 1, 2, 2, 1 }, true));

        final float f = Float.intBitsToFloat(0x7fc00007);
        final float[] floats = N.removeDuplicates(new float[] { -1, -0f, -0f, 0f, f, Float.NaN }, 1, 6, true);
        assertArrayEquals(new float[] { -0f, 0f, f }, floats);
        assertEquals(Float.floatToRawIntBits(f), Float.floatToRawIntBits(floats[2]));

        final double d = Double.longBitsToDouble(0x7ff8000000000007L);
        final double[] doubles = N.removeDuplicates(new double[] { -1, -0d, -0d, 0d, d, Double.NaN }, 1, 6, true);
        assertArrayEquals(new double[] { -0d, 0d, d }, doubles);
        assertEquals(Double.doubleToRawLongBits(d), Double.doubleToRawLongBits(doubles[2]));
    }

    @Test
    public void sortedDuplicateRemovalKeepsAnIndependentCopyOfTheRequestedRange() {
        final String first = new String("same");
        final String[] input = new String[8192];
        Arrays.fill(input, first);
        input[0] = "before";
        input[input.length - 2] = new String("same");
        input[input.length - 1] = "after";

        final String[] result = N.removeDuplicates(input, 1, input.length, true);
        assertArrayEquals(new String[] { "same", "after" }, result);
        assertSame(first, result[0]);
        assertSame(first, N.removeDuplicates(input, 1, input.length - 2, true)[0]);
        assertArrayEquals(new String[] { null }, N.removeDuplicates(new String[8192], true));
        result[0] = null;
        assertSame(first, input[1]);

        // A comparison can mutate the input, so the suffix must already be independent.
        final Object[] values = { first, first, first, null, "last" };
        final Object mutator = new Object() {
            @Override
            public boolean equals(final Object other) {
                values[4] = "changed";
                return other == this;
            }

            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }
        };
        values[3] = mutator;
        final Object[] kept = N.removeDuplicates(values, true);
        assertEquals("changed", values[4]);
        assertSame(mutator, kept[1]);
        assertEquals("last", kept[2]);
    }

    @Test
    public void singleRunAndDistinctPrimitiveRangesPreserveExtremesAndPayloads() {
        assertArrayEquals(new char[] { Character.MAX_VALUE }, N.removeDuplicates(new char[] { 0, Character.MAX_VALUE, Character.MAX_VALUE }, 1, 3, true));
        assertArrayEquals(new char[] { 0, Character.MAX_VALUE }, N.removeDuplicates(new char[] { 0, Character.MAX_VALUE }, true));
        assertArrayEquals(new byte[] { Byte.MIN_VALUE }, N.removeDuplicates(new byte[] { Byte.MIN_VALUE, Byte.MIN_VALUE }, true));
        assertArrayEquals(new byte[] { Byte.MIN_VALUE, Byte.MAX_VALUE }, N.removeDuplicates(new byte[] { Byte.MIN_VALUE, Byte.MAX_VALUE }, true));
        assertArrayEquals(new short[] { Short.MIN_VALUE }, N.removeDuplicates(new short[] { Short.MIN_VALUE, Short.MIN_VALUE }, true));
        assertArrayEquals(new short[] { Short.MIN_VALUE, Short.MAX_VALUE }, N.removeDuplicates(new short[] { Short.MIN_VALUE, Short.MAX_VALUE }, true));
        assertArrayEquals(new long[] { Long.MAX_VALUE }, N.removeDuplicates(new long[] { Long.MAX_VALUE, Long.MAX_VALUE }, true));
        assertArrayEquals(new long[] { Long.MIN_VALUE, Long.MAX_VALUE }, N.removeDuplicates(new long[] { Long.MIN_VALUE, Long.MAX_VALUE }, true));

        final float f = Float.intBitsToFloat(0x7fc00007);
        final float[] singleFloat = N.removeDuplicates(new float[] { f, Float.NaN }, true);
        assertEquals(1, singleFloat.length);
        assertEquals(Float.floatToRawIntBits(f), Float.floatToRawIntBits(singleFloat[0]));
        assertArrayEquals(new float[] { -0f, +0f }, N.removeDuplicates(new float[] { -0f, +0f }, true));

        final double d = Double.longBitsToDouble(0x7ff8000000000007L);
        final double[] singleDouble = N.removeDuplicates(new double[] { d, Double.NaN }, true);
        assertEquals(1, singleDouble.length);
        assertEquals(Double.doubleToRawLongBits(d), Double.doubleToRawLongBits(singleDouble[0]));
        assertArrayEquals(new double[] { -0d, +0d }, N.removeDuplicates(new double[] { -0d, +0d }, true));
    }

    @Test
    public void removeDuplicatesChecksTheRemainderAfterPartialUnsupportedScan() {
        class RejectAfterOne extends ArrayList<String> {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean removeIf(final java.util.function.Predicate<? super String> filter) {
                filter.test(getFirst());
                throw new UnsupportedOperationException();
            }
        }

        final List<String> values = new RejectAfterOne();
        values.addAll(List.of("a", "b", "c"));
        assertFalse(N.removeDuplicates(values));
        assertFalse(N.removeDuplicates(values, true));
        values.set(2, "a");
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(values));
        assertFalse(N.removeDuplicates(values, true));
        values.set(1, "a");
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(values, true));
        assertEquals(List.of("a", "a", "a"), values);
    }

    @Test
    public void removeDuplicatesDoesNotRetryElementFailuresAsUnsupportedRemoval() {
        final UnsupportedOperationException failure = new UnsupportedOperationException("element failure");
        class Fragile {
            private boolean first = true;

            @Override
            public boolean equals(final Object other) {
                failOnce();
                return this == other;
            }

            @Override
            public int hashCode() {
                failOnce();
                return System.identityHashCode(this);
            }

            private void failOnce() {
                if (first) {
                    first = false;
                    throw failure;
                }
            }
        }

        final List<Object> hashed = new ArrayList<>(List.of(new Fragile(), "b", "c"));
        assertSame(failure, assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(hashed)));
        final List<Object> adjacent = new ArrayList<>(List.of("a", new Fragile(), "c"));
        assertSame(failure, assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(adjacent, true)));
        final ArrayDeque<Object> sequential = new ArrayDeque<>(List.of("a", new Fragile(), "c"));
        assertSame(failure, assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(sequential, true)));
        assertFalse(N.removeDuplicates(List.of("a", "b")));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(List.of("a", "a")));
    }

    @Test
    public void removeDuplicatesArrayValuesInRangesAndCollections() {
        final Object first = new int[] { 1 };
        final Object second = new int[] { 1 };
        final Object[] values = { "outside", first, second, null, null, first };
        assertEquals(Arrays.asList(first, second, null), Arrays.asList(N.removeDuplicates(values, 1, 5, false)));
        // the sorted (adjacent-only) scan uses the same identity rule as the unsorted one
        assertEquals(Arrays.asList(first, second, null), Arrays.asList(N.removeDuplicates(values, 1, 5, true)));
        assertEquals(Arrays.asList(first, null), Arrays.asList(N.removeDuplicates(new Object[] { first, first, null, null }, true)));
        assertEquals(List.of(first, second), Arrays.asList(N.removeDuplicates(values, 1, 3, false)));

        // r184: the two-element shortcut compared arrays by content and removed `second`
        final Collection<Object> pair = new ArrayDeque<>(List.of(first, second));
        assertFalse(N.removeDuplicates(pair, false));
        assertEquals(2, pair.size());
        final Collection<Object> samePair = new ArrayDeque<>(List.of(first, first));
        assertTrue(N.removeDuplicates(samePair, false));
        assertSame(first, samePair.iterator().next());
        assertEquals(1, samePair.size());

        // A multiset iterator cannot remove an element; both fallbacks rebuild with the identity rule.
        final Multiset<Object> multiset = Multiset.of(first, second);
        assertFalse(N.removeDuplicates(multiset, false));
        assertEquals(2, multiset.size());
        assertFalse(N.removeDuplicates(multiset, true));
        assertEquals(2, multiset.size());
    }

    @Test
    public void testRemove() {
        assertArrayEquals(new boolean[] { false }, N.remove(new boolean[] { true, false }, true));
        assertArrayEquals(new boolean[0], N.remove(new boolean[0], true));
        assertArrayEquals(new boolean[0], N.remove((boolean[]) null, true));

        assertArrayEquals(new char[] { 'b', 'a', 'c' }, N.remove(new char[] { 'a', 'b', 'a', 'c' }, 'a'));
        assertArrayEquals(new byte[] { 2, 1, 3 }, N.remove(new byte[] { 1, 2, 1, 3 }, (byte) 1));
        assertArrayEquals(new short[] { 2, 1, 3 }, N.remove(new short[] { 1, 2, 1, 3 }, (short) 1));
        assertArrayEquals(new int[] { 2, 3, 1 }, N.remove(new int[] { 1, 2, 3, 1 }, 1));
        assertArrayEquals(new long[] { 2L, 1L, 3L }, N.remove(new long[] { 1L, 2L, 1L, 3L }, 1L));
        assertArrayEquals(new float[] { 2.0f, 1.0f, 3.0f }, N.remove(new float[] { 1.0f, 2.0f, 1.0f, 3.0f }, 1.0f), 0.001f);
        assertArrayEquals(new double[] { 2.0, 1.0, 3.0 }, N.remove(new double[] { 1.0, 2.0, 1.0, 3.0 }, 1.0), 0.001);
        assertArrayEquals(new String[] { "b", "a", "c" }, N.remove(new String[] { "a", "b", "a", "c" }, "a"));
        assertArrayEquals(CommonUtil.EMPTY_STRING_ARRAY, N.remove((String[]) null, "a"));
        assertArrayEquals(CommonUtil.EMPTY_STRING_ARRAY, N.remove(new String[0], "a"));

        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "a", "c"));
        assertTrue(N.remove(list, "a"));
        assertEquals(Arrays.asList("b", "a", "c"), list);
        assertFalse(N.remove(list, "x"));
        assertFalse(N.remove(new ArrayList<String>(), "a"));
        assertFalse(N.remove((Collection<String>) null, "a"));
    }

    @Test
    public void testRemove_floatDoubleSignedZeroAndNaN() {
        assertArrayEquals(new float[] { 0.0f, 1.0f }, N.remove(new float[] { 0.0f, -0.0f, 1.0f }, -0.0f), 0f);
        assertArrayEquals(new float[] { 1.0f }, N.remove(new float[] { Float.NaN, 1.0f }, Float.NaN), 0f);
        assertArrayEquals(new float[] { 0.0f, 1.0f }, N.remove(new float[] { 0.0f, 1.0f }, -0.0f), 0f);
        assertEquals(Float.floatToIntBits(0.0f), Float.floatToIntBits(N.remove(new float[] { 0.0f, 1.0f }, -0.0f)[0]));
        assertArrayEquals(new double[] { 0.0, 1.0 }, N.remove(new double[] { 0.0, -0.0, 1.0 }, -0.0), 0d);
        assertArrayEquals(new double[] { 1.0 }, N.remove(new double[] { Double.NaN, 1.0 }, Double.NaN), 0d);
        assertEquals(Double.doubleToLongBits(0.0), Double.doubleToLongBits(N.remove(new double[] { 0.0, 1.0 }, -0.0)[0]));
    }

    // removeAll

    @Test
    public void removeAllKeepsDenseAndIsolatedSurvivorsInOrder() {
        // Include a retained prefix and a second run before crossing several bitmap words.
        for (final int stride : new int[] { 1, 2, 63, 64, 65, 127, 128, 129, 2049, 65537 }) {
            final int[] input = new int[65537];
            for (int i = 0; i < input.length; i++) {
                final boolean keep = i < 71 || i >= 90 && i < 201 || i > 201 && i % stride == 0;
                input[i] = keep ? i : -1 - (i & 1);
            }

            final int[] before = input.clone();
            final int[] expected = Arrays.stream(input).filter(value -> value >= 0).toArray();
            assertArrayEquals(expected, N.removeAll(input, -1, -2));
            assertArrayEquals(expected, N.removeAll(input, -1, -2, -3, -4, -5));
            assertArrayEquals(before, input);
        }

        final long[] longs = { Long.MIN_VALUE, -1L, 7L, -2L, Long.MAX_VALUE, -1L, 0L };
        assertArrayEquals(new long[] { Long.MIN_VALUE, 7L, Long.MAX_VALUE, 0L }, N.removeAll(longs, -1L, -2L));
        assertNotSame(longs, N.removeAll(longs, 1L, 2L));
        assertEquals(0, N.removeAll(longs, longs).length);
    }

    @Test
    public void removeAllPreservesSurvivingRawBitsAndSignedMaskBoundaries() {
        final float floatPayload = Float.intBitsToFloat(0x7fc0_1842);
        final double doublePayload = Double.longBitsToDouble(0xfff8_0000_0000_0021L);
        final float[] floats = new float[257];
        final double[] doubles = new double[257];
        Arrays.fill(floats, -0f);
        Arrays.fill(doubles, -0d);
        for (final int i : new int[] { 0, 17, 63, 64, 65, 129, 256 }) {
            floats[i] = floatPayload;
            doubles[i] = doublePayload;
        }
        floats[19] = 0f;
        doubles[19] = 0d;

        final float[] keptFloats = N.removeAll(floats, -0f, -1f);
        final double[] keptDoubles = N.removeAll(doubles, -0d, -1d, 1d, 2d, 3d);
        assertEquals(8, keptFloats.length);
        assertEquals(8, keptDoubles.length);
        for (int i = 0; i < 8; i++) {
            assertEquals(Float.floatToRawIntBits(i == 2 ? 0f : floatPayload), Float.floatToRawIntBits(keptFloats[i]));
            assertEquals(Double.doubleToRawLongBits(i == 2 ? 0d : doublePayload), Double.doubleToRawLongBits(keptDoubles[i]));
        }
        assertArrayEquals(new double[] { 0d }, N.removeAll(doubles, -0d, Double.NaN));

        final char[] chars = new char[129];
        final short[] shorts = new short[129];
        Arrays.fill(chars, Character.MAX_VALUE);
        Arrays.fill(shorts, Short.MIN_VALUE);
        chars[10] = 63;
        shorts[10] = -65;
        assertArrayEquals(new char[] { 63 }, N.removeAll(chars, Character.MAX_VALUE, (char) 64));
        assertArrayEquals(new short[] { -65 }, N.removeAll(shorts, Short.MIN_VALUE, (short) -64));
        assertArrayEquals(new byte[] { -64, 64 }, N.removeAll(new byte[] { -128, -64, 64, -1 }, (byte) -1, (byte) -128));
    }

    @Test
    public void removeAllAndAdjacentDuplicatesKeepTheChosenStringReferences() {
        final String first = new String("same");
        final String second = new String("same");
        final String[] source = { "outside", null, null, first, second, "other", second, first, null, "outside" };
        final String[] adjacent = N.removeDuplicates(source, 1, 9, true);
        assertArrayEquals(new String[] { null, first, "other", second, null }, adjacent);
        assertSame(first, adjacent[1]);
        assertSame(second, adjacent[3]);

        final String[] kept = N.removeAll(source, null, "outside", "other");
        assertArrayEquals(new String[] { first, second, second, first }, kept);
        assertSame(first, kept[0]);
        assertSame(second, kept[2]);
        assertSame(first, kept[3]);
        assertSame(second, source[4]);
    }

    @Test
    public void removeAllHandlesLongerRemovalArraysWithoutLosingSurvivorOrderOrDuplicates() {
        final int[] ints = new int[8192];
        final long[] longs = new long[ints.length];
        final float[] floats = new float[ints.length];
        final double[] doubles = new double[ints.length];
        final String[] texts = new String[ints.length];
        for (int i = 0; i < ints.length; i++) {
            ints[i] = i;
            longs[i] = i;
            floats[i] = i;
            doubles[i] = i;
            texts[i] = Integer.toString(i);
        }
        floats[ints.length - 1] = Float.NaN;
        doubles[ints.length - 1] = Double.NaN;
        texts[ints.length - 1] = null;

        // Hits in the first few and last few slots must both count. The two text
        // survivors are equal but come from different positions in the input.
        final String first = new String("missing");
        final String second = new String("missing");
        final String[] kept = N.removeAll(new String[] { null, first, "2", "3400", second, null }, texts);
        assertArrayEquals(new String[] { first, second }, kept);
        assertSame(first, kept[0]);
        assertSame(second, kept[1]);
        assertArrayEquals(new int[] { -1, -1 }, N.removeAll(new int[] { 0, -1, 500, -1, 8191 }, ints));
        assertArrayEquals(new long[] { -1, -1 }, N.removeAll(new long[] { 0, -1, 500, -1, 8191 }, longs));
        assertArrayEquals(new float[] { -0f, -1f }, N.removeAll(new float[] { -0f, 0f, Float.intBitsToFloat(0x7fc0_2131), -1f }, floats));
        assertArrayEquals(new double[] { -0d, -1d }, N.removeAll(new double[] { -0d, 0d, Double.longBitsToDouble(0xfff8_0000_0000_0021L), -1d }, doubles));
        assertEquals(0, N.removeAll(new long[] { 0, 1, 2, 3 }, longs).length);

        assertEquals(0, N.removeAll(longs, longs.clone()).length);
        assertEquals(0, N.removeAll(Arrays.copyOf(ints, 4096), ints).length);
        assertEquals(0, N.removeAll(Arrays.copyOf(floats, 4096), floats).length);
        assertEquals(0, N.removeAll(Arrays.copyOf(doubles, 4096), doubles).length);
        assertEquals(0, N.removeAll(Arrays.copyOf(texts, 4096), texts).length);

        Arrays.fill(ints, 7);
        assertArrayEquals(new int[] { 4, 4, 3 }, N.removeAll(new int[] { 4, 7, 4, 7, 3 }, ints));
    }

    @Test
    public void unsortedArrayDistinctUsesAbsolutePositionsAndTheFirstStoredValue() {
        final int[] ints = new int[8194];
        for (int i = 1; i < ints.length - 1; i++) {
            ints[i] = i % 2 == 0 ? 0 : i;
        }
        ints[0] = ints[ints.length - 1] = -1;
        final int[] expected = Arrays.stream(ints, 1, ints.length - 1).distinct().toArray();
        assertArrayEquals(expected, N.distinct(ints, 1, ints.length - 1));
        assertArrayEquals(Arrays.stream(expected).asLongStream().toArray(), N.distinct(Arrays.stream(ints).asLongStream().toArray(), 1, ints.length - 1));

        final float f = Float.intBitsToFloat(0x7fc0_1842);
        final double d = Double.longBitsToDouble(0xfff8_0000_0000_0021L);
        final float[] floats = N.distinct(new float[] { 7f, f, -0f, Float.NaN, 0f, -0f, 2f, 7f }, 1, 7);
        final double[] doubles = N.distinct(new double[] { 7d, d, -0d, Double.NaN, 0d, -0d, 2d, 7d }, 1, 7);
        assertArrayEquals(new float[] { f, -0f, 0f, 2f }, floats);
        assertArrayEquals(new double[] { d, -0d, 0d, 2d }, doubles);
        assertEquals(Float.floatToRawIntBits(f), Float.floatToRawIntBits(floats[0]));
        assertEquals(Double.doubleToRawLongBits(d), Double.doubleToRawLongBits(doubles[0]));

        final String first = new String("equal");
        final String second = new String("equal");
        final String[] texts = { "outside", null, first, null, "b", second, "a", "outside" };
        final String[] distinct = N.removeDuplicates(texts, 1, 7, false);
        assertArrayEquals(new String[] { null, first, "b", "a" }, distinct);
        assertSame(first, distinct[1]);
    }

    @Test
    public void sortedRangesWithOneRunOrNoDuplicatesPreserveExactValues() {
        assertArrayEquals(new char[] { Character.MAX_VALUE }, N.removeDuplicates(new char[] { 0, 65535, 65535, 0 }, 1, 3, true));
        assertArrayEquals(new byte[] { Byte.MIN_VALUE }, N.removeDuplicates(new byte[] { 0, -128, -128, 0 }, 1, 3, true));
        assertArrayEquals(new short[] { Short.MIN_VALUE }, N.removeDuplicates(new short[] { 0, -32768, -32768, 0 }, 1, 3, true));
        assertArrayEquals(new long[] { Long.MAX_VALUE }, N.removeDuplicates(new long[] { 0, Long.MAX_VALUE, Long.MAX_VALUE, 0 }, 1, 3, true));

        assertArrayEquals(new char[] { 0, 65535 }, N.removeDuplicates(new char[] { 1, 0, 65535, 1 }, 1, 3, true));
        assertArrayEquals(new byte[] { -128, 127 }, N.removeDuplicates(new byte[] { 1, -128, 127, 1 }, 1, 3, true));
        assertArrayEquals(new short[] { -32768, 32767 }, N.removeDuplicates(new short[] { 1, -32768, 32767, 1 }, 1, 3, true));
        assertArrayEquals(new long[] { Long.MIN_VALUE, Long.MAX_VALUE }, N.removeDuplicates(new long[] { 1, Long.MIN_VALUE, Long.MAX_VALUE, 1 }, 1, 3, true));

        final float firstFloat = Float.intBitsToFloat(0x7fc0_1234);
        final double firstDouble = Double.longBitsToDouble(0x7ff8_0000_0000_1234L);
        final float[] floats = N.removeDuplicates(new float[] { 0, firstFloat, Float.NaN, 0 }, 1, 3, true);
        final double[] doubles = N.removeDuplicates(new double[] { 0, firstDouble, Double.NaN, 0 }, 1, 3, true);
        assertEquals(1, floats.length);
        assertEquals(1, doubles.length);
        assertEquals(Float.floatToRawIntBits(firstFloat), Float.floatToRawIntBits(floats[0]));
        assertEquals(Double.doubleToRawLongBits(firstDouble), Double.doubleToRawLongBits(doubles[0]));
        assertArrayEquals(new float[] { -0f, 0f }, N.removeDuplicates(new float[] { 1, -0f, 0f, 1 }, 1, 3, true));
        assertArrayEquals(new double[] { -0d, 0d }, N.removeDuplicates(new double[] { 1, -0d, 0d, 1 }, 1, 3, true));
    }

    @Test
    public void shortAndCharMasksPreserveLateOutliersAcrossSignedAndUnsignedBoundaries() {
        // The first 13 keys fit a 512-value window. The last three reuse low
        // bits of earlier keys but must survive removal of that prefix.
        final int[] offsets = { 0, 1, 63, 64, 65, 127, 128, -1, -63, -64, -65, 255, -256, 256, 512, 32768 };
        final int compact = 13;
        final int end = compact * 64;

        for (final int start : new int[] { 0, 63, 0x7fff, 0x8000, 0xd800, 0xffff }) {
            final char[] keys = new char[offsets.length];
            final short[] signed = new short[offsets.length];
            for (int i = 0; i < offsets.length; i++) {
                keys[i] = (char) (start + offsets[i]);
                signed[i] = (short) keys[i];
            }

            final char[] chars = new char[end + 3];
            final short[] shorts = new short[chars.length];
            for (int i = 0; i < chars.length; i++) {
                final int key = i < end ? i % compact : compact + i - end;
                chars[i] = keys[key];
                shorts[i] = signed[key];
            }

            final char[] narrowChars = Arrays.copyOf(keys, compact);
            final short[] narrowShorts = Arrays.copyOf(signed, compact);
            assertArrayEquals(narrowChars, N.removeDuplicates(chars, 0, end, false));
            assertArrayEquals(narrowShorts, N.removeDuplicates(shorts, 0, end, false));
            assertArrayEquals(keys, N.removeDuplicates(chars, false));
            assertArrayEquals(signed, N.removeDuplicates(shorts, false));
            assertArrayEquals(Arrays.copyOfRange(keys, compact, keys.length), N.removeAll(chars, narrowChars));
            assertArrayEquals(Arrays.copyOfRange(signed, compact, signed.length), N.removeAll(shorts, narrowShorts));

            final char[] compactChars = Arrays.copyOf(chars, end);
            final short[] compactShorts = Arrays.copyOf(shorts, end);
            assertEquals(0, N.removeAll(compactChars, narrowChars).length);
            assertEquals(0, N.removeAll(compactShorts, narrowShorts).length);
            assertTrue(N.containsDuplicates(compactChars, false));
            assertTrue(N.containsDuplicates(compactShorts, false));

            // The missing key shares a bit with the first key in a compact table.
            final char[] absentChars = new char[16];
            final short[] absentShorts = new short[16];
            Arrays.fill(absentChars, keys[14]);
            Arrays.fill(absentShorts, signed[14]);
            assertArrayEquals(compactChars, N.removeAll(compactChars, absentChars));
            assertArrayEquals(compactShorts, N.removeAll(compactShorts, absentShorts));
            assertTrue(CharList.of(compactChars).disjoint(CharList.of(absentChars)));
            assertTrue(ShortList.of(compactShorts).disjoint(ShortList.of(absentShorts)));
            assertFalse(CharList.of(compactChars).containsAll(absentChars));
            assertFalse(ShortList.of(compactShorts).containsAll(absentShorts));

            final CharList letters = CharList.of(chars.clone());
            final ShortList numbers = ShortList.of(shorts.clone());
            assertEquals(keys.length, letters.toSet().size());
            assertEquals(signed.length, numbers.toSet().size());
            assertTrue(letters.removeDuplicates());
            assertTrue(numbers.removeDuplicates());
            assertArrayEquals(keys, letters.toArray());
            assertArrayEquals(signed, numbers.toArray());

            // Membership compaction must read the entire argument first when storage is shared.
            final CharList allLetters = CharList.of(chars);
            final ShortList allNumbers = ShortList.of(shorts);
            assertTrue(allLetters.removeAll(CharList.of(chars, end)));
            assertTrue(allNumbers.removeAll(ShortList.of(shorts, end)));
            assertArrayEquals(Arrays.copyOfRange(keys, compact, keys.length), allLetters.toArray());
            assertArrayEquals(Arrays.copyOfRange(signed, compact, signed.length), allNumbers.toArray());
        }
    }

    @Test
    public void everyShortAndCharIsDistinctUntilTheFirstRepeatedValue() {
        final char[] chars = new char[65537];
        final short[] shorts = new short[chars.length];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) (63 + 7919 * i);
            shorts[i] = (short) chars[i];
        }

        assertFalse(N.containsDuplicates(chars, 0, 65536, false));
        assertFalse(N.containsDuplicates(shorts, 0, 65536, false));
        assertTrue(N.containsDuplicates(chars, false));
        assertTrue(N.containsDuplicates(shorts, false));
        assertArrayEquals(Arrays.copyOf(chars, 65536), N.removeDuplicates(chars, false));
        assertArrayEquals(Arrays.copyOf(shorts, 65536), N.removeDuplicates(shorts, false));
    }

    @Test
    public void largeNarrowDistinctUsesSpaceForSurvivors() {
        final var counter = ManagementFactory.getThreadMXBean();
        assumeTrue(counter instanceof com.sun.management.ThreadMXBean mx && mx.isThreadAllocatedMemorySupported() && mx.isThreadAllocatedMemoryEnabled()
                && !Thread.currentThread().isVirtual());
        final var mx = (com.sun.management.ThreadMXBean) counter;
        final long thread = Thread.currentThread().threadId();
        final char[] chars = new char[100_000];
        final short[] shorts = new short[chars.length];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) (i % 512);
            shorts[i] = (short) (i % 512 - 256);
        }

        long minimum = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            final long before = mx.getThreadAllocatedBytes(thread);
            final char[] distinctChars = N.removeDuplicates(chars, false);
            final short[] distinctShorts = N.removeDuplicates(shorts, false);
            minimum = Math.min(minimum, mx.getThreadAllocatedBytes(thread) - before);
            assertEquals(512, distinctChars.length);
            assertEquals(512, distinctShorts.length);
        }

        // Two full-domain scratch outputs would take 256 KiB, before any masks.
        assertTrue(minimum < 32 * 1024, "Allocated " + minimum + " bytes");
    }

    @Test
    public void removalCopiesUnmatchedPrimitiveArraysAndKeepsEqualStringReferences() {
        final byte[] bytes = { -1, 0, 1 };
        final char[] chars = { 0, 1, Character.MAX_VALUE };
        final short[] shorts = { Short.MIN_VALUE, 0, Short.MAX_VALUE };
        final byte[] byteCopy = N.removeAll(bytes, (byte) 2, (byte) 3);
        final char[] charCopy = N.removeAll(chars, (char) 2, (char) 3);
        final short[] shortCopy = N.removeAll(shorts, (short) 2, (short) 3);
        assertNotSame(bytes, byteCopy);
        assertNotSame(chars, charCopy);
        assertNotSame(shorts, shortCopy);
        assertArrayEquals(bytes, byteCopy);
        assertArrayEquals(chars, charCopy);
        assertArrayEquals(shorts, shortCopy);

        final String first = new String("same");
        final String second = new String("same");
        final String[] result = N.removeAll(new String[] { null, first, "a", "b", second, "c", first, null }, "a", "b", null, "c", "a");
        assertEquals(3, result.length);
        assertSame(first, result[0]);
        assertSame(second, result[1]);
        assertSame(first, result[2]);
    }

    @Test
    public void removeAllTemporaryStorageFollowsTheSmallerInputAndSelectedResult() {
        final var counter = ManagementFactory.getThreadMXBean();
        assumeTrue(counter instanceof com.sun.management.ThreadMXBean mx && mx.isThreadAllocatedMemorySupported() && mx.isThreadAllocatedMemoryEnabled()
                && !Thread.currentThread().isVirtual());
        final var mx = (com.sun.management.ThreadMXBean) counter;
        final long thread = Thread.currentThread().threadId();
        final long[] keys = new long[100_000];
        Arrays.setAll(keys, i -> i);
        final long[] small = { -1, 100, 735, 9000 };
        final String[] repeats = new String[keys.length];
        Arrays.fill(repeats, "same");

        // Take the lowest reading so the first call's class loading does not affect the bound.
        long minimum = Long.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            final long before = mx.getThreadAllocatedBytes(thread);
            final long[] retained = N.removeAll(keys, 1L, 2L);
            final long[] unmatched = N.removeAll(small, keys);
            final String[] distinct = N.removeDuplicates(repeats, true);
            minimum = Math.min(minimum, mx.getThreadAllocatedBytes(thread) - before);

            assertEquals(keys.length - 2, retained.length);
            assertEquals(3, retained[1]);
            assertArrayEquals(new long[] { -1 }, unmatched);
            assertArrayEquals(new String[] { "same" }, distinct);
        }

        // The retained long[] needs about 800 KB. A full temporary input copy
        // or a large hash table for the four-element call would exceed 1 MiB.
        assertTrue(minimum < 1_048_576, "Allocated " + minimum + " bytes");
    }

    @Test
    public void testRemoveAll() {
        assertArrayEquals(new boolean[] { false, false }, N.removeAll(new boolean[] { true, false, true, false, true }, true));
        assertArrayEquals(new boolean[0], N.removeAll(new boolean[] { true, false, true }, true, false));
        assertArrayEquals(new boolean[0], N.removeAll((boolean[]) null, true));
        assertArrayEquals(new char[] { 'b', 'd' }, N.removeAll(new char[] { 'a', 'b', 'c', 'd', 'a' }, 'a', 'c'));
        char[] chars = { 'x', 'y', 'z' };
        char[] charClone = N.removeAll(chars, new char[0]);
        assertArrayEquals(chars, charClone);
        assertNotSame(chars, charClone);
        assertArrayEquals(new char[] { 'b', 'c' }, N.removeAll(new char[] { 'a', 'b', 'a', 'c', 'a' }, 'a'));
        assertArrayEquals(new byte[] { 2, 4 }, N.removeAll(new byte[] { 1, 2, 3, 4, 1 }, (byte) 1, (byte) 3));
        assertArrayEquals(new short[] { 1, 4, 5 }, N.removeAll(new short[] { 1, 2, 3, 2, 4, 3, 5 }, (short) 2, (short) 3));
        int[] ints = { 1, 2, 3, 2, 4, 3, 5 };
        assertArrayEquals(new int[] { 1, 4, 5 }, N.removeAll(ints, 2, 3));
        int[] intClone = N.removeAll(ints, new int[0]);
        assertArrayEquals(ints, intClone);
        assertNotSame(ints, intClone);
        assertArrayEquals(new long[] { 100L, 400L }, N.removeAll(new long[] { 100L, 200L, 300L, 200L, 400L }, 200L, 300L));
        assertArrayEquals(new float[] { 1f, 4.5f }, N.removeAll(new float[] { 1f, 2.5f, 3f, 2.5f, 4.5f }, 2.5f, 3f), 0f);
        assertArrayEquals(new double[] { 1d, 4.5d }, N.removeAll(new double[] { 1d, 2.5d, 3d, 2.5d, 4.5d }, 2.5d, 3d), 0d);
        assertArrayEquals(new String[] { "c" }, N.removeAll(new String[] { "a", "b", "a", "c", "b" }, "a", "b"));
        assertArrayEquals(CommonUtil.EMPTY_STRING_ARRAY, N.removeAll((String[]) null, "a"));

        final int[] first = { 1, 2 };
        final int[][] source = { first, new int[] { 3 } };
        assertEquals(2, N.removeAll(source, new int[] { 1, 2 }, new int[] { 9 }).length);

        Collection<String> coll = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "b", "d"));
        assertTrue(N.removeAll(coll, "a", "b"));
        assertEquals(Arrays.asList("c", "d"), coll);
        assertFalse(N.removeAll(coll));

        final TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("ABC");
        final List<String> ci = new ArrayList<>(Arrays.asList("abc", "xyz"));
        assertTrue(N.removeAll(ci, caseInsensitive));
        assertEquals(Arrays.asList("xyz"), ci);

        final List<String> selfList = new ArrayList<>(Arrays.asList("a", "b"));
        assertTrue(N.removeAll(selfList, selfList));
        assertTrue(selfList.isEmpty());
        final Set<String> selfSet = new LinkedHashSet<>(Arrays.asList("a", "b"));
        assertTrue(N.removeAll(selfSet, selfSet.iterator()));
        assertTrue(selfSet.isEmpty());

        Collection<String> fromIter = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "b", "d"));
        assertTrue(N.removeAll(fromIter, Arrays.asList("a", "b")));
        assertFalse(N.removeAll(fromIter, (Iterable<String>) null));
        Set<String> hash = new HashSet<>(Arrays.asList("a", "b", "c"));
        assertTrue(N.removeAll(hash, Arrays.asList("a", "x")));
        assertEquals(new HashSet<>(Arrays.asList("b", "c")), hash);
        List<String> viewBacked = new LinkedList<>(Arrays.asList("a", "b", "c", "d"));
        assertTrue(N.removeAll(viewBacked, viewBacked.subList(0, 2)));
        assertEquals(Arrays.asList("c", "d"), viewBacked);

        Collection<String> fromIterator = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "b", "d"));
        assertTrue(N.removeAll(fromIterator, Arrays.asList("a", "b").iterator()));
        assertFalse(N.removeAll(fromIterator, (Iterator<String>) null));
        Set<String> iterSet = new LinkedHashSet<>(Arrays.asList("a", "b", "c"));
        assertTrue(N.removeAll(iterSet, iterSet.iterator()));
        assertTrue(iterSet.isEmpty());
        Set<String> noChange = new HashSet<>(Arrays.asList("a", "b"));
        assertFalse(N.removeAll(noChange, Arrays.asList("q").iterator()));
    }

    @Test
    public void testRemoveAll_emptyIteratorOnUnmodifiableCollectionReturnsFalse() {
        final List<Integer> list = java.util.Collections.unmodifiableList(new ArrayList<>(Arrays.asList(1, 2)));

        assertFalse(N.removeAll(list, java.util.Collections.<Integer> emptyIterator()));
        assertEquals(Arrays.asList(1, 2), list);
        assertThrows(UnsupportedOperationException.class, () -> N.removeAll(list, Arrays.asList(1).iterator()));
    }

    @Test
    public void testRemoveAll_floatDoubleSignedZeroAndNaN() {
        final float[] fr = N.removeAll(new float[] { 0.0f, -0.0f, Float.NaN, 1.0f }, -0.0f, Float.NaN);
        assertEquals(2, fr.length);
        assertEquals(Float.floatToIntBits(0.0f), Float.floatToIntBits(fr[0]));
        assertEquals(1.0f, fr[1], 0f);
        final float[] fr1 = N.removeAll(new float[] { 0.0f, -0.0f, 1.0f }, -0.0f);
        assertEquals(2, fr1.length);
        assertEquals(Float.floatToIntBits(0.0f), Float.floatToIntBits(fr1[0]));

        final double[] dr = N.removeAll(new double[] { 0.0, -0.0, Double.NaN, 1.0 }, -0.0, Double.NaN);
        assertEquals(2, dr.length);
        assertEquals(Double.doubleToLongBits(0.0), Double.doubleToLongBits(dr[0]));
        assertEquals(1.0, dr[1], 0d);
        final double[] dr1 = N.removeAll(new double[] { 0.0, -0.0, 1.0 }, -0.0);
        assertEquals(2, dr1.length);
        assertEquals(Double.doubleToLongBits(0.0), Double.doubleToLongBits(dr1[0]));
    }

    @Test
    public void testRemoveAll_unmodifiableReceiverThrowsEvenWhenNothingMatches() {
        final List<String> unmodifiable = java.util.Collections.unmodifiableList(new ArrayList<>(Arrays.asList("a")));

        // Both argument shapes behave alike now: the removal is attempted, so an unmodifiable receiver reports
        // that it does not support it - exactly as Collection.removeAll and N.retainAll do.
        assertThrows(UnsupportedOperationException.class, () -> N.removeAll(unmodifiable, java.util.Set.of("z")));
        assertThrows(UnsupportedOperationException.class, () -> N.removeAll(unmodifiable, Arrays.asList("z")));

        // An empty value set still short-circuits before touching the receiver.
        assertFalse(N.removeAll(unmodifiable, java.util.Collections.emptyList()));

        // A modifiable receiver is unaffected by the change.
        final List<String> modifiable = new ArrayList<>(Arrays.asList("a", "b"));
        assertFalse(N.removeAll(modifiable, java.util.Set.of("z")));
        assertTrue(N.removeAll(modifiable, java.util.Set.of("a")));
        assertEquals(Arrays.asList("b"), modifiable);
    }

    @Test
    public void testRemoveAllOccurrences() {
        assertArrayEquals(new boolean[] { false }, N.removeAllOccurrences(new boolean[] { true, false, true }, true));
        assertArrayEquals(new boolean[0], N.removeAllOccurrences((boolean[]) null, true));
        assertArrayEquals(new char[] { 'b', 'c' }, N.removeAllOccurrences(new char[] { 'a', 'b', 'a', 'c', 'a' }, 'a'));
        assertArrayEquals(new byte[] { 2, 3 }, N.removeAllOccurrences(new byte[] { 1, 2, 1, 3, 1 }, (byte) 1));
        assertArrayEquals(new short[] { 2, 3 }, N.removeAllOccurrences(new short[] { 1, 2, 1, 3, 1 }, (short) 1));
        assertArrayEquals(new int[] { 2, 3 }, N.removeAllOccurrences(new int[] { 1, 2, 1, 3, 1 }, 1));
        assertArrayEquals(new long[] { 2L, 3L }, N.removeAllOccurrences(new long[] { 1L, 2L, 1L, 3L, 1L }, 1L));
        assertArrayEquals(new float[] { 2.0f, 3.0f }, N.removeAllOccurrences(new float[] { 1.0f, 2.0f, 1.0f, 3.0f, 1.0f }, 1.0f), 0.001f);
        assertArrayEquals(new float[] { 1.0f, 2.0f }, N.removeAllOccurrences(new float[] { 1.0f, Float.NaN, 2.0f, Float.NaN }, Float.NaN), 0.0f);
        assertArrayEquals(new double[] { 2.0, 3.0 }, N.removeAllOccurrences(new double[] { 1.0, 2.0, 1.0, 3.0, 1.0 }, 1.0), 0.001);
        assertArrayEquals(new String[] { "b", "c" }, N.removeAllOccurrences(new String[] { "a", "b", "a", "c", "a" }, "a"));
        assertArrayEquals(new String[] { "a", "a", "b" }, N.removeAllOccurrences(new String[] { "a", null, "a", null, "b" }, null));
        assertArrayEquals(CommonUtil.EMPTY_STRING_ARRAY, N.removeAllOccurrences((String[]) null, "a"));

        final int[] first = { 1, 2 };
        final int[][] source = { first, new int[] { 3 } };
        assertEquals(2, N.removeAllOccurrences(source, new int[] { 1, 2 }).length);
        assertEquals(1, N.removeAllOccurrences(source, first).length);

        Collection<String> coll = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "a"));
        assertTrue(N.removeAllOccurrences(coll, "a"));
        assertEquals(Arrays.asList("b", "c"), coll);
        assertFalse(N.removeAllOccurrences(coll, "d"));
        assertFalse(N.removeAllOccurrences(new ArrayList<String>(), "a"));
    }

    @Test
    public void testRemoveAllOccurrences_floatAndDoubleUseCompareSemantics() {
        assertArrayEquals(new float[] { -0.0f, Float.NaN }, N.removeAllOccurrences(new float[] { 0.0f, -0.0f, Float.NaN }, 0.0f), 0.0f);
        assertArrayEquals(new float[] { 0.0f, -0.0f }, N.removeAllOccurrences(new float[] { 0.0f, -0.0f, Float.NaN }, Float.NaN), 0.0f);
        assertEquals(Float.floatToIntBits(-0.0f), Float.floatToIntBits(N.removeAllOccurrences(new float[] { 0.0f, -0.0f }, 0.0f)[0]));

        assertArrayEquals(new double[] { -0.0, Double.NaN }, N.removeAllOccurrences(new double[] { 0.0, -0.0, Double.NaN }, 0.0), 0.0);
        assertArrayEquals(new double[] { 0.0, -0.0 }, N.removeAllOccurrences(new double[] { 0.0, -0.0, Double.NaN }, Double.NaN), 0.0);
        assertEquals(Double.doubleToLongBits(0.0), Double.doubleToLongBits(N.removeAllOccurrences(new double[] { 0.0, -0.0 }, -0.0)[0]));
    }

    @Test
    public void testRemoveAt() {
        assertArrayEquals(new boolean[] { true, true }, N.removeAt(new boolean[] { true, false, true }, 1));
        assertArrayEquals(new boolean[] { true, true, false }, N.removeAt(new boolean[] { true, false, true, false }, new int[] { 1 }));
        assertArrayEquals(new char[] { 'b', 'c' }, N.removeAt(new char[] { 'a', 'b', 'c' }, 0));
        assertArrayEquals(new char[] { 'a', 'c', 'e' }, N.removeAt(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 3));
        assertArrayEquals(new char[] { 'a', 'c', 'e' }, N.removeAt(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 1, 3));
        char[] chars = { 'a', 'b', 'c' };
        assertArrayEquals(chars.clone(), N.removeAt(chars));
        assertArrayEquals(new byte[] { 1, 2 }, N.removeAt(new byte[] { 1, 2, 3 }, 2));
        assertArrayEquals(new byte[] { 2, 4 }, N.removeAt(new byte[] { 1, 2, 3, 4, 5 }, 0, 2, 4));
        assertArrayEquals(new short[] { 10, 30 }, N.removeAt(new short[] { 10, 20, 30 }, 1));
        assertArrayEquals(new int[] { 1, 2, 4, 5 }, N.removeAt(new int[] { 1, 2, 3, 4, 5 }, 2));
        assertArrayEquals(new int[] { 2, 4 }, N.removeAt(new int[] { 1, 2, 3, 4, 5 }, 0, 2, 4));
        assertArrayEquals(new int[0], N.removeAt(new int[] { 42 }, 0));
        assertArrayEquals(new int[] { 10, 30, 50 }, N.removeAt(new int[] { 10, 20, 30, 40, 50 }, 3, 1, 1));
        assertArrayEquals(new long[] { 200L, 300L }, N.removeAt(new long[] { 100L, 200L, 300L }, 0));
        assertArrayEquals(new float[] { 1.0f, 3.0f }, N.removeAt(new float[] { 1.0f, 2.0f, 3.0f }, 1), DELTAf);
        assertArrayEquals(new double[] { 1.0, 2.0 }, N.removeAt(new double[] { 1.0, 2.0, 3.0 }, 2), DELTA);
        assertArrayEquals(new String[] { "a", "c" }, N.removeAt(new String[] { "a", "b", "c" }, 1));
        String[] generic = { "A", "B", "C", "D", "E" };
        assertArrayEquals(new String[] { "A", "C", "E" }, N.removeAt(generic, 1, 3));
        String[] cloned = N.removeAt(generic, new int[0]);
        assertArrayEquals(generic, cloned);
        assertNotSame(generic, cloned);

        assertThrows(IllegalArgumentException.class, () -> N.removeAt((int[]) null, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(new int[] { 1, 2, 3 }, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(new char[] { 'a', 'b', 'c' }, new int[] { 0, 10 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(new int[0], 0));

        final boolean[] ba = { true, false };
        assertArrayEquals(new boolean[] { true, false }, N.removeAt(ba, (int[]) null));
        assertNotSame(ba, N.removeAt(ba, (int[]) null));
        assertArrayEquals(new int[0], N.removeAt((int[]) null, (int[]) null));

        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((boolean[]) null, new int[] { 0 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((String[]) null, new int[] { 0 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((int[]) null, new int[] { 0, 1 }));
        assertThrows(IllegalArgumentException.class, () -> N.removeAt((int[]) null, 0));
        assertArrayEquals(new int[] {}, N.removeAt((int[]) null, new int[0]));

        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        assertTrue(N.removeAt(list, 1, 3));
        assertEquals(Arrays.asList("a", "c"), list);
        assertFalse(N.removeAt(new ArrayList<>(Arrays.asList("a", "b")), new int[0]));
        List<Integer> ints = new ArrayList<>(Arrays.asList(10, 20, 30));
        assertTrue(N.removeAt(ints, 1));
        assertEquals(Arrays.asList(10, 30), ints);
    }

    @Test
    public void testRemoveDuplicates() {
        assertArrayEquals(new boolean[] { true, false }, N.removeDuplicates(new boolean[] { true, false, true }));
        assertArrayEquals(new boolean[0], N.removeDuplicates((boolean[]) null));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, N.removeDuplicates(new char[] { 'a', 'b', 'a', 'c', 'b' }));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, N.removeDuplicates(new char[] { 'a', 'a', 'b', 'c', 'c' }, true));
        assertArrayEquals(new char[] { 'b', 'a' }, N.removeDuplicates(new char[] { 'x', 'b', 'b', 'a', 'y' }, 1, 4, false));
        assertArrayEquals(new char[0], N.removeDuplicates(new char[] { 'a', 'b' }, 1, 1, true));
        assertArrayEquals(new byte[] { 1, 2, 3 }, N.removeDuplicates(new byte[] { 1, 2, 1, 3, 2 }));
        assertArrayEquals(new byte[] { 1, 2 }, N.removeDuplicates(new byte[] { 5, 1, 2, 1, 5 }, 1, 4, false));
        short[] shorts = { 1, 2, 3, 2, 1 };
        assertArrayEquals(new short[0], N.removeDuplicates(shorts, 2, 2, false));
        assertArrayEquals(new short[] { 2 }, N.removeDuplicates(shorts, 1, 2, false));
        assertArrayEquals(new short[] { 1, 2, 3 }, N.removeDuplicates(new short[] { 1, 1, 2, 2, 3 }, 0, 5, true));
        assertArrayEquals(new int[] { 1, 2, 3 }, N.removeDuplicates(new int[] { 1, 2, 1, 3, 2 }));
        assertArrayEquals(new int[] { 1, 2, 3 }, N.removeDuplicates(new int[] { 1, 1, 2, 3, 3 }, true));
        assertArrayEquals(new long[] { 1L, 2L, 3L }, N.removeDuplicates(new long[] { 1L, 2L, 1L, 3L, 2L }));
        assertArrayEquals(new float[] { 1.0f, 2.0f, 3.0f }, N.removeDuplicates(new float[] { 1.0f, 2.0f, 1.0f, 3.0f, 2.0f }), 0.001f);
        assertArrayEquals(new float[0], N.removeDuplicates(new float[] { 1.0f, 2.0f }, 1, 1, false), 0.0f);
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0 }, N.removeDuplicates(new double[] { 1.0, 2.0, 1.0, 3.0, 2.0 }), 0.001);
        assertArrayEquals(new String[] { "a", "b", "c" }, N.removeDuplicates(new String[] { "a", "b", "a", "c", "b" }));
        assertArrayEquals(CommonUtil.EMPTY_STRING_ARRAY, N.removeDuplicates((String[]) null));

        Integer[] in = { 1, 2, 1, 3, null, 2, null };
        assertArrayEquals(new Integer[] { 1, 2, 3, null }, N.removeDuplicates(in));
        assertSame(null, N.removeDuplicates((Integer[]) null));

        String[] src = { "a", "b", "c" };
        String[] emptyRange = N.removeDuplicates(src, 0, 0, false);
        assertEquals(0, emptyRange.length);
        assertNotSame(src, emptyRange);
        assertEquals(String.class, emptyRange.getClass().getComponentType());

        final Integer[] empty = new Integer[0];
        assertSame(empty, N.removeDuplicates(empty, 0, 0, false));
        assertNull(N.removeDuplicates((Integer[]) null, 0, 0, false));
        final String[] emptyStr = new String[0];
        assertNotSame(emptyStr, N.removeDuplicates(emptyStr, 0, 0, false));

        final Object first = new Object[] { new int[] { 1, 2 }, null };
        final Object duplicate = new Object[] { new int[] { 1, 2 }, null };
        final Object last = new Object[] { new int[] { 3 }, null };
        Object[] nested = { first, duplicate, last };
        // the sorted scan compares array elements by identity, as distinct() does (r184: by deep content)
        Object[] sortedResult = N.removeDuplicates(nested, true);
        assertEquals(3, sortedResult.length);
        assertSame(first, sortedResult[0]);
        assertSame(duplicate, sortedResult[1]);
        assertSame(last, sortedResult[2]);
        sortedResult = N.removeDuplicates(new Object[] { first, first, last }, true);
        assertEquals(2, sortedResult.length);
        assertSame(first, sortedResult[0]);
        assertSame(last, sortedResult[1]);

        Collection<String> coll = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "b"));
        assertTrue(N.removeDuplicates(coll));
        assertEquals(3, coll.size());
        assertFalse(N.removeDuplicates(new ArrayList<>(Arrays.asList("a", "b", "c"))));
        assertFalse(N.removeDuplicates(new HashSet<>(Arrays.asList("a", "b", "c"))));
        Collection<Integer> sortedList = new LinkedList<>(Arrays.asList(1, 1, 2, 3, 3, 3, 4));
        assertTrue(N.removeDuplicates(sortedList, true));
        assertEquals(Arrays.asList(1, 2, 3, 4), sortedList);
        List<Object> pair = new ArrayList<>(Arrays.asList(first, duplicate));
        assertFalse(N.removeDuplicates(pair, false));
        assertEquals(2, pair.size());
        List<Object> samePair = new ArrayList<>(Arrays.asList(first, first));
        assertTrue(N.removeDuplicates(samePair, false));
        assertSame(first, samePair.get(0));
        assertEquals(1, samePair.size());
    }

    @Test
    public void testRemoveRange() {
        assertArrayEquals(new boolean[] { true, false, true }, N.removeRange(new boolean[] { true, false, true, false, true }, 1, 3));
        assertArrayEquals(new char[] { 'a', 'd', 'e' }, N.removeRange(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 3));
        assertArrayEquals(new int[] { 3, 4, 5 }, N.removeRange(new int[] { 1, 2, 3, 4, 5 }, 0, 2));
        assertArrayEquals(new int[] { 1, 2, 3 }, N.removeRange(new int[] { 1, 2, 3 }, 1, 1));
        assertArrayEquals(new long[] { 10L, 20L }, N.removeRange(new long[] { 10L, 20L, 30L, 40L }, 2, 4));
        assertEquals(0, N.removeRange(new double[] { 1.0, 2.0, 3.0 }, 0, 3).length);
        assertArrayEquals(new String[] { "a", "d" }, N.removeRange(new String[] { "a", "b", "c", "d" }, 1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeRange(new int[] { 1, 2, 3 }, -1, 2));

        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d", "e"));
        assertTrue(N.removeRange(list, 1, 3));
        assertEquals(Arrays.asList("a", "d", "e"), list);
        assertFalse(N.removeRange(new ArrayList<>(Arrays.asList("a", "b")), 1, 1));

        assertEquals("aef", N.removeRange("abcdef", 1, 4));
        assertEquals("", N.removeRange("abc", 0, 3));
    }

}
