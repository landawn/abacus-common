package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IterableTraversalRegressionTest {
    @Test
    void copyingTheSameRangePreservesValidationAndObservableWrites() {
        for (final List<Integer> values : List.of(new ArrayList<>(List.of(1, 2, 3)), new LinkedList<>(List.of(1, 2, 3)))) {
            Iterables.copyInto(values, values);
            Iterables.copyInto(values, 1, values, 1, 2);
            assertEquals(List.of(1, 2, 3), values);
            assertThrows(IndexOutOfBoundsException.class, () -> Iterables.copyInto(values, 1, values, 1, 3));
        }

        final List<Integer> immutable = List.of(1, 2, 3);
        assertThrows(UnsupportedOperationException.class, () -> Iterables.copyInto(immutable, immutable));

        final List<Integer> positions = new ArrayList<>();
        final List<Integer> observed = new ArrayList<>(immutable) {
            @Override
            public Integer set(final int index, final Integer value) {
                positions.add(index);
                return super.set(index, value);
            }
        };
        Iterables.copyInto(observed, 1, observed, 1, 2);
        assertEquals(List.of(1, 2), positions);
    }

    @Test
    void repeatedSlicesFillOnlyRequestedSlotsAndRespectArrayType() {
        final String item = new String("item");
        final Collection<String> wrapped = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, item));
        final Iterables.Slice<String> slice = new Iterables.Slice<>(wrapped, Integer.MAX_VALUE - 4, Integer.MAX_VALUE - 1);
        final String[] out = new String[] { "1", "2", "3", "4", "5" };
        assertSame(out, slice.toArray(out));
        assertArrayEquals(new String[] { item, item, item, null, "5" }, out);
        assertSame(item, out[1]);
        assertArrayEquals(new Object[] { item, item, item }, slice.toArray());
        assertThrows(ArrayStoreException.class, () -> slice.toArray(new Integer[3]));

        final Iterables.Slice<String> nulls = new Iterables.Slice<>(Collections.nCopies(7, (String) null), 2, 4);
        assertSame(out, nulls.toArray(out));
        assertArrayEquals(new String[] { null, null, null, null, "5" }, out);
    }

    @Test
    void concatenationSnapshotsOnlyAtConsumptionAndKeepsCustomIteration() {
        final ArrayList<Integer> first = new ArrayList<>(List.of(1, 2));
        final Integer[] last = { 3, 4 };
        final ObjIterator<Integer> concat = Iterators.concat(first, null, List.of(), List.of(7), Arrays.asList(last));
        first.add(null);
        last[1] = 5;
        final List<Integer> out = concat.toList();
        assertEquals(Arrays.asList(1, 2, null, 7, 3, 5), out);
        assertFalse(concat.hasNext());
        first.clear();
        last[1] = 8;
        out.add(6);
        assertEquals(Arrays.asList(1, 2, null, 7, 3, 5, 6), out);

        final List<Integer> custom = new ArrayList<>(List.of(1, 2)) {
            @Override
            public int size() {
                throw new AssertionError("Must use the iterator");
            }

            @Override
            public java.util.Iterator<Integer> iterator() {
                return List.of(9, 8, 7).iterator();
            }
        };
        assertEquals(List.of(1, 9, 8, 7), Iterators.concat(List.of(1), custom).toList());
        assertEquals(6L, Iterators.flatMap(List.of(0, 1), ignored -> custom).count());
    }

    @Test
    void countInvokesEveryMapperAndCountsOnlyUnreadElements() {
        final List<Collection<Integer>> groups = Arrays.asList(List.of(1, 2, 3), null, new LinkedList<>(List.of(4, 5)),
                new java.util.ArrayDeque<>(List.of(6, 7)), new java.util.HashSet<>(List.of(8, 9)), Collections.nCopies(Integer.MAX_VALUE, 10));
        final List<Collection<Integer>> visited = new ArrayList<>();
        final ObjIterator<Integer> it = Iterators.flatMap(groups, group -> {
            visited.add(group);
            return group;
        });
        assertEquals(1, it.next());
        assertEquals(Integer.MAX_VALUE + 8L, it.count());
        assertEquals(groups, visited);
        assertFalse(it.hasNext());
    }

    @Test
    void arrayFlatMapCopiesPartialAndReusedGroupsBeforeOpeningTheNextOne() {
        final Integer[] buffer = new Integer[512];
        final ObjIterator<Integer> it = Iterators.flatmap(List.of(1, 2, 3, 4), i -> {
            if (i == 2) {
                return null;
            }
            if (i == 3) {
                return new Integer[0];
            }
            Arrays.fill(buffer, i);
            return buffer;
        });

        assertEquals(1, it.next());
        final List<Integer> out = it.toList();
        Arrays.fill(buffer, 99);
        assertEquals(Collections.nCopies(511, 1), out.subList(0, 511));
        assertEquals(Collections.nCopies(512, 4), out.subList(511, out.size()));
        assertFalse(it.hasNext());
    }
}
