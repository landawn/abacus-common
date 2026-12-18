package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ImmutableBulkCopyTest {

    @Test
    void ownedArrayCopiesAndBuilderBatchesDoNotRetainMutableInputs() {
        final List<Integer> items = Arrays.asList(null, 7, 2, 4, 3, 6, 1, 5, 8);
        final Integer[] array = items.toArray(Integer[]::new);
        final ImmutableList<Integer> snapshot = ImmutableList.copyOf(Arrays.asList(array));
        final ImmutableList<Integer> built = ImmutableList.<Integer> builder()
                .add(array)
                .addAll(Collections.nCopies(500, 9))
                .addAll(Iterators.repeat(10, 600))
                .build();
        Arrays.fill(array, -1);

        assertEquals(items, snapshot);
        assertEquals(items, built.subList(0, items.size()));
        assertEquals(Collections.nCopies(500, 9), built.subList(9, 509));
        assertEquals(Collections.nCopies(600, 10), built.subList(509, 1109));
        assertSame(snapshot, ImmutableList.copyOf(snapshot));

        for (final Collection<Integer> input : List.<Collection<Integer>> of(new LinkedList<>(items), new LinkedHashSet<>(items), new Multiset<>(items))) {
            final Object[] expected = input.toArray();
            final ImmutableList<Integer> copy = ImmutableList.copyOf(input);
            input.clear();
            assertArrayEquals(expected, copy.toArray());
        }
    }

    @Test
    void stableRunsAppendInEncounterOrderAndAnOverflowLeavesTheBuilderUsable() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", 255);
        source.add(null, 2);
        source.add("b", 8193);
        final List<String> expected = new ArrayList<>(List.of("first"));
        expected.addAll(Arrays.asList(source.toArray(new String[0])));
        final ImmutableList.Builder<String> builder = ImmutableList.<String> builder().add("first");
        builder.addAll(ImmutableCollection.wrap(source));
        source.clear();
        source.add("huge", Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> builder.addAll(source));
        expected.add("last");
        assertEquals(expected, builder.add("last").build());
    }

    @Test
    void untrustedCollectionsCannotMutateAnOwningSnapshot() {
        final Object[] backing = { "a", null, "b" };
        final List<Object> custom = new AbstractList<>() {
            @Override
            public Object get(final int index) {
                return backing[index];
            }

            @Override
            public int size() {
                return backing.length;
            }

            @Override
            public Object[] toArray() {
                return backing;
            }
        };

        final ImmutableList<Object> copy = ImmutableList.copyOf(custom);
        backing[0] = "changed";
        assertEquals(Arrays.asList("a", null, "b"), copy);
    }

    @Test
    void ownedSetsCanConsumeCompactRunsWhileSuppliedSetsObserveEveryInsertion() {
        final String item = new String("item");
        final ObjIterator<String> run = Iterators.repeat(item, 1_000_000);
        final ImmutableSet<String> unique = ImmutableSet.<String> builder().addAll(run).build();
        assertFalse(run.hasNext());
        assertSame(item, unique.iterator().next());

        final AtomicInteger calls = new AtomicInteger();
        final Set<String> supplied = new LinkedHashSet<>() {
            @Override
            public boolean add(final String value) {
                calls.incrementAndGet();
                return super.add(value);
            }
        };
        final ImmutableSet<String> live = ImmutableSet.builder(supplied).addAll(Iterators.repeat(item, 37)).build();
        assertEquals(37, calls.get());
        supplied.add("more");
        assertEquals(Set.of(item, "more"), live);
    }

    @Test
    void duplicateUserHashFailureLeavesTheRestOfTheRunUnconsumed() {
        final AtomicInteger calls = new AtomicInteger();
        final Object item = new Object() {
            @Override
            public int hashCode() {
                if (calls.incrementAndGet() == 2) {
                    throw new IllegalStateException();
                }
                return 1;
            }
        };
        final ObjIterator<Object> run = Iterators.repeat(item, 4);
        final ImmutableSet.Builder<Object> builder = ImmutableSet.builder();
        assertThrows(IllegalStateException.class, () -> builder.addAll(run));
        assertEquals(2, run.count());
        assertSame(item, builder.build().iterator().next());
    }

    @Test
    void borrowedListsKeepCustomBulkAddsAndRemainLive() {
        final List<Integer> sizes = new ArrayList<>();
        final List<Integer> supplied = new ArrayList<>() {
            @Override
            public boolean addAll(final Collection<? extends Integer> values) {
                sizes.add(values.size());
                return super.addAll(values);
            }
        };
        final ImmutableList<Integer> live = ImmutableList.builder(supplied).add(1, 2, 3).addAll(Collections.nCopies(500, null)).build();
        assertEquals(List.of(3, 500), sizes);
        supplied.set(0, 4);
        assertEquals(4, live.getFirst());
    }

    @Test
    void wrappedMapCopiesPreserveOrderAndDetachFromLiveBacking() {
        final LinkedHashMap<String, Integer> source = new LinkedHashMap<>(16, 0.75f, true);
        source.put("one", 1);
        source.put(null, 2);
        source.put("three", null);
        source.get("one");
        final ImmutableMap<String, Integer> live = ImmutableMap.wrap(source);
        final ImmutableMap<String, Integer> frozen = ImmutableMap.copyOf(live);
        final List<String> order = Arrays.asList(null, "three", "one");
        assertEquals(order, new ArrayList<>(source.keySet()));
        assertEquals(order, new ArrayList<>(frozen.keySet()));
        assertEquals(source, frozen);
        source.clear();
        assertEquals(0, live.size());
        assertEquals(3, frozen.size());
        assertSame(frozen, ImmutableMap.copyOf(frozen));
        assertThrows(UnsupportedOperationException.class, () -> frozen.entrySet().iterator().next().setValue(4));
    }

    @Test
    void wrappedUserMapsKeepTheirOwnEmptyChecks() {
        final IllegalStateException failure = new IllegalStateException();
        final Map<String, Integer> source = new LinkedHashMap<>() {
            private int calls;

            @Override
            public boolean isEmpty() {
                if (++calls == 2) {
                    throw failure;
                }
                return super.isEmpty();
            }
        };
        source.put("key", 1);
        final ImmutableMap<String, Integer> view = ImmutableMap.wrap(source);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> ImmutableMap.copyOf(view)));
    }

    @Test
    void bulkCopiesPreserveInverseOrderAndProtectPublicViews() {
        final BiMap<Integer, Integer> original = new BiMap<>(LinkedHashMap::new, LinkedHashMap::new);
        for (int i = 0; i < 100; i++) {
            original.put(i, (i + 1) % 100);
        }
        final Map<Integer, Integer> inverse = new LinkedHashMap<>(original.inverse());
        final BiMap<Integer, Integer> other = new BiMap<>(LinkedHashMap::new, LinkedHashMap::new);
        other.putAll(ImmutableBiMap.wrap(original));
        original.forcePutAll(original.inverse());
        assertEquals(inverse, original);
        assertEquals(other, original.inverse());
        final var iterator = other.values().iterator();
        assertEquals(1, iterator.next());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, () -> other.entrySet().iterator().next().setValue(999));
        assertEquals(100, other.size());
    }
}
