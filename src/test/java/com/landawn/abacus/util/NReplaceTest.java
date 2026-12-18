package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntUnaryOperator;
import java.util.function.LongUnaryOperator;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.function.BooleanUnaryOperator;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.ShortUnaryOperator;

public class NReplaceTest extends NTestSupport {

    @Test
    public void matchingReplacementsDoNotDependOnSubclassBulkOrder() {
        final List<Integer> array = new ArrayList<>() {
            @Override
            public void replaceAll(final UnaryOperator<Integer> operator) {
                replaceBackwards(this, operator);
            }
        };
        final List<Integer> copyOnWrite = new CopyOnWriteArrayList<>() {
            @Override
            public void replaceAll(final UnaryOperator<Integer> operator) {
                replaceBackwards(this, operator);
            }
        };

        for (final List<Integer> values : List.of(array, copyOnWrite, copyOnWrite.reversed())) {
            values.clear();
            values.addAll(Arrays.asList(1, 2, 3, null, 2));
            final List<Integer> visited = new ArrayList<>();
            assertEquals(2, N.replaceIf(values, value -> {
                visited.add(value);
                return Objects.equals(2, value);
            }, 4));
            assertEquals(Arrays.asList(1, 2, 3, null, 2), visited);
            assertEquals(Arrays.asList(1, 4, 3, null, 4), values);
            assertEquals(1, N.replaceAll(values, null, 7));
            assertEquals(1, N.replaceAll(values, 1, 8));
            assertEquals(List.of(8, 4, 3, 7, 4), values);
        }
    }

    private static void replaceBackwards(final List<Integer> list, final UnaryOperator<Integer> operator) {
        for (int i = list.size() - 1; i >= 0; i--) {
            list.set(i, operator.apply(list.get(i)));
        }
    }

    @Test
    public void replacementsCheckTheRuntimeArrayTypeOnlyOnAMatch() {
        final Number[] values = new Integer[] { 1, 2 };
        assertEquals(0, N.replaceIf(values, value -> false, 2.5));
        assertEquals(0, N.replaceAll(values, 3, 2.5));
        assertThrows(ArrayStoreException.class, () -> N.replaceIf(values, value -> true, 2.5));
        assertThrows(ArrayStoreException.class, () -> N.replaceAll(values, 2, 2.5));
        assertArrayEquals(new Integer[] { 1, 2 }, values);
    }

