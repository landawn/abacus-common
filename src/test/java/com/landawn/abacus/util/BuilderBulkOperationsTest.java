package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class BuilderBulkOperationsTest {
    @Test
    void arraysAndCompactCollectionsAreCopiedAndKeepAllOccurrencesInLists() {
        final Integer[] values = IntStream.range(0, 1024).boxed().toArray(Integer[]::new);
        final List<Integer> target = new ArrayList<>();
        final Multiset<Integer> runs = new Multiset<>(LinkedHashMap.class);
        runs.add(1, 20_000);
        runs.add(null, 3);
        final var builder = Builder.of(target);
        assertSame(builder, builder.addAll(values).addAll(Collections.nCopies(20_000, 123)).addAll(runs));
        Arrays.fill(values, -1);
        runs.clear();
        assertEquals(IntStream.range(0, 1024).boxed().toList(), target.subList(0, 1024));
        assertEquals(Collections.nCopies(20_000, 123), target.subList(1024, 21_024));
        assertEquals(Collections.nCopies(20_000, 1), target.subList(21_024, 41_024));
        assertEquals(Collections.nCopies(3, null), target.subList(41_024, target.size()));
        final LinkedHashSet<String> set = new LinkedHashSet<>();
        Builder.of(set).addAll(Collections.nCopies(50_000, "x")).addAll(Collections.nCopies(50_000, null));
        assertEquals(Arrays.asList("x", null), new ArrayList<>(set));
    }

    @Test
    void setBuildersSkipOnlyUnobservableDuplicatesWithinEachRun() {
        class Key {
            int calls;

            @Override
            public int hashCode() {
                if (++calls == 14) {
                    throw new IllegalStateException();
                }
                return 1;
            }
        }

        for (final Set<Object> target : List.of(new HashSet<>(), new LinkedHashSet<>())) {
            final Multiset<Object> counts = new Multiset<>(LinkedHashMap.class);
            final Key key = new Key();
            counts.add(1, 16_384);
            counts.add(null, 4096);
            counts.add(key, 17);
            counts.add("later");
            target.add(1);
            key.calls = 0;
            assertThrows(IllegalStateException.class, () -> Builder.of(target).addAll(ImmutableCollection.wrap(counts)));
            assertEquals(14, key.calls);
            assertEquals(3, target.size());
            assertTrue(target.contains(null));
            assertTrue(target.contains(key));
        }

        final Multiset<String> identities = new Multiset<>(IdentityHashMap.class);
        identities.add(new String("key"), 512);
        identities.add(new String("key"), 256);
        final LinkedHashSet<String> target = new LinkedHashSet<>();
        Builder.of(target).addAll(identities);
        assertEquals(1, target.size());
        assertSame(identities.iterator().next(), target.getFirst());
    }

    @Test
    void oversizedMultisetKeepsTheArraySizeDiagnosticWithoutAppendingAnyValues() {
        final Multiset<Integer> counts = Multiset.of();
        counts.add(1, Integer.MAX_VALUE);
        counts.add(2, 5);
        final List<Integer> receiver = new ArrayList<>(List.of(0));
        final IllegalStateException expected = assertThrows(IllegalStateException.class, counts::toArray);
        final IllegalStateException actual = assertThrows(IllegalStateException.class, () -> Builder.of(receiver).addAll(counts));
        assertEquals(expected.getMessage(), actual.getMessage());
        assertEquals(List.of(0), receiver);
    }

    @Test
    void removalPreservesListOrderAndMultiplicityInEitherSizeOrder() {
        final List<Integer> source = IntStream.range(0, 256).map(i -> i % 101).boxed().toList();
        for (final int n : new int[] { 32, 64, 256, 8192 }) {
            final List<Integer> removals = IntStream.range(0, n).map(i -> i * 2).boxed().toList();
            final List<Integer> expected = new ArrayList<>(source);
            expected.removeAll(removals);
            final List<Integer> array = new ArrayList<>(source);
            final List<Integer> linked = new LinkedList<>(source);
            Builder.of(array).removeAll(removals);
            Builder.of(linked).removeAll(removals.toArray(Integer[]::new));
            assertEquals(expected, array);
            assertEquals(expected, linked);
        }
        final List<Integer> all = new ArrayList<>(source);
        Builder.of(all).removeAll(all);
        assertTrue(all.isEmpty());
    }

    @Test
    void intervalRemovalPreservesGapsAndDistinguishesNumericWrapperTypes() {
        final List<Number> input = new ArrayList<>();
        for (int i = -64; i < 64; i++) {
            input.addAll(List.of((byte) i, (short) i, i, (long) i, (double) i));
        }

        final List<Integer> gapped = new ArrayList<>(IntStream.range(-32, 32).boxed().toList());
        gapped.set(31, 0);
        gapped.set(7, 4);
        final List<Integer> mixed = new ArrayList<>(gapped);
        mixed.add(null);

        for (final List<? extends Number> removals : List.of(IntStream.range(-32, 32).mapToObj(i -> (byte) i).toList(),
                IntStream.range(-32, 32).mapToObj(i -> (short) i).toList(), new LinkedList<>(IntStream.rangeClosed(-32, 32).map(i -> -i).boxed().toList()),
                gapped, mixed, IntStream.range(-32, 32).mapToLong(i -> i / 2).boxed().toList())) {
            final List<Number> expected = new ArrayList<>(input);
            expected.removeAll(removals);
            final List<Number> actual = new ArrayList<>(input);
            Builder.of(actual).removeAll(removals);
            assertEquals(expected, actual);
        }
    }

    @Test
    void longRemovalHandlesBothSignedLimitsAndIndexesEitherSide() {
        final List<Long> low = IntStream.range(0, 256).mapToObj(i -> Long.MIN_VALUE + i).toList();
        final List<Long> high = IntStream.range(0, 256).mapToObj(i -> Long.MAX_VALUE - i).toList();
        final List<Long> input = new ArrayList<>(low);
        input.addAll(high);
        input.addAll(List.of(0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE));

        for (final int n : new int[] { 128, 1024 }) {
            final List<Long> sparse = IntStream.range(0, n).mapToObj(i -> (i & 1) == 0 ? Long.MIN_VALUE + i : Long.MAX_VALUE - i).toList();
            for (final List<Long> removals : List.of(low, high, sparse)) {
                final List<Long> expected = new ArrayList<>(input);
                expected.removeAll(removals);
                final List<Long> actual = new LinkedList<>(input);
                Builder.of(actual).removeAll(removals);
                assertEquals(expected, actual);
            }
        }
    }

    @Test
    void removalPreservesTheReceiversExceptionAndPartialProgressOnRejectedNulls() {
        final List<Integer> removals = List.copyOf(IntStream.range(0, 64).boxed().toList());
        final List<Integer> values = new ArrayList<>(removals);
        values.add(30, null);
        final List<Integer> expected = new ArrayList<>(values);
        assertThrows(NullPointerException.class, () -> expected.removeAll(removals));
        assertThrows(NullPointerException.class, () -> Builder.of(values).removeAll(removals));
        assertEquals(expected, values);
    }

    @Test
    void subclassesAndCustomMembershipRemainObservable() {
        final List<Integer> additions = new ArrayList<>() {
            @Override
            public boolean addAll(final Collection<? extends Integer> values) {
                final Object[] copy = values.toArray();
                copy[0] = -1;
                return super.addAll(values);
            }
        };
        final Integer[] values = { 4, 9, 10 };
        Builder.of(additions).addAll(values);
        assertEquals(List.of(4, 9, 10), additions);
        assertEquals(4, values[0]);

        final List<Integer> custom = new ArrayList<>(Collections.nCopies(100, 0)) {
            @Override
            public boolean contains(final Object value) {
                return (int) value % 2 == 0;
            }
        };
        final List<Integer> receiver = new ArrayList<>(IntStream.range(0, 100).boxed().toList());
        Builder.of(receiver).removeAll(custom);
        assertEquals(IntStream.range(0, 100).filter(i -> i % 2 == 1).boxed().toList(), receiver);
    }

    @Test
    void immutableKeysAndLiveViewsRemoveTheSameEntriesInOrder() {
        final LinkedHashMap<Integer, String> map = new LinkedHashMap<>();
        for (int i = 0; i < 100; i++) {
            map.put(i, Integer.toString(i));
        }
        Builder.of(map).removeAll(List.of(0, 1, 2, 3));
        assertEquals(96, map.size());
        Builder.of(map).removeAll(map.keySet());
        assertTrue(map.isEmpty());
    }
}
