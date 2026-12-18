package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IteratorBatchProgressTest {
    @Test
    void sparseMergeRetriesPendingNullHeadsAcrossExhaustedInputs() {
        final List<Iterator<Integer>> sources = new ArrayList<>();
        sources.add(Arrays.asList(null, 1, 4).iterator());
        sources.addAll(Collections.nCopies(2048, Collections.emptyIterator()));
        sources.add(Arrays.asList(null, 3, 6).iterator());
        sources.addAll(Collections.nCopies(4096, Collections.emptyIterator()));
        sources.add(Arrays.asList(null, 2, 5, 7).iterator());

        final AtomicInteger comparisons = new AtomicInteger();
        final Comparator<Integer> order = Comparator.nullsFirst(Comparator.naturalOrder());
        final ObjIterator<Integer> merged = Iterators.merge(sources, (a, b) -> {
            if (comparisons.getAndIncrement() == 1) {
                assertNull(a);
                assertNull(b);
                throw new IllegalArgumentException("retry");
            }
            return order.compare(a, b) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        });

        assertThrows(IllegalArgumentException.class, merged::next);
        assertTrue(merged.hasNext());
        assertEquals(2, comparisons.get());
        assertEquals(Arrays.asList(null, null, null, 1, 2, 3, 4, 5, 6, 7), merged.toList());
        assertFalse(merged.hasNext());
        assertThrows(NoSuchElementException.class, merged::next);
    }

    @Test
    void selectedHeadSurvivesMovementOfTheSharedSuffix() {
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, 3, 4, 5);
        final ObjIterator<Integer> view = Iterators.dropWhile(source, value -> value < 2);
        assertTrue(view.hasNext());
        assertEquals(3, source.next());
        assertEquals(List.of(2, 4, 5), view.toList());
        assertFalse(source.hasNext());
        assertFalse(view.hasNext());

        final ObjIterator<String> repeated = Iterators.repeat("v", 100_000);
        final ObjIterator<String> selected = Iterators.skipUntil(repeated, "v"::equals);
        assertEquals(70_000, Iterators.advance(selected, 70_000));
        assertEquals(9, selected.limit(9).count());
        assertEquals(29_991, selected.count());
        assertFalse(repeated.hasNext());
    }

    @Test
    void predicateFailureConsumesOnlyItsInputAndRestoresTheLimitReservation() {
        final AtomicReference<ObjIterator<Integer>> outer = new AtomicReference<>();
        final List<Integer> tested = new ArrayList<>();
        final ObjIterator<Integer> prefix = Iterators.skipUntil(ObjIterator.of(1, 2, 3, 4, 5, 6), value -> {
            tested.add(value);
            assertThrows(IllegalStateException.class, outer.get()::hasNext);
            if (value == 2) {
                throw new IllegalArgumentException("retry");
            }
            return value == 3;
        });
        outer.set(Iterators.limit(prefix, 3));
        assertThrows(IllegalArgumentException.class, outer.get()::count);
        assertEquals(3, outer.get().count());
        assertEquals(List.of(1, 2, 3), tested);
        assertEquals(6, prefix.next());
        assertFalse(prefix.hasNext());
    }

    @Test
    void distinctRemembersKeysAcrossRewindsAndFalseProbes() {
        final Integer[] values = { 1, 3, 2 };
        final ObjListIterator<Integer> cursor = ObjListIterator.of(values);
        final ObjIterator<Integer> distinct = Iterators.distinctBy(ImmutableListIterator.of(cursor), i -> i % 3);
        assertEquals(List.of(1, 3, 2), distinct.toList());
        assertFalse(distinct.hasNext());
        cursor.previous();
        values[2] = 5;
        assertFalse(distinct.hasNext());
        cursor.previous();
        values[2] = -1;
        assertEquals(-1, distinct.next());
        assertFalse(distinct.hasNext());

        final ObjIterator<Integer> filtered = Iterators.filter(ObjIterator.of(cursor), i -> i == 9);
        assertFalse(filtered.hasNext());
        cursor.previous();
        values[2] = 9;
        assertEquals(9, filtered.next());
    }

    @Test
    void concatDetachesLargeListsAndRetainsCompactNulls() {
        final List<Integer> input = new ArrayList<>(IntStream.range(0, 10_001).boxed().toList());
        final ObjIterator<Integer> concatenated = Iterators.concat(List.of(-1), input, Collections.nCopies(8193, null), List.of(-2));
        input.set(0, 100);
        final List<Integer> result = concatenated.toList();
        assertEquals(input, result.subList(1, 10_002));
        input.clear();
        assertEquals(100, result.get(1));
        assertEquals(10_000, result.get(10_001));
        assertEquals(Collections.nCopies(8193, null), result.subList(10_002, result.size() - 1));
        assertEquals(-2, result.getLast());
        assertFalse(concatenated.hasNext());
    }

    @Test
    void advancingCompactGroupsReservesOnePositionWhileCallingTheMapper() {
        final AtomicReference<ObjIterator<Integer>> bound = new AtomicReference<>();
        final List<Integer> opened = new ArrayList<>();
        final ObjIterator<Integer> flat = Iterators.flatMap(List.of(1, 2, 3), value -> {
            opened.add(value);
            if (value == 2) {
                assertThrows(IllegalStateException.class, bound.get()::hasNext);
            }
            return Collections.nCopies(value == 2 ? Integer.MAX_VALUE : 3, value);
        });
        bound.set(flat.limit(7));
        assertEquals(7, Iterators.advance(bound.get(), 7));
        assertFalse(bound.get().hasNext());
        assertEquals(List.of(1, 2), opened);
        assertEquals(Integer.MAX_VALUE - 5L, Iterators.advance(flat, Integer.MAX_VALUE - 5L));
        assertEquals(2, flat.next());
        assertEquals(List.of(3, 3, 3), flat.toList());
        assertEquals(List.of(1, 2, 3), opened);
    }

    @Test
    void openedCompactGroupsDrainOnlyTheirRemainingValues() {
        final List<Integer> mapped = new ArrayList<>();
        final ObjIterator<Integer> flat = Iterators.flatMap(List.of(7, 8), value -> {
            mapped.add(value);
            return Collections.nCopies(65_536, value);
        });
        assertTrue(flat.hasNext());
        assertEquals(7, flat.next());
        final List<Integer> result = flat.toList();
        assertEquals(Collections.nCopies(65_535, 7), result.subList(0, 65_535));
        assertEquals(Collections.nCopies(65_536, 8), result.subList(65_535, result.size()));
        assertEquals(List.of(7, 8), mapped);
        assertFalse(flat.hasNext());

        final ObjIterator<Integer> oversized = Iterators.flatMap(List.of(42), value -> Collections.nCopies(Integer.MAX_VALUE, value));
        assertTrue(oversized.hasNext());
        assertThrows(ArithmeticException.class, oversized::toList);
        assertThrows(ArithmeticException.class, oversized::toList);
        assertEquals(42, oversized.next());
        assertEquals(Integer.MAX_VALUE - 1L, oversized.count());
        assertFalse(oversized.hasNext());
    }

    @Test
    void repeatedGroupsKeepTheirSizeThroughLimitsAndConcatenation() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIterator<Integer> flat = Iterators.flatMap(List.of(3, 4), value -> {
            calls.incrementAndGet();
            return value == 3 ? Collections.nCopies(Integer.MAX_VALUE, value) : List.of(value);
        });
        final ObjIterator<Integer> limited = flat.limit(Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, limited::toList);
        assertEquals(1, calls.get());
        assertEquals(3, limited.next());
        assertEquals(Integer.MAX_VALUE - 1L, limited.count());
        assertEquals(1, calls.get());
        assertEquals(4, flat.next());
        assertEquals(2, calls.get());

        final ObjIterator<Integer> suffix = Iterators.dropWhile(Collections.nCopies(Integer.MAX_VALUE, 7), value -> false);
        final ObjIterator<Integer> joined = Iterators.concat(suffix, ObjIterator.just(9));
        assertThrows(ArithmeticException.class, joined::toList);
        assertEquals(7, joined.next());
        assertEquals(Integer.MAX_VALUE - 1L, Iterators.advance(joined, Integer.MAX_VALUE - 1L));
        assertEquals(9, joined.next());
        assertFalse(joined.hasNext());
    }

    @Test
    void mappedNestedTupleLimitsConsumeOnlyTheFailedRowAndRespectTheirTails() {
        final List<Integer> input = List.of(1, 2, 3, 4);
        final List<Integer> tail = List.of(9);
        final BiIterator<Integer, Integer> pairs = BiIterator.zip(input, input);
        final ObjIterator<Integer> bi = Iterators.concat(Iterators.concat(pairs).limit(3), BiIterator.zip(tail, tail)).map((a, b) -> {
            if (a == 2) {
                throw new IllegalStateException();
            }
            return a + b;
        });
        assertEquals(2, bi.next());
        assertThrows(IllegalStateException.class, bi::next);
        assertEquals(List.of(6, 18), bi.toList());
        assertEquals(List.of(8), pairs.map(Integer::sum).toList());

        final TriIterator<Integer, Integer, Integer> triples = TriIterator.zip(input, input, input);
        final ObjIterator<Integer> tri = Iterators.concat(Iterators.concat(triples).limit(3), TriIterator.zip(tail, tail, tail)).map((a, b, c) -> {
            if (b == 2) {
                throw new IllegalStateException();
            }
            return a + b + c;
        });
        assertEquals(3, tri.next());
        assertThrows(IllegalStateException.class, tri::next);
        assertEquals(List.of(9, 27), tri.toList());
        assertEquals(List.of(12), triples.map((a, b, c) -> a + b + c).toList());
    }

    @Test
    void joinedArraysAndMappedConsumersResumeAfterPartialReads() {
        final IntIterator ints = Iterators.concat(new int[] { 1, 2 }, new int[0], new int[] { 3, 4 });
        assertEquals(1, ints.nextInt());
        assertEquals(IntList.of(2, 3, 4), ints.toList());
        assertFalse(ints.hasNext());
        final ObjIterator<Integer> mapped = Iterators.map(List.of(1, 2, 3), x -> x + 1).map(x -> x * 2);
        final List<Integer> seen = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> mapped.foreachRemaining(value -> {
            seen.add(value);
            if (value == 6) {
                throw new IllegalStateException();
            }
        }));
        assertEquals(List.of(4, 6), seen);
        assertEquals(List.of(8), mapped.toList());
    }

    @Test
    void bufferedHeadAndResolvedSuffixAdvanceTogetherAfterExternalMovement() {
        final ObjIterator<Integer> input = Iterators.repeat(8, Long.MAX_VALUE);
        final ObjIterator<Integer> selected = Iterators.skipUntil(input.limit(Long.MAX_VALUE), value -> true);
        assertTrue(selected.hasNext());
        assertEquals(8, input.next());
        assertEquals(Long.MAX_VALUE - 1, selected.repeatedPrefixSize());
        assertEquals(Math.ceilDiv(Long.MAX_VALUE - 1, 7L), N.split(selected, 7).count());
        assertFalse(input.hasNext());
    }

    @Test
    void mappingResumesAfterFailuresAndCountsCallsOnCompactInputs() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIterator<String> mapped = Iterators.map(Iterators.repeat("v", 10_000), value -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalArgumentException("retry");
            }
            return value;
        });
        assertThrows(IllegalArgumentException.class, mapped::toList);
        assertEquals(Collections.nCopies(9999, "v"), mapped.toList());
        assertEquals(10_000, calls.get());

        final List<Integer> block = new ArrayList<>(IntStream.range(0, 4900).boxed().toList());
        final ObjIterator<Integer> flat = Iterators.flatMap(List.of(1, 2, 3, 4, 5), value -> switch (value) {
            case 1, 3 -> block;
            case 2 -> throw new IllegalStateException("retry");
            case 4 -> Collections.nCopies(1024, null);
            default -> List.of(-1);
        });
        assertThrows(IllegalStateException.class, flat::toList);
        final List<Integer> result = flat.toList();
        assertEquals(block, result.subList(0, block.size()));
        assertEquals(Collections.nCopies(1024, null), result.subList(block.size(), result.size() - 1));
        assertEquals(-1, result.getLast());
        assertFalse(flat.hasNext());
    }
}
