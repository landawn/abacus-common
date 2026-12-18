package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class BoundedCollectionCollectorTest {
    private static <T, A, R> A partition(final Collector<T, A, R> collector, final List<T> input) {
        final A partial = collector.supplier().get();
        input.forEach(value -> collector.accumulator().accept(partial, value));
        return partial;
    }

    private static <T, A, R> R merge(final Collector<T, A, R> collector, final List<T> first, final List<T> second, final List<T> third) {
        final A left = partition(collector, first);
        final A right = collector.combiner().apply(partition(collector, second), partition(collector, third));
        return collector.finisher().apply(collector.combiner().apply(left, right));
    }

    @Test
    void orderedReductionRetainsTheFirstDistinctValuesAcrossAllSplitPoints() {
        final List<Integer> input = Arrays.asList(1, 7, 2, 7, null, 3, 2);
        for (final int limit : new int[] { 0, 1, 2, 3, 4, 5, Integer.MAX_VALUE }) {
            final List<Integer> expected = input.stream().distinct().limit(limit).toList();
            final var setCollector = Collectors.<Integer> toSet(limit);
            final var hashCollector = Collectors.<Integer, HashSet<Integer>> toCollection(limit, HashSet::new);
            final var linkedCollector = Collectors.<Integer, LinkedHashSet<Integer>> toCollection(limit, LinkedHashSet::new);
            assertTrue(setCollector.characteristics().contains(Characteristics.IDENTITY_FINISH));
            assertFalse(hashCollector.characteristics().contains(Characteristics.IDENTITY_FINISH));
            assertEquals(expected, new ArrayList<>(input.parallelStream().collect(setCollector)));
            assertEquals(new HashSet<>(expected), input.parallelStream().collect(hashCollector));

            for (int i = 0; i <= input.size(); i++) {
                for (int j = i; j <= input.size(); j++) {
                    final List<Integer> first = input.subList(0, i);
                    final List<Integer> second = input.subList(i, j);
                    final List<Integer> third = input.subList(j, input.size());
                    assertEquals(expected, new ArrayList<>(merge(setCollector, first, second, third)));
                    assertEquals(new HashSet<>(expected), merge(hashCollector, first, second, third));
                    assertEquals(expected, new ArrayList<>(merge(linkedCollector, first, second, third)));
                    assertEquals(input.subList(0, Math.min(limit, input.size())), merge(Collectors.toList(limit), first, second, third));
                }
            }
        }
    }

    @Test
    void laterSortedPartialCannotReplaceEarlierEqualKeysOrChangeWhichMembersFit() {
        record Item(int key) {
        }
        final Item first = new Item(1);
        final Item second = new Item(7);
        final var comparator = Comparator.comparingInt(Item::key);
        final var collector = Collectors.<Item, TreeSet<Item>> toCollection(2, () -> new TreeSet<>(comparator));
        final TreeSet<Item> result = merge(collector, List.of(first), List.of(new Item(1), second), List.of(new Item(2)));
        assertSame(first, result.first());
        assertSame(second, result.last());
        assertSame(comparator, result.comparator());
        assertEquals(List.of(first, second), new ArrayList<>(merge(collector, List.of(first), List.of(second), List.of(new Item(2)))));
    }

    @Test
    void boundedDownstreamFinishesEachGroupInSequentialAndParallelReductions() {
        final var bounded = Collectors.<Integer, TreeSet<Integer>> toCollection(2, TreeSet::new);
        final List<Integer> input = List.of(1, 8, 7, 6, 3, 2, 1, 8);
        final var groups = Collectors.groupingBy((Integer i) -> i % 2, bounded);
        final Map<Integer, TreeSet<Integer>> expected = Map.of(1, new TreeSet<>(List.of(1, 7)), 0, new TreeSet<>(List.of(6, 8)));
        assertEquals(expected, input.parallelStream().collect(groups));
        assertEquals(expected, Stream.of(input).collect(groups));
        assertEquals(expected, input.parallelStream().collect(java.util.stream.Collectors.groupingBy(i -> i % 2, bounded)));

        // Abacus parallel collections can consume the original source in a different order.
        final var parallelGroups = Stream.of(input).parallel(3).collect(groups);
        assertEquals(2, parallelGroups.size());
        parallelGroups.forEach((key, group) -> {
            assertEquals(2, group.size());
            assertTrue(group.stream().allMatch(n -> n % 2 == key));
        });
    }

    private static final class FilteredSet extends HashSet<Integer> {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean add(final Integer value) {
            if (size() == 2) {
                throw new AssertionError("Insertion attempted after reaching capacity");
            }
            return value > 0 && super.add(value);
        }

        @Override
        public Iterator<Integer> iterator() {
            throw new AssertionError("Insertion order must be independent of custom iteration");
        }
    }

    @Test
    void rejectedInsertionsAndDuplicatesLeaveRoomForLaterValues() {
        final var collector = Collectors.<Integer, FilteredSet> toCollection(2, FilteredSet::new);
        final FilteredSet result = merge(collector, List.of(1), List.of(-1, 1, 7), List.of(2));
        assertEquals(2, result.size());
        assertTrue(result.containsAll(Set.of(1, 7)));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).collect(Collectors.toCollection(1, () -> new ArrayList<>(List.of(0)))));
    }
}
