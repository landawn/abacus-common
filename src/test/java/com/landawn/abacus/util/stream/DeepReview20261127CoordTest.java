package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;

/**
 * Coordinator patches of the 2026-11-27 deep review of util.stream: cross-group items applied to files whose reviewer had
 * already finished (top sorted tail, symmetricDifference sorted state, LongStream/DoubleStream repeat message), and the
 * owner's decision to cap ArrayChar/ArrayShortStream.toSet()'s initial capacity.
 */
public class DeepReview20261127CoordTest extends TestBase {

    // top(n) (the stream's own comparator) on a sorted iterator-backed stream keeps the sorted state (as G14-3/G33-2).
    @Test
    public void testIteratorPrimitiveTopOnSortedStreamKeepsSortedState() {
        final IntStream ints = IntStream.of(IntIterator.of(new int[] { 5, 1, 4, 2, 3 })).sorted().top(3);
        assertTrue(ints.isSorted());
        assertSame(ints, ints.sorted());
        assertArrayEquals(new int[] { 3, 4, 5 }, ints.toArray());

        final LongStream longs = LongStream.of(LongIterator.of(new long[] { 5, 1, 4, 2, 3 })).sorted().top(3);
        assertTrue(longs.isSorted());
        assertArrayEquals(new long[] { 3, 4, 5 }, longs.toArray());

        final FloatStream floats = FloatStream.of(FloatIterator.of(new float[] { 5, 1, 4, 2, 3 })).sorted().top(3);
        assertTrue(floats.isSorted());
        assertArrayEquals(new float[] { 3, 4, 5 }, floats.toArray());

        final DoubleStream doubles = DoubleStream.of(DoubleIterator.of(new double[] { 5, 1, 4, 2, 3 })).sorted().top(3);
        assertTrue(doubles.isSorted());
        assertArrayEquals(new double[] { 3, 4, 5 }, doubles.toArray());

        // A different comparator still takes the heap path and is not marked sorted.
        assertEquals(false, IntStream.of(IntIterator.of(new int[] { 5, 1, 4 })).sorted().top(2, Integer::compare).isSorted());
    }

    // symmetricDifference with a null or empty collection returns this stream's elements and keeps its sorted state.
    @Test
    public void testSymmetricDifferenceWithNothingKeepsSortedState() {
        final IntStream ints = IntStream.of(1, 2, 3).sorted().symmetricDifference(Collections.emptyList());
        assertTrue(ints.isSorted());
        assertArrayEquals(new int[] { 1, 2, 3 }, ints.toArray());
        assertTrue(LongStream.of(1, 2).sorted().symmetricDifference(null).isSorted());
        assertTrue(FloatStream.of(1, 2).sorted().symmetricDifference(new ArrayList<>()).isSorted());
        assertTrue(DoubleStream.of(1, 2).sorted().symmetricDifference(Collections.emptySet()).isSorted());

        final Stream<Integer> objects = Stream.of(3, 1, 2).sorted().symmetricDifference(Collections.emptyList());
        assertTrue(objects.isSorted());
        assertEquals(Arrays.asList(1, 2, 3), objects.toList());

        // A non-empty collection still gives an unsorted result.
        assertEquals(false, IntStream.of(1, 2, 3).sorted().symmetricDifference(Arrays.asList(2, 9)).isSorted());
        assertArrayEquals(new int[] { 1, 3, 9 }, IntStream.of(1, 2, 3).sorted().symmetricDifference(Arrays.asList(2, 9)).toArray());
    }

    // Owner decision: ArrayChar/ArrayShortStream.toSet() initial capacity is capped like the other primitive types; the
    // elements are unchanged.
    @Test
    public void testCharAndShortToSetContents() {
        final char[] chars = new char[200_000];
        final short[] shorts = new short[200_000];

        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ('a' + i % 26);
            shorts[i] = (short) (i % 100 - 50);
        }

        final Set<Character> expectedChars = new HashSet<>();
        for (final char c : chars) {
            expectedChars.add(c);
        }
        final Set<Short> expectedShorts = new HashSet<>();
        for (final short s : shorts) {
            expectedShorts.add(s);
        }

        assertEquals(expectedChars, CharStream.of(chars).toSet());
        assertEquals(expectedShorts, ShortStream.of(shorts).toSet());
        assertEquals(expectedChars, CharStream.of(chars).sorted().toSet());
        assertEquals(expectedShorts, ShortStream.of(shorts).sorted().toSet());
        assertEquals(new HashSet<>(Arrays.asList('x', 'y')), CharStream.of('y', 'x', 'y').toSet());
    }

    // repeat(e, n).toArray() beyond the array limit uses the same message in every primitive stream.
    @Test
    public void testRepeatToArrayLimitMessage() {
        final List<String> messages = new ArrayList<>();
        messages.add(assertThrows(IllegalStateException.class, () -> LongStream.repeat(1L, Integer.MAX_VALUE).toArray()).getMessage());
        messages.add(assertThrows(IllegalStateException.class, () -> DoubleStream.repeat(1d, Integer.MAX_VALUE).toArray()).getMessage());
        messages.add(assertThrows(IllegalStateException.class, () -> IntStream.repeat(1, Integer.MAX_VALUE).toArray()).getMessage());
        messages.add(assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1f, Integer.MAX_VALUE).toArray()).getMessage());

        for (final String m : messages) {
            assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: " + Integer.MAX_VALUE, m);
        }
    }
}
