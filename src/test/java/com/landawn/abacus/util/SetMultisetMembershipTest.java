package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SetMultisetMembershipTest {
    @Test
    void occurrenceSearchHandlesSeparateIdentityKeysAndSaturatedSizes() {
        final Multiset<String> identities = new Multiset<>(IdentityHashMap.class);
        identities.add(new String("x"), 3);
        identities.add(new String("x"), 4);
        assertEquals(2, N.indexOf(identities, "x", 2));
        assertEquals(6, N.lastIndexOf(identities, "x"));
        assertEquals(4, N.lastIndexOf(identities, "x", 4));

        final Multiset<String> repeats = new Multiset<>(LinkedHashMap.class);
        repeats.add("x", Integer.MAX_VALUE);
        repeats.add("a", 2);
        repeats.add("b");
        assertEquals(Integer.MAX_VALUE, N.indexOf(repeats, "a"));
        assertEquals(Integer.MAX_VALUE, N.lastIndexOf(repeats, "a", Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.lastIndexOf(repeats, "a"));
        assertThrows(ArithmeticException.class, () -> N.indexOf(repeats, "b"));
        assertEquals(-1, N.lastIndexOf(repeats, "missing"));
        assertTrue(N.isSorted(repeats, Integer.MAX_VALUE - 3, Integer.MAX_VALUE));
        assertEquals(-1, N.mismatch(repeats, Integer.MAX_VALUE - 2, List.of("x", "x"), 0, 2));
    }

    @Test
    void tailWindowKeepsEveryReferenceAndHandlesRepeatedRotations() {
        final List<Object> source = java.util.Arrays.asList(1, 2, 3, null, 4, 5, 6, 7, ClassUtil.newNullSentinel(), null, 8);
        for (int n = 0; n <= source.size() + 2; n++) {
            final List<Object> expected = source.subList(Math.max(0, source.size() - n), source.size());
            assertEquals(expected, N.lastElements(source.iterator(), n));
            assertEquals(expected, N.lastElements((Iterable<Object>) source::iterator, n));
        }
    }

    @Test
    void firstAndLastAccountForNullAndRepeatedMultisetEntries() {
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(null, 10_000_000);
        counts.add(2, 8);
        counts.add(1, 2);
        assertEquals(2, N.firstNonNull(counts).get());
        assertEquals(2, N.firstNonNullOrDefault(counts, -1));
        assertEquals(1, N.lastNonNull(counts).get());
        assertEquals(1, N.lastElement(counts).get());
        assertEquals(List.of(2, 2, 1, 1), N.lastElements(counts, 4));
        assertEquals(java.util.Arrays.asList(null, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1), N.lastElements(counts, 11));
    }

    @Test
    void rangedArrayConversionsSkipDuplicateOccurrencesAndApplyDefaults() {
        final Multiset<Integer> numbers = new Multiset<>(LinkedHashMap.class);
        numbers.add(7, 1_000_000);
        numbers.add(null);
        numbers.add(3);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 7, -1, 3 }, N.toIntArray(numbers, 999_999, 1_000_002, -1));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] { 7, -1, 3 }, N.toDoubleArray(numbers, 999_999, 1_000_002, -1));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new Integer[] { 7, null, 3 }, N.toArray(numbers, 999_999, 1_000_002, Integer[]::new));
    }

    @Test
    void nullValidationPreservesDefaultAndCustomMessagesForMultisets() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("first", 10_000_000);
        N.checkElementNotNull(values);
        assertFalse(N.anyNull(values));
        assertFalse(N.anyBlank(values));
        assertFalse(N.anyEmpty(values));
        values.add(null);
        assertTrue(N.anyNull(values));
        assertTrue(N.anyBlank(values));
        assertTrue(N.anyEmpty(values));
        assertEquals("null element is found in collection", assertThrows(IllegalArgumentException.class, () -> N.checkElementNotNull(values)).getMessage());
        assertEquals("null element is found in names", assertThrows(IllegalArgumentException.class, () -> N.checkElementNotNull(values, "names")).getMessage());
        assertEquals("names are invalid", assertThrows(IllegalArgumentException.class, () -> N.checkElementNotNull(values, "names are invalid")).getMessage());

        values.clear();
        values.add(null, 10_000_000);
        assertTrue(N.allNull(values));
        assertTrue(N.allBlank(values));
        assertTrue(N.allEmpty(values));
        values.add("a");
        assertFalse(N.allNull(values));
        assertFalse(N.allBlank(values));
        assertFalse(N.allEmpty(values));
    }

    @Test
    void powerSetBoundsIterationEvenIfSetGrowsAfterSizeCheck() {
        final Set<Integer> growing = new AbstractSet<>() {
            @Override
            public int size() {
                return 30;
            }

            @Override
            public Iterator<Integer> iterator() {
                return java.util.stream.IntStream.range(0, 40).peek(i -> assertTrue(i < 31)).boxed().iterator();
            }
        };

        assertThrows(IllegalArgumentException.class, () -> Iterables.powerSet(growing));
    }

    @Test
    void liveViewsAndSlicesProbeMultisetKeysOnce() {
        final Key first = new Key(1);
        final Key second = new Key(2);
        final Set<Key> elements = Set.of(first, second);
        final Multiset<Key> query = new Multiset<>();
        final Key lookupFirst = new Key(1);
        final Key lookupSecond = new Key(2);
        query.add(lookupFirst, 20_000);
        query.add(lookupSecond, 10_000);
        final ImmutableCollection<Key> slice = N.slice(new java.util.LinkedHashSet<>(List.of(first, second)), 0, 2);
        assertTrue(Iterables.intersection(elements, elements).containsAll(query));
        assertTrue(slice.containsAll(query));
        assertTrue(first.probes + second.probes + lookupFirst.probes + lookupSecond.probes < 100);
        query.add(new Key(3));
        assertFalse(slice.containsAll(query));
        assertFalse(Iterables.intersection(elements, elements).containsAll(query));
    }

    @Test
    void identityOperationsKeepEqualReferencesSeparate() {
        final String first = new String("a");
        final String second = new String("a");
        final String other = new String("a");
        final Multiset<String> source = new Multiset<>(IdentityHashMap.class);
        source.add(first, 1000);
        source.add(second, 3000);
        source.add(null, 20);

        final IdentityHashSet<String> result = new IdentityHashSet<>(source);
        assertEquals(3, result.size());
        assertTrue(result.containsAll(source));
        assertFalse(result.contains(other));
        assertFalse(result.addAll(source));
        result.remove(second);
        result.add(other);
        assertFalse(result.containsAll(source));
        assertTrue(result.retainAll(source));
        assertFalse(result.contains(other));
        assertTrue(result.addAll(source));
        assertEquals(3, result.size());
        result.add(other);
        assertTrue(result.removeAll(source));
        assertEquals(1, result.size());
        assertTrue(result.contains(other));
        assertEquals(4020, source.size());
        assertEquals(2, ImmutableSet.copyOf(source).size());
    }

    @Test
    void immutableCopiesProcessKeysOnceAndKeepTheirOwnOrdering() {
        final Multiset<Key> source = new Multiset<>(LinkedHashMap.class);
        final Key first = new Key(2);
        final Key second = new Key(1);
        source.add(first, 10_000);
        source.add(second, 20_000);

        final ImmutableSet<Key> copy = ImmutableSet.copyOf(source);
        final ImmutableSet<Key> built = ImmutableSet.<Key> builder().addAll(source).build();
        final ImmutableSortedSet<Key> sorted = ImmutableSortedSet.copyOf(source);
        final ImmutableNavigableSet<Key> navigable = ImmutableNavigableSet.copyOf(source);
        assertTrue(copy.containsAll(source));
        assertTrue(sorted.containsAll(source));
        assertTrue(navigable.containsAll(source));
        assertFalse(ImmutableSet.of(first).containsAll(source));
        source.clear();

        assertEquals(List.of(first, second), List.copyOf(copy));
        assertEquals(List.of(first, second), List.copyOf(built));
        assertEquals(List.of(second, first), List.copyOf(sorted));
        assertEquals(List.of(second, first), List.copyOf(navigable));
        assertTrue(first.probes + second.probes < 100, "work should depend on distinct entries, not occurrence counts");
    }

    private static final class Key implements Comparable<Key> {
        private final int value;
        private int probes;

        Key(int value) {
            this.value = value;
        }

        @Override
        public int compareTo(Key other) {
            probes++;
            return Integer.compare(value, other.value);
        }

        @Override
        public boolean equals(Object obj) {
            probes++;
            return obj instanceof Key other && value == other.value;
        }

        @Override
        public int hashCode() {
            probes++;
            return value;
        }
    }
}
