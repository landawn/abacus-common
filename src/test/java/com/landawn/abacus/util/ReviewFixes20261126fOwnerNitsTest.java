package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.LongStream;

/**
 * Review 2026-11-26 owner-approved nits: range toArray() limit (I4g), N.indexOfSubList(List, List) on the Index engine
 * (I5d), ImmutableNavigableMap.copyOf(empty natural-order SortedMap) (I5e) and u.Optional*.compareTo(null) messages (I5e).
 */
public class ReviewFixes20261126fOwnerNitsTest extends TestBase {

    // ---------------------------------------------------------------- I4g

    // A remainder in (MAX_ARRAY_SIZE, Integer.MAX_VALUE] is rejected up front, as toList() does (r151: the allocation
    // was attempted and failed with OutOfMemoryError). No large array is allocated by these checks.
    @Test
    public void testRangeToArrayRejectsMoreThanMaxArraySize() {
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE, 1).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(0, Integer.MAX_VALUE - 1).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(0, Integer.MAX_VALUE - 1, 1).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.range(-8, Integer.MAX_VALUE - 15).toArray()); // MAX - 7 elements
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE - 7L).toArray());
        assertThrows(IllegalStateException.class, () -> LongStream.rangeClosed(0, Integer.MAX_VALUE - 8L).toArray());

        // toArray() and toIntList()/toLongList() now agree on the limit
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).toIntList());
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE - 7L).toLongList());

        // ordinary ranges are unchanged
        assertEquals(Arrays.toString(new int[] { 1, 2, 3 }), Arrays.toString(IntStream.range(1, 4).toArray()));
        assertEquals(Arrays.toString(new int[] { 1, 3 }), Arrays.toString(IntStream.range(1, 5, 2).toArray()));
        assertEquals(Arrays.toString(new int[] { 1, 2, 3, 4 }), Arrays.toString(IntStream.rangeClosed(1, 4).toArray()));
        assertEquals(Arrays.toString(new int[] { 4, 2 }), Arrays.toString(IntStream.rangeClosed(4, 1, -2).toArray()));
        assertEquals(Arrays.toString(new long[] { 0, 1 }), Arrays.toString(LongStream.range(0, 2).toArray()));
        assertEquals(Arrays.toString(new long[] { 5, 3, 1 }), Arrays.toString(LongStream.rangeClosed(5, 1, -2).toArray()));
        assertEquals(0, IntStream.range(3, 3).toArray().length);
        assertEquals(0, LongStream.range(3, 3).toArray().length);
    }

    // ---------------------------------------------------------------- I5d

    /** equals() that accepts the matching String, while String.equals(this) is false: an asymmetric equals. */
    private static final class Loose {
        private final String text;

        Loose(final String text) {
            this.text = text;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof Loose l ? l.text.equals(text) : text.equals(o);
        }

        @Override
        public int hashCode() {
            return text.hashCode();
        }
    }

    // Same engine as indexOfSubList(.., fromIndex) and lastIndexOfSubList: Objects.equals(sourceElement, subListElement).
    @Test
    public void testIndexOfSubListUsesTheSameEngineAsTheOtherOverloads() {
        final List<Object> source = Arrays.asList("a", new Loose("k"), "z");
        final List<Object> target = Arrays.asList("k");
        assertEquals(1, N.indexOfSubList(source, target)); // r151 (Collections.indexOfSubList): -1
        assertEquals(N.indexOfSubList(source, target, 0), N.indexOfSubList(source, target));
        assertEquals(N.lastIndexOfSubList(source, target), N.indexOfSubList(source, target));
    }

    @Test
    public void testIndexOfSubListMatchesCollectionsForSymmetricEquals() {
        assertEquals(-1, N.indexOfSubList(null, List.of(1)));
        assertEquals(-1, N.indexOfSubList(List.of(1), null));
        assertEquals(-1, N.indexOfSubList(null, List.of()));
        assertEquals(0, N.indexOfSubList(List.of(), List.of()));
        assertEquals(0, N.indexOfSubList(List.of(1, 2), List.of()));
        assertEquals(-1, N.indexOfSubList(List.of(), List.of(1)));
        assertEquals(-1, N.indexOfSubList(List.of(1), List.of(1, 1)));

        final Random random = new Random(20261126);

        for (int round = 0; round < 3000; round++) {
            final List<Integer> source = new ArrayList<>();
            final int len = random.nextInt(12);

            for (int i = 0; i < len; i++) {
                source.add(random.nextInt(5) == 0 ? null : random.nextInt(3));
            }

            final List<Integer> target = new ArrayList<>();
            final int tlen = 1 + random.nextInt(4);

            for (int i = 0; i < tlen; i++) {
                target.add(random.nextInt(5) == 0 ? null : random.nextInt(3));
            }

            final int expected = Collections.indexOfSubList(source, target);
            assertEquals(expected, N.indexOfSubList(source, target));
            assertEquals(expected, N.indexOfSubList(new LinkedList<>(source), target));
            assertEquals(expected, N.indexOfSubList(source, new LinkedList<>(target)));
            assertEquals(expected, N.indexOfSubList(new LinkedList<>(source), new LinkedList<>(target)));
        }
    }

    // ---------------------------------------------------------------- I5e

    @Test
    public void testCopyOfEmptyNaturalOrderSortedMapSharesTheEmptyInstance() {
        assertSame(ImmutableNavigableMap.empty(), ImmutableNavigableMap.copyOf(new TreeMap<String, Integer>())); // r151: a new instance
        assertSame(ImmutableNavigableMap.empty(), ImmutableNavigableMap.copyOf(new java.util.HashMap<String, Integer>()));
        assertSame(ImmutableNavigableMap.empty(), ImmutableNavigableMap.copyOf(null));

        // a comparator is still retained
        final Comparator<String> reverse = Comparator.reverseOrder();
        final ImmutableNavigableMap<String, Integer> reversedEmpty = ImmutableNavigableMap.copyOf(new TreeMap<String, Integer>(reverse));
        assertSame(reverse, reversedEmpty.comparator());
        assertEquals(0, reversedEmpty.size());

        // non-empty sources are copied as before
        final TreeMap<String, Integer> source = new TreeMap<>(reverse);
        source.put("a", 1);
        source.put("b", 2);
        final ImmutableNavigableMap<String, Integer> copy = ImmutableNavigableMap.copyOf(source);
        assertEquals(Arrays.asList("b", "a"), new ArrayList<>(copy.keySet()));
        assertSame(reverse, copy.comparator());
    }

    @Test
    public void testOptionalCompareToNullMessagesAgree() {
        final String expected = assertThrows(NullPointerException.class, () -> u.OptionalInt.of(1).compareTo(null)).getMessage();
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalBoolean.of(true).compareTo(null)).getMessage()); // r151: "optional"
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalChar.of('a').compareTo(null)).getMessage());
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalByte.of((byte) 1).compareTo(null)).getMessage());
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalShort.of((short) 1).compareTo(null)).getMessage());
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalLong.of(1L).compareTo(null)).getMessage());
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalFloat.of(1f).compareTo(null)).getMessage());
        assertEquals(expected, assertThrows(NullPointerException.class, () -> u.OptionalDouble.of(1d).compareTo(null)).getMessage());

        // ordinary comparisons are unchanged
        assertEquals(0, u.OptionalBoolean.of(true).compareTo(u.OptionalBoolean.of(true)));
        assertEquals(1, Integer.signum(u.OptionalShort.of((short) 2).compareTo(u.OptionalShort.empty())));
    }
}