    @Test
    public void moveAndReplaceRangesKeepCopyOnWriteViewsUsable() {
        for (int type = 0; type < 4; type++) {
            final List<Integer> root = new CopyOnWriteArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6, 7));
            final List<Integer> range = root.subList(1, 7);
            final List<Integer> view = switch (type) {
                case 0 -> range;
                case 1 -> range.reversed();
                case 2 -> Collections.synchronizedList(range);
                default -> Collections.checkedList(range.reversed(), Integer.class);
            };
            final List<Integer> expected = new ArrayList<>(view);
            Collections.rotate(expected.subList(0, 4), -2);
            assertTrue(N.moveRange(view, 2, 4, 0));
            assertEquals(expected, view);
            expected.set(2, 8);
            expected.set(3, 9);
            assertTrue(N.replaceRange(view, 2, 4, List.of(8, 9)));
            assertEquals(expected, view);
            assertEquals(0, root.getFirst());
            assertEquals(7, root.getLast());
        }
    }

    @Test
    public void matchingReplacementsVisitReversedListsInViewOrder() {
        final List<Integer> source = List.of(1, 2, 3, 4);
        for (final List<Integer> view : List.of(new ArrayList<>(source).reversed(), new LinkedList<>(source).reversed(),
                new CopyOnWriteArrayList<>(source).reversed(), Arrays.asList(1, 2, 3, 4).reversed(),
                Collections.synchronizedList(new ArrayList<>(source).reversed()))) {
            final List<Integer> tested = new ArrayList<>();
            assertEquals(1, N.replaceIf(view, value -> {
                tested.add(value);
                return value == 3;
            }, 9));
            assertEquals(List.of(4, 3, 2, 1), tested);
            assertEquals(List.of(4, 9, 2, 1), view);
            assertEquals(1, N.replaceAll(view, 1, 8));
            assertEquals(List.of(4, 9, 2, 8), view);
            assertEquals(1, N.replaceAll(view.subList(1, 3), 2, 7));
            assertEquals(List.of(4, 9, 7, 8), view);
        }
    }

    @Test
    public void copyOnWriteReplacementsPublishReversedSublistOnlyAfterAllTestsPass() {
        final CopyOnWriteArrayList<Integer> values = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4, 5));
        final List<Integer> reversed = values.reversed().subList(1, 4);

        assertThrows(IllegalStateException.class, () -> N.replaceIf(reversed, value -> {
            if (value == 2) {
                throw new IllegalStateException("last match");
            }

            return true;
        }, 9));
        assertEquals(List.of(1, 2, 3, 4, 5), values);
        assertEquals(3, N.replaceIf(reversed, value -> true, 9));
        assertEquals(List.of(9, 9, 9), reversed);
        assertEquals(List.of(1, 9, 9, 9, 5), values);
        assertEquals(2, N.replaceAll(values.subList(2, 5), 9, 6));
        assertEquals(List.of(1, 9, 6, 6, 5), values);
    }

    @Test
    public void matchingReplacementsRespectRepeatedReferencesAndReadOnlyViews() {
        final List<String> view = new ArrayList<>(Arrays.asList("same", null, "same", "same")).reversed();
        final int[] position = { 0 };
        assertEquals(1, N.replaceIf(view, value -> ++position[0] == 2, "replacement"));
        assertEquals(Arrays.asList("same", "replacement", null, "same"), view);
        assertEquals(1, N.replaceAll(view, null, "filled"));
        assertEquals(List.of("same", "replacement", "filled", "same"), view);

        final List<String> readOnly = Collections.unmodifiableList(view);
        assertEquals(0, N.replaceAll(readOnly, "absent", "unused"));
        assertThrows(UnsupportedOperationException.class, () -> N.replaceIf(readOnly, "filled"::equals, "unused"));
    }

    @Test
    public void testReplaceIf() {
        boolean[] bools = { true, false, true, false, true };
        assertEquals(3, N.replaceIf(bools, x -> x, false));
        assertArrayEquals(new boolean[] { false, false, false, false, false }, bools);
        assertEquals(0, N.replaceIf(new boolean[] { true, false, true }, x -> false, true));
        assertEquals(0, N.replaceIf((boolean[]) null, x -> true, false));
        assertEquals(0, N.replaceIf(new boolean[0], x -> true, false));

        char[] chars = { 'a', 'b', 'c', 'd', 'e' };
        assertEquals(2, N.replaceIf(chars, x -> x < 'c', 'x'));
        assertArrayEquals(new char[] { 'x', 'x', 'c', 'd', 'e' }, chars);
        assertEquals(0, N.replaceIf((char[]) null, x -> true, 'x'));

        byte[] bytes = { 1, 2, 3, 4, 5 };
        assertEquals(2, N.replaceIf(bytes, x -> x % 2 == 0, (byte) 0));
        assertArrayEquals(new byte[] { 1, 0, 3, 0, 5 }, bytes);
        assertEquals(0, N.replaceIf((byte[]) null, x -> true, (byte) 0));

        short[] shorts = { 10, 20, 30, 40, 50 };
        assertEquals(3, N.replaceIf(shorts, x -> x > 25, (short) 99));
        assertArrayEquals(new short[] { 10, 20, 99, 99, 99 }, shorts);
        assertEquals(0, N.replaceIf((short[]) null, x -> true, (short) 0));

        int[] ints = { 1, 2, 3, 4, 5, 6, 7, 8 };
        assertEquals(2, N.replaceIf(ints, x -> x % 3 == 0, 0));
        assertArrayEquals(new int[] { 1, 2, 0, 4, 5, 0, 7, 8 }, ints);
        assertEquals(0, N.replaceIf((int[]) null, x -> true, 0));

        long[] longs = { 100L, 200L, 300L, 400L };
        assertEquals(2, N.replaceIf(longs, x -> x >= 300L, 0L));
        assertArrayEquals(new long[] { 100L, 200L, 0L, 0L }, longs);
        assertEquals(0, N.replaceIf((long[]) null, x -> true, 0L));

        float[] floats = { 1.5f, 2.5f, 3.5f, 4.5f };
        assertEquals(2, N.replaceIf(floats, x -> x > 3.0f, 0.0f));
        assertArrayEquals(new float[] { 1.5f, 2.5f, 0.0f, 0.0f }, floats);
        assertEquals(0, N.replaceIf((float[]) null, x -> true, 0.0f));

        double[] doubles = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        assertEquals(2, N.replaceIf(doubles, x -> x < 3.0, 99.0));
        assertArrayEquals(new double[] { 99.0, 99.0, 3.0, 4.0, 5.0 }, doubles);
        assertEquals(0, N.replaceIf((double[]) null, x -> true, 0.0));

        String[] words = { "apple", "banana", "cherry", "date" };
        assertEquals(2, N.replaceIf(words, x -> x.startsWith("b") || x.startsWith("c"), "REPLACED"));
        assertArrayEquals(new String[] { "apple", "REPLACED", "REPLACED", "date" }, words);
        assertEquals(0, N.replaceIf((String[]) null, x -> true, "x"));
        assertEquals(0, N.replaceIf(new String[0], x -> true, "x"));

        Integer[] withNull = { 1, null, 1, 3 };
        assertEquals(1, N.replaceIf(withNull, (Predicate<Integer>) Objects::isNull, 0));
        assertArrayEquals(new Integer[] { 1, 0, 1, 3 }, withNull);

        List<String> list = new ArrayList<>(Arrays.asList("apple", "banana", "cherry", "date"));
        assertEquals(2, N.replaceIf(list, x -> x.length() > 5, "LONG"));
        assertEquals(Arrays.asList("apple", "LONG", "LONG", "date"), list);
        assertEquals(0, N.replaceIf((List<String>) null, x -> true, "x"));
        assertEquals(0, N.replaceIf(new ArrayList<String>(), x -> true, "x"));
    }

    @Test
    public void testReplaceAll() {
        boolean[] bools = { true, false, true, false, true };
        assertEquals(3, N.replaceAll(bools, true, false));
        assertArrayEquals(new boolean[] { false, false, false, false, false }, bools);
        assertEquals(0, N.replaceAll(new boolean[] { true, true, true }, false, true));
        assertEquals(0, N.replaceAll((boolean[]) null, true, false));

        char[] chars = { 'a', 'b', 'a', 'c', 'a' };
        assertEquals(3, N.replaceAll(chars, 'a', 'x'));
        assertArrayEquals(new char[] { 'x', 'b', 'x', 'c', 'x' }, chars);
        assertEquals(0, N.replaceAll((char[]) null, 'a', 'x'));

        byte[] bytes = { 1, 2, 1, 3, 1 };
        assertEquals(3, N.replaceAll(bytes, (byte) 1, (byte) 9));
        assertEquals(0, N.replaceAll((byte[]) null, (byte) 1, (byte) 9));

        short[] shorts = { 10, 20, 10, 30, 10 };
        assertEquals(3, N.replaceAll(shorts, (short) 10, (short) 99));
        assertEquals(0, N.replaceAll((short[]) null, (short) 10, (short) 99));

        int[] ints = { 1, 2, 3, 2, 4, 2, 5 };
        assertEquals(3, N.replaceAll(ints, 2, 99));
        assertEquals(0, N.replaceAll((int[]) null, 2, 99));

        long[] longs = { 100L, 200L, 100L, 300L };
        assertEquals(2, N.replaceAll(longs, 100L, 999L));
        assertEquals(0, N.replaceAll((long[]) null, 100L, 999L));

        float[] floats = { 1.5f, 2.5f, 1.5f, 3.5f };
        assertEquals(2, N.replaceAll(floats, 1.5f, 9.9f));
        assertEquals(0, N.replaceAll((float[]) null, 1.5f, 9.9f));
        float[] nan = { 1.0f, Float.NaN, Float.NaN, 2.0f };
        assertEquals(2, N.replaceAll(nan, Float.NaN, 0.0f));
        assertEquals(0.0f, nan[1], 0.0f);

        double[] doubles = { 1.0, 2.0, 1.0, 3.0 };
        assertEquals(2, N.replaceAll(doubles, 1.0, 99.0));
        assertEquals(0, N.replaceAll((double[]) null, 1.0, 99.0));

        String[] words = { "apple", "banana", "apple", "cherry" };
        assertEquals(2, N.replaceAll(words, "apple", "FRUIT"));
        assertArrayEquals(new String[] { "FRUIT", "banana", "FRUIT", "cherry" }, words);
        String[] withNull = { "apple", "banana", "apple", "apple", null };
        assertEquals(1, N.replaceAll(withNull, null, "grape"));
        assertEquals(0, N.replaceAll((String[]) null, "a", "x"));
        assertEquals(0, N.replaceAll(new String[0], "a", "x"));

        List<String> list = new ArrayList<>(Arrays.asList("apple", "banana", "apple", "cherry"));
        assertEquals(2, N.replaceAll(list, "apple", "FRUIT"));
        assertEquals(Arrays.asList("FRUIT", "banana", "FRUIT", "cherry"), list);
        assertEquals(0, N.replaceAll((List<String>) null, "apple", "FRUIT"));
        List<String> withNulls = new ArrayList<>(Arrays.asList("x", null, "y", null));
        assertEquals(2, N.replaceAll(withNulls, null, "n"));
        assertEquals(0, N.replaceAll(new ArrayList<String>(), "a", "b"));

        final List<int[]> nested = new ArrayList<>();
        final int[] first = { 1, 2 };
        nested.add(first);
        nested.add(new int[] { 3 });
        assertEquals(0, N.replaceAll(nested, new int[] { 1, 2 }, new int[] { 9 }));
        assertEquals(1, N.replaceAll(nested, first, new int[] { 9 }));
        assertArrayEquals(new int[] { 9 }, nested.get(0));

        List<Integer> linked = new LinkedList<>(Arrays.asList(1, 0, 2, 0, 3, 0, 4, 0, 5, 0, 6, 0));
        assertEquals(6, N.replaceAll(linked, 0, -1));
        assertEquals(Arrays.asList(1, -1, 2, -1, 3, -1, 4, -1, 5, -1, 6, -1), linked);

        List<String> linkedNulls = new LinkedList<>(Arrays.asList("a", null, "b", null, "c", null, "d", null, "e", null, "f", null));
        assertEquals(6, N.replaceAll(linkedNulls, null, "x"));
        assertEquals("x", linkedNulls.get(1));
    }

    @Test
    public void testReplaceAll_operator() {
        boolean[] bools = { true, false, true };
        N.replaceAll(bools, (BooleanUnaryOperator) b -> !b);
        assertArrayEquals(new boolean[] { false, true, false }, bools);
        N.replaceAll((boolean[]) null, (BooleanUnaryOperator) b -> !b);
        N.replaceAll(new boolean[0], (BooleanUnaryOperator) b -> !b);

        char[] chars = { 'a', 'b', 'c' };
        N.replaceAll(chars, (CharUnaryOperator) c -> (char) (c + 1));
        assertArrayEquals(new char[] { 'b', 'c', 'd' }, chars);
        N.replaceAll((char[]) null, (CharUnaryOperator) c -> c);

        byte[] bytes = { 1, 2, 3 };
        N.replaceAll(bytes, (ByteUnaryOperator) b -> (byte) (b * 2));
        assertArrayEquals(new byte[] { 2, 4, 6 }, bytes);
        N.replaceAll((byte[]) null, (ByteUnaryOperator) b -> b);

        short[] shorts = { 10, 20, 30 };
        N.replaceAll(shorts, (ShortUnaryOperator) s -> (short) (s / 2));
        assertArrayEquals(new short[] { 5, 10, 15 }, shorts);
        N.replaceAll((short[]) null, (ShortUnaryOperator) s -> s);

        int[] ints = { 1, 2, 3 };
        N.replaceAll(ints, (IntUnaryOperator) i -> i * i);
        assertArrayEquals(new int[] { 1, 4, 9 }, ints);
        N.replaceAll((int[]) null, (IntUnaryOperator) i -> i);

        long[] longs = { 10L, 20L, 30L };
        N.replaceAll(longs, (LongUnaryOperator) l -> l - 5L);
        assertArrayEquals(new long[] { 5L, 15L, 25L }, longs);
        N.replaceAll((long[]) null, (LongUnaryOperator) l -> l);

        float[] floats = { 1.0f, 2.0f, 3.0f };
        N.replaceAll(floats, (FloatUnaryOperator) f -> f * 1.5f);
        assertFloatArrayEquals(new float[] { 1.5f, 3.0f, 4.5f }, floats, 0.001f);
        N.replaceAll((float[]) null, (FloatUnaryOperator) f -> f);

        double[] doubles = { 1.0, 2.0, 3.0 };
        N.replaceAll(doubles, (DoubleUnaryOperator) d -> d / 2.0);
        assertDoubleArrayEquals(new double[] { 0.5, 1.0, 1.5 }, doubles, 0.001);
        N.replaceAll((double[]) null, (DoubleUnaryOperator) d -> d);

        String[] words = { "hello", "world", "test" };
        N.replaceAll(words, String::toUpperCase);
        assertArrayEquals(new String[] { "HELLO", "WORLD", "TEST" }, words);
        N.replaceAll((String[]) null, (UnaryOperator<String>) s -> s);

        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
        N.replaceAll(list, String::toUpperCase);
        assertEquals(Arrays.asList("A", "B", "C"), list);
        N.replaceAll((List<String>) null, (UnaryOperator<String>) s -> s);

        LinkedList<String> large = new LinkedList<>();
        for (int i = 0; i < 15; i++) {
            large.add("item" + i);
        }
        N.replaceAll(large, String::toUpperCase);
        assertEquals("ITEM0", large.get(0));
        assertEquals("ITEM14", large.get(14));
    }

    @Test
    public void testReplaceRange() {
        boolean[] bools = { true, false, true, false, true };
        assertArrayEquals(new boolean[] { true, false, false, false, true }, N.replaceRange(bools, 1, 3, new boolean[] { false, false }));
        assertArrayEquals(new boolean[] { true, false, true }, N.replaceRange(bools, 1, 3, new boolean[0]));
        assertArrayEquals(new boolean[] { true, false }, N.replaceRange(new boolean[] {}, 0, 0, new boolean[] { true, false }));
        assertArrayEquals(new boolean[] {}, N.replaceRange(new boolean[] { true }, 0, 1, new boolean[0]));
        assertArrayEquals(new boolean[] { true, false }, N.replaceRange(null, 0, 0, new boolean[] { true, false }));
        assertArrayEquals(new boolean[] {}, N.replaceRange(new boolean[] { true, true }, 0, 2, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.replaceRange(new boolean[] { true }, -1, 0, new boolean[0]));

        char[] chars = { 'a', 'b', 'c', 'd' };
        assertArrayEquals(new char[] { 'a', 'X', 'Y', 'd' }, N.replaceRange(chars, 1, 3, new char[] { 'X', 'Y' }));
        assertArrayEquals(chars, new char[] { 'a', 'b', 'c', 'd' });
        assertArrayEquals(new char[] { 'x', 'y' }, N.replaceRange(new char[] {}, 0, 0, new char[] { 'x', 'y' }));
        assertArrayEquals(new char[] { 'a', 'x', 'y', 'z', 'c', 'd' }, N.replaceRange(chars, 1, 2, new char[] { 'x', 'y', 'z' }));
        assertArrayEquals(new char[] { 'q', 'd' }, N.replaceRange(chars, 0, 3, new char[] { 'q' }));

        assertArrayEquals(new byte[] { 1, 10, 20, 4, 5 }, N.replaceRange(byteArray, 1, 3, new byte[] { 10, 20 }));
        assertArrayEquals(new short[] { 1, 10, 20, 4, 5 }, N.replaceRange(shortArray, 1, 3, new short[] { 10, 20 }));
        assertArrayEquals(new int[] { 1, 10, 20, 4, 5 }, N.replaceRange(intArray, 1, 3, new int[] { 10, 20 }));
        assertArrayEquals(new int[] { 1, 3, 4, 5, 6, 7, 8, 9 }, N.replaceRange(new int[] { 1, 2, 3, 4, 5, 6, 7, 8, 9 }, 1, 5, Array.of(3, 4, 5)));
        assertArrayEquals(new long[] { 1L, 10L, 20L, 4L, 5L }, N.replaceRange(longArray, 1, 3, new long[] { 10L, 20L }));
        assertArrayEquals(new float[] { 1.0f, 10.0f, 20.0f, 4.0f, 5.0f }, N.replaceRange(floatArray, 1, 3, new float[] { 10.0f, 20.0f }));
        assertArrayEquals(new double[] { 1.0, 10.0, 20.0, 4.0, 5.0 }, N.replaceRange(doubleArray, 1, 3, new double[] { 10.0, 20.0 }));
        assertArrayEquals(new String[] { "one", "ten", "twenty", "four", "five" }, N.replaceRange(stringArray, 1, 3, new String[] { "ten", "twenty" }));

        Integer[] original = { 1, 2, 3, 4 };
        assertArrayEquals(new Integer[] { 1, 8, 9, 4 }, N.replaceRange(original, 1, 3, new Integer[] { 8, 9 }));
        assertArrayEquals(new Integer[] { 1, 2, 3, 4 }, original);
        assertThrows(IllegalArgumentException.class, () -> N.replaceRange((Integer[]) null, 0, 0, new Integer[] { 10, 20 }));
        assertArrayEquals(new Integer[] { 1, 4 }, N.replaceRange(original, 1, 3, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.replaceRange(new Integer[] { 1 }, 1, 0, new Integer[0]));

        assertEquals("aXYd", N.replaceRange("abcd", 1, 3, "XY"));
        assertEquals("XYabcd", N.replaceRange("abcd", 0, 0, "XY"));
        assertEquals("hello my world", N.replaceRange("hello world", 5, 6, " my "));
        assertEquals("123456700000", N.replaceRange("123456789", 7, 9, "00000"));
        assertEquals("XY", N.replaceRange("", 0, 0, "XY"));
        assertEquals(null, N.replaceRange(null, 0, 0, "XY"));
        assertEquals("ac", N.replaceRange("abc", 1, 2, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.replaceRange("a", -1, 0, "b"));

        List<String> list = toMutableList("a", "b", "c", "d");
        assertTrue(N.replaceRange(list, 1, 3, toMutableList("X", "Y")));
        assertEquals(toMutableList("a", "X", "Y", "d"), list);
        List<String> insert = toMutableList("a", "b");
        assertTrue(N.replaceRange(insert, 1, 1, toMutableList("MID")));
        assertEquals(toMutableList("a", "MID", "b"), insert);
        List<String> unchanged = toMutableList("a", "b");
        assertFalse(N.replaceRange(unchanged, 1, 1, Collections.emptyList()));
        List<String> self = toMutableList("a", "b", "c", "d");
        assertTrue(N.replaceRange(self, 1, 3, self));
        assertEquals(Arrays.asList("a", "a", "b", "c", "d", "d"), self);
        List<String> view = toMutableList("a", "b", "c", "d");
        assertTrue(N.replaceRange(view, 1, 3, view.subList(0, 2)));
        assertEquals(Arrays.asList("a", "a", "b", "d"), view);
        List<String> fixed = Arrays.asList("a", "b", "c");
        assertTrue(N.replaceRange(fixed, 1, 2, Collections.singletonList("X")));
        assertEquals(Arrays.asList("a", "X", "c"), fixed);
        List<String> cow = new CopyOnWriteArrayList<>(Arrays.asList("a", "b", "c"));
        assertTrue(N.replaceRange(cow, 1, 2, Collections.singletonList("X")));
        assertEquals(Arrays.asList("a", "X", "c"), cow);
        assertThrows(IllegalArgumentException.class, () -> N.replaceRange((List<String>) null, 0, 0, Arrays.asList("X")));
    }

    @Test
    public void testReplaceRange_nullArrayAndNullReplacementContracts() {
        // A null/empty replacement degenerates into removeRange ...
        assertArrayEquals(new int[] { 1 }, N.replaceRange(new int[] { 1, 2, 3 }, 1, 3, (int[]) null));
        assertArrayEquals(new int[] { 1 }, N.replaceRange(new int[] { 1, 2, 3 }, 1, 3, new int[0]));

        // ... and a null a is treated as an empty array, so the range must be [0, 0).
        assertArrayEquals(new int[] { 7 }, N.replaceRange((int[]) null, 0, 0, new int[] { 7 }));
        assertArrayEquals(new int[] {}, N.replaceRange((int[]) null, 0, 0, (int[]) null));
        assertArrayEquals(new String[] { "z" }, N.replaceRange((String[]) null, 0, 0, new String[] { "z" }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.replaceRange((int[]) null, 0, 1, new int[] { 7 }));
    }

    @Test
    public void testReplaceRange_rejectsListOverflowBeforeTakingSnapshots() {
        final List<Integer> huge = new AbstractList<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Integer get(final int index) {
                throw new AssertionError("Unexpected element access");
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("Overflow must be checked before copying");
            }
        };
        final List<Integer> target = new ArrayList<>(List.of(1, 2));
        assertThrows(ArithmeticException.class, () -> N.replaceRange(target, 0, 1, huge));
        assertThrows(ArithmeticException.class, () -> N.replaceRange(huge, 0, 0, target));

        // The exact count can overflow even when replacing every element of the target.
        final Multiset<Integer> counts = Multiset.of(1);
        counts.add(2, Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.replaceRange(target, 0, target.size(), counts));
        assertEquals(List.of(1, 2), target);
        assertThrows(ArithmeticException.class, () -> N.replaceRange(target, 0, target.size(), Collections.nCopies(Integer.MAX_VALUE, 7)));
        assertThrows(ArithmeticException.class, () -> N.replaceRange(target, 0, target.size(), huge));
        assertEquals(List.of(1, 2), target);
    }

    @Test
    public void testReplaceRange_replacesAllWithoutCopyingDiscardedElements() {
        final List<Integer> target = new ArrayList<>(List.of(1, 2, 3)) {
            private static final long serialVersionUID = 1L;

            @Override
            public Object[] toArray() {
                throw new AssertionError("The complete replacement already contains every result element");
            }
        };
        assertTrue(N.replaceRange(target, 0, target.size(), List.of(7)));
        assertEquals(List.of(7), target);

        final List<Integer> fixed = Collections.nCopies(Integer.MAX_VALUE, 1);
        assertThrows(UnsupportedOperationException.class, () -> N.replaceRange(fixed, 0, fixed.size(), List.of(2)));
    }

    @Test
    public void testReplaceRange_canShrinkAHugeLazyListWithoutReadingDiscardedElements() {
        class LazyList extends AbstractList<Integer> {
            private final List<Integer> values = new ArrayList<>();
            private boolean lazy = true;
            private Integer last = 5;

            @Override
            public int size() {
                return lazy ? Integer.MAX_VALUE : values.size();
            }

            @Override
            public Integer get(final int index) {
                if (!lazy) {
                    return values.get(index);
                }
                if (index == 0) {
                    return 1;
                }
                assertEquals(Integer.MAX_VALUE - 1, index);
                return last;
            }

            @Override
            public Integer set(final int index, final Integer value) {
                final Integer previous = get(index);
                last = value;
                return previous;
            }

            @Override
            public void add(final int index, final Integer value) {
                if (lazy) {
                    throw new IllegalStateException("At capacity");
                }
                values.add(index, value);
            }

            @Override
            public void clear() {
                lazy = false;
                values.clear();
            }
        }

        final List<Integer> target = new LazyList();
        assertTrue(N.replaceRange(target, Integer.MAX_VALUE - 1, Integer.MAX_VALUE, List.of(7)));
        assertTrue(N.replaceRange(target, 1, Integer.MAX_VALUE - 1, List.of(2, 3)));
        assertEquals(List.of(1, 2, 3, 7), target);
    }

    @Test
    public void testReplaceRange_oversizedResultReportsArithmeticException() {
        org.junit.jupiter.api.Assumptions.assumeTrue(Runtime.getRuntime().maxMemory() > 3L * 1024 * 1024 * 1024, "needs a heap large enough for a 2GB byte[]");

        final byte[] huge = new byte[Integer.MAX_VALUE - 2];
        assertThrows(ArithmeticException.class, () -> N.replaceRange(huge, 0, 0, new byte[10]));
    }

    @Test
    public void testReplaceAll_floatDoubleSignedZeroAndNaN() {
        float[] floats = { 0.0f, -0.0f, Float.NaN, 1.0f };
        assertEquals(1, N.replaceAll(floats, 0.0f, 9.0f));
        assertArrayEquals(new float[] { 9.0f, -0.0f, Float.NaN, 1.0f }, floats);
        assertEquals(1, N.replaceAll(floats, Float.NaN, 7.0f));
        assertArrayEquals(new float[] { 9.0f, -0.0f, 7.0f, 1.0f }, floats);

        double[] doubles = { 0.0, -0.0, Double.NaN, 1.0 };
        assertEquals(1, N.replaceAll(doubles, 0.0, 9.0));
        assertArrayEquals(new double[] { 9.0, -0.0, Double.NaN, 1.0 }, doubles);
        assertEquals(1, N.replaceAll(doubles, -0.0, 8.0));
        assertArrayEquals(new double[] { 9.0, 8.0, Double.NaN, 1.0 }, doubles);
        assertEquals(1, N.replaceAll(doubles, Double.NaN, 7.0));
        assertArrayEquals(new double[] { 9.0, 8.0, 7.0, 1.0 }, doubles);
    }
}
