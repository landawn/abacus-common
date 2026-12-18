package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MultimapBulkTraversalTest {

    @Test
    void removingDenseLongKeysDoesNotWrapDistantKeysIntoTheSamePositions() {
        for (final long origin : new long[] { Long.MIN_VALUE, -64, Long.MAX_VALUE - 128 }) {
            final List<Long> removals = IntStream.range(0, 64).mapToObj(i -> origin + i * 2).toList();
            final List<Long> values = new ArrayList<>(removals);
            values.addAll(List.of(origin, origin + 1, origin + 3, origin ^ (1L << 32), origin ^ Long.MIN_VALUE));
            final ListMultimap<Integer, Long> map = N.newListMultimap();
            map.putValues(1, values);
            assertTrue(map.removeValues(1, removals));
            assertEquals(List.of(origin + 1, origin + 3, origin ^ (1L << 32), origin ^ Long.MIN_VALUE), map.get(1));
        }
    }

    @Test
    void removalsPreserveOrderDuplicatesNullsAndLiveGroupsInEitherSizeOrder() {
        for (final int count : new int[] { 64, 256 }) {
            final List<Integer> removals = new LinkedList<>(IntStream.range(32, count + 32).boxed().toList());
            removals.add(null);
            final List<Integer> input = new ArrayList<>(IntStream.range(0, 128).boxed().toList());
            input.addAll(Arrays.asList(42, 7, null, null));
            final List<Integer> expected = new ArrayList<>(input);
            expected.removeAll(removals);

            final ListMultimap<String, Integer> map = N.newListMultimap();
            map.putValues("a", input);
            final List<Integer> live = map.get("a");
            assertTrue(map.removeValues("a", removals));
            assertSame(live, map.get("a"));
            assertEquals(expected, live);

            final SetMultimap<String, Integer> sets = N.newLinkedSetMultimap();
            sets.putValues("k", input);
            assertTrue(sets.removeValuesIf(k -> true, new ArrayList<>(removals)));
            assertEquals(expected.stream().distinct().toList(), new ArrayList<>(sets.get("k")));

            map.putValues("self", input);
            final List<Integer> self = map.get("self");
            assertTrue(map.removeValues("self", self));
            assertTrue(self.isEmpty());
            assertFalse(map.containsKey("self"));
        }
    }

    @Test
    void bothIntegerIndexesRespectNullsOtherNumberTypesAndDuplicateKeys() {
        final ListMultimap<String, Object> map = N.newListMultimap();
        final List<Object> input = new ArrayList<>(IntStream.range(-64, 64).boxed().toList());
        input.addAll(Arrays.asList(null, 0, 0, 0L, "0", -1));
        final List<Integer> small = IntStream.range(0, 32).boxed().toList();
        map.putValues("mixed", input);
        assertTrue(map.removeValues("mixed", small));
        input.removeAll(small);
        assertEquals(input, map.get("mixed"));

        final List<Integer> numbers = new LinkedList<>(IntStream.range(-64, 64).boxed().toList());
        numbers.addAll(Arrays.asList(0, 0, -1, 42, 42));
        final List<Object> large = new ArrayList<>(IntStream.range(-5, 256).boxed().toList());
        large.addAll(Arrays.asList(null, -7L, "-8"));
        map.putValues("integers", numbers);
        assertTrue(map.removeValues("integers", large));
        numbers.removeAll(large);
        assertEquals(numbers, map.get("integers"));
    }

    @Test
    void ordinaryListsDoNotStartHashingCustomValuesOrBypassingContains() {
        final Object unhashable = new Object() {
            @Override
            public int hashCode() {
                throw new AssertionError("List membership does not require a hash code");
            }
        };
        final ListMultimap<String, Object> map = N.newListMultimap();
        map.putValues("k", Collections.nCopies(100, "keep"));
        map.put("k", unhashable);
        final List<Object> removals = new ArrayList<>(Collections.nCopies(64, "other"));
        assertFalse(map.removeValues("k", removals));
        removals.add(unhashable);
        assertTrue(map.removeValues("k", removals));
        assertFalse(map.removeValues("k", removals));

        final List<Object> custom = new ArrayList<>(removals) {
            @Override
            public boolean contains(final Object candidate) {
                return "keep".equals(candidate);
            }
        };
        assertTrue(map.removeValues("k", custom));
        assertTrue(map.isEmpty());
    }

    @Test
    void countedReplacementKeepsIdentityOrderAndCopiesTheSourceBeforeWriting() {
        final String a = new String("same");
        final String b = new String("same");
        final Multiset<String> source = new Multiset<>(IdentityHashMap.class);
        source.add(a, 17);
        source.add(b, 29);
        source.add(null, 11);
        final Object[] expected = source.toArray();
        final Collection<String> view = ImmutableCollection.wrap(source);

        final Multimap<String, String, Multiset<String>> counts = N.newMultimap(HashMap::new, () -> new Multiset<>(IdentityHashMap.class));
        counts.put("k", "old");
        assertTrue(counts.replaceValues("k", view));
        assertEquals(17, counts.get("k").getCount(a));
        assertEquals(29, counts.get("k").getCount(b));
        assertEquals(11, counts.get("k").getCount(null));

        final Multimap<String, String, CopyOnWriteArrayList<String>> lists = N.newMultimap(HashMap::new, CopyOnWriteArrayList::new);
        lists.put("k", "old");
        assertTrue(lists.replaceValues("k", view));
        final Multimap<String, String, CopyOnWriteArraySet<String>> sets = N.newMultimap(HashMap::new, CopyOnWriteArraySet::new);
        sets.put("k", "old");
        assertTrue(sets.replaceValues("k", view));
        assertEquals(Arrays.stream(expected).distinct().toList(), new ArrayList<>(sets.get("k")));

        source.clear();
        assertEquals(expected.length, lists.get("k").size());
        for (int i = 0; i < expected.length; i++) {
            assertSame(expected[i], lists.get("k").get(i));
        }
    }

    @Test
    void snapshotsRetainLateRepeatedCountsAndArrayContracts() {
        final Multiset<Integer> source = new Multiset<>(LinkedHashMap.class);
        assertNotSame(source.toArray(), source.toArray());
        for (int i = 0; i < 256; i++) {
            source.add(i);
        }
        source.add(256, 3);
        final Multiset<Integer> target = new Multiset<>(LinkedHashMap.class);
        assertTrue(target.addAll(ImmutableCollection.wrap(source), 2));
        assertTrue(target.removeOccurrences(source, 1));
        assertEquals(source, target);
        final Integer[] destination = new Integer[261];
        Arrays.fill(destination, -1);
        assertSame(destination, target.toArray(destination));
        assertArrayEquals(target.toArray(), Arrays.copyOf(destination, 259));
        assertNull(destination[259]);
        assertEquals(-1, destination[260]);
        assertThrows(ArrayStoreException.class, () -> target.toArray(new Long[0]));

        final SetMultimap<String, Integer> groups = N.newLinkedSetMultimap();
        groups.put("first", 11);
        groups.put("second", 3);
        groups.put("second", 1);
        final SetMultimap<String, Integer> copy = groups.copy();
        groups.get("second").clear();
        assertEquals(List.of(3, 1), new ArrayList<>(copy.get("second")));
    }
}
