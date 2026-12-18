package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class NCollectionCardinalityTest extends TestBase {

    // Stop a regression before traversing a run containing billions of equal elements.
    private static final class CountedKey {
        private int hashCalls;

        @Override
        public int hashCode() {
            if (++hashCalls > 100) {
                throw new AssertionError("Occurrence operations must process a repeated key as a run");
            }
            return 37;
        }
    }

    @Test
    void readOnlyOccurrencesStayCompactDuringSetOperations() {
        final Multiset<Integer> counts = new Multiset<>();
        final ImmutableCollection<Integer> view = ImmutableCollection.wrap(counts);
        final ImmutableCollection<Integer> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, 7));
        counts.add(7, Integer.MAX_VALUE);
        counts.add(8);

        for (final ImmutableCollection<Integer> input : List.of(view, copies)) {
            final Set<Integer> expected = input == view ? Set.of(7, 8) : Set.of(7);
            final Set<Integer> target = new HashSet<>(List.of(7, 8, 9));
            assertTrue(N.removeAll(target, input));
            assertEquals(input == view ? Set.of(9) : Set.of(8, 9), target);
            target.clear();
            assertTrue(N.addAll(target, input));
            assertEquals(expected, target);
            assertEquals(expected, N.newHashSet(input));
            assertTrue(N.containsAll(target, input));
            final List<Integer> list = new ArrayList<>();
            assertThrows(ArithmeticException.class, () -> N.addAll(list, input));
            assertThrows(ArithmeticException.class, () -> N.insertAll(list, 0, input));
            assertTrue(list.isEmpty());
        }
    }

    @Test
    void customReceiversCannotModifyWrappedKeysOrLoseRepeatedProbes() {
        final Multiset<String> counts = Multiset.of("x", "x");
        final ImmutableCollection<String> values = ImmutableCollection.wrap(counts);
        final List<String> probes = new ArrayList<>();
        final Collection<String> sink = new HashSet<>() {
            @Override
            public boolean containsAll(final Collection<?> keys) {
                assertThrows(UnsupportedOperationException.class, keys::clear);
                return super.containsAll(keys);
            }

            @Override
            public boolean remove(final Object key) {
                probes.add((String) key);
                counts.clear(); // All counts must already have been captured before the first callback.
                return super.remove(key);
            }
        };
        sink.add("x");
        sink.add("other");
        assertTrue(N.containsAll(sink, values));
        assertEquals(2, counts.size());
        assertTrue(N.removeAll(sink, values));
        assertFalse(N.removeAll(sink, ImmutableCollection.wrap(Collections.nCopies(3, "y"))));
        assertEquals(List.of("x", "x", "y", "y", "y"), probes);
    }

    @Test
    void aSpecializedReadOnlyViewStillSuppliesItsOwnContents() {
        final ImmutableCollection<Integer> custom = new ImmutableCollection<Integer>(Collections.nCopies(3, 5)) {
            @Override
            public ObjIterator<Integer> iterator() {
                return ObjIterator.of(1, 2, 3);
            }

            @Override
            public Object[] toArray() {
                return new Object[] { 1, 2, 3 };
            }
        };
        final Set<Integer> target = new HashSet<>(List.of(1, 2, 3, 5));
        assertTrue(N.removeAll(target, custom));
        assertEquals(Set.of(5), target);
        assertEquals(Set.of(1, 2, 3), N.newHashSet(custom));
        assertEquals(List.of(1, 2, 3), Iterators.distinct(custom).toList());
        assertEquals(List.of(1, 2, 3), Iterators.skipNulls(custom).toList());
        final Multiset<Integer> counts = Multiset.of(1, 2, 3, 5);
        assertTrue(counts.removeOccurrences(custom, 1));
        assertEquals(Multiset.of(5), counts);
    }

    @Test
    void wrappedCopiesKeepTheirCompactIteratorViews() {
        final CountedKey key = new CountedKey();
        final ImmutableCollection<CountedKey> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, key));
        assertEquals(List.of(key), Iterators.distinct(copies).toList());
        final ObjIterator<CountedKey> nonNull = Iterators.skipNulls(copies);
        assertEquals(Integer.MAX_VALUE, nonNull.repeatedPrefixSize());
        assertEquals(Integer.MAX_VALUE, nonNull.count());

        final ImmutableCollection<String> nulls = ImmutableCollection.wrap(Collections.nCopies(10, null));
        assertEquals(Collections.singletonList(null), Iterators.distinct(nulls).toList());
        assertFalse(Iterators.skipNulls(nulls).hasNext());
    }

    @Test
    void filtersSkipOnlyRunsThatCannotCallUserCode() {
        for (final boolean latch : new boolean[] { true, false }) {
            final ObjIterator<String> repeated = cappedReads(Iterators.concat(Iterators.repeat("a", Long.MAX_VALUE), Iterators.repeat("b", Long.MAX_VALUE)));
            final ObjIterator<String> distinct = latch ? repeated.distinct() : Iterators.distinct(repeated);
            assertEquals("a", distinct.next());
            assertEquals("a", repeated.next()); // The first result must not drain a shared cursor.
            final List<String> output = new ArrayList<>();
            distinct.forEachRemaining(output::add);
            assertEquals(List.of("b"), output);
            assertFalse(repeated.hasNext());

            final ObjIterator<Integer> input = cappedReads(
                    Iterators.concat(Iterators.repeat((Integer) null, Long.MAX_VALUE), Iterators.repeat(7, Long.MAX_VALUE)));
            final ObjIterator<Integer> filtered = latch ? input.skipNulls() : Iterators.skipNulls(input);
            assertTrue(filtered.hasNext());
            assertEquals(7, input.next());
            assertEquals(6, Iterators.advance(filtered, 6));
            assertEquals(Long.MAX_VALUE - 7, filtered.count());
            assertFalse(input.hasNext());

            final AtomicInteger calls = new AtomicInteger();
            final ObjIterator<Integer> values = Iterators.repeat(5, 4);
            final Function<Integer, Integer> extractor = ignored -> calls.incrementAndGet();
            final ObjIterator<Integer> keys = latch ? values.distinctBy(extractor) : Iterators.distinctBy(values, extractor);
            assertEquals(Collections.nCopies(4, 5), keys.toList());
            assertEquals(4, calls.get());

            final CountedKey key = new CountedKey();
            final ObjIterator<CountedKey> items = Iterators.repeat(key, 7);
            assertEquals(1, (latch ? items.distinct() : Iterators.distinct(items)).count());
            assertEquals(7, key.hashCalls);
        }
    }

    @Test
    void readOnlyAndDirectMultisetsFeedOneCandidatePerKeyToDistinct() {
        final CountedKey key = new CountedKey();
        final Multiset<CountedKey> counts = new Multiset<>();
        counts.add(key, Integer.MAX_VALUE);

        final ImmutableCollection<CountedKey> wrapper = ImmutableCollection.wrap(counts);
        assertEquals(List.of(key), N.distinct(wrapper));
        assertEquals(List.of(key), Iterators.distinct(wrapper).toList());
        assertEquals(List.of(key), Iterators.distinct(counts).toList());

        final Multiset<String> identity = new Multiset<>(java.util.IdentityHashMap.class);
        identity.add(new String("a"), Integer.MAX_VALUE);
        identity.add(new String("a"), Integer.MAX_VALUE);
        assertEquals(2, identity.elementSet().size());
        assertEquals(List.of("a"), Iterators.distinct(identity).toList());
        assertEquals(List.of("a"), N.distinct(ImmutableCollection.wrap(identity)));
    }

    @Test
    void skipNullsCountsBufferedValuesAndChecksOverflow() {
        final ObjIterator<Integer> input = cappedReads(Iterators.repeat(2, Long.MAX_VALUE));
        final ObjIterator<Integer> nonNulls = input.skipNulls();
        assertTrue(nonNulls.hasNext());
        assertEquals(Long.MAX_VALUE, nonNulls.count());
        assertFalse(input.hasNext());
        assertFalse(nonNulls.hasNext());

        final ObjIterator<Integer> overflowing = cappedReads(Iterators.concat(Iterators.repeat(3, Long.MAX_VALUE), ObjIterator.just(4)));
        assertThrows(ArithmeticException.class, () -> Iterators.skipNulls(overflowing).count());
    }

    @Test
    void skipNullsSizesOnlyTheCurrentRemainderOfASharedRepeatedSource() {
        for (final boolean latch : new boolean[] { true, false }) {
            final ObjIterator<Integer> source = Iterators.repeat(7, Long.MAX_VALUE);
            final ObjIterator<Integer> filtered = latch ? source.skipNulls() : Iterators.skipNulls(source);
            assertTrue(filtered.hasNext());
            assertEquals(Long.MAX_VALUE, filtered.repeatedPrefixSize());
            assertThrows(ArithmeticException.class, filtered::toList);
            assertEquals(Long.MAX_VALUE - 4, Iterators.advance(source, Long.MAX_VALUE - 4));
            assertEquals(List.of(7, 7, 7, 7), filtered.toList());

            final ObjIterator<Integer> mixed = Iterators.concat(Iterators.repeat(1, 3), Iterators.repeat(2, 3));
            final ObjIterator<Integer> view = latch ? mixed.skipNulls() : Iterators.skipNulls(mixed);
            assertTrue(view.hasNext());
            assertEquals(2, Iterators.advance(mixed, 2));
            assertEquals(List.of(1, 2, 2, 2), view.toList());
        }
    }

    @Test
    void multisetFactorySkipsRepeatedScalarsButConsumesTheOverflowingItem() {
        final ObjIterator<Integer> source = cappedReads(Iterators.repeat(3, Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, Multiset.create(source).getCount(3));
        assertFalse(source.hasNext());

        final ObjIterator<Integer> tooMany = cappedReads(Iterators.repeat(3, (long) Integer.MAX_VALUE + 19));
        assertThrows(IllegalArgumentException.class, () -> Multiset.create(tooMany));
        assertEquals(18, tooMany.count());
    }

    @Test
    void wrappedCountsMatchTheUnderlyingCollectionForFrequencyQueries() {
        final CountedKey first = new CountedKey();
        final CountedKey other = new CountedKey();
        final Multiset<CountedKey> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(first, Integer.MAX_VALUE);
        counts.add(other, 2);
        final ImmutableCollection<CountedKey> view = ImmutableCollection.wrap(counts);
        final ImmutableCollection<CountedKey> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, first));

        assertEquals(Integer.MAX_VALUE, N.frequency(view, first));
        assertEquals(2, N.frequency(view, other));
        assertEquals(0, N.frequency(copies, other));
        assertEquals(Map.of(first, Integer.MAX_VALUE, other, 2), N.frequencyMap(view));
        assertEquals(Map.of(first, Integer.MAX_VALUE, other, 2), N.frequencyMap(view, LinkedHashMap::new));
        assertEquals(Map.of(first, Integer.MAX_VALUE), N.frequencyMap(copies));
        assertEquals(List.of(other, other), N.difference(view, copies));
        assertEquals(List.of(other, other), N.symmetricDifference(copies, view));
        assertTrue(N.isSubCollection(copies, view));
        assertTrue(N.isProperSubCollection(copies, view));
        assertThrows(ArithmeticException.class, () -> N.intersection(view, copies));
    }

    @Test
    void provisionalWinnersDoNotExpandBeforeTheFinalComparison() {
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(3, Integer.MAX_VALUE);
        counts.add(1);
        counts.add(5);
        assertEquals(List.of(1), N.minAll(counts.iterator()));
        assertEquals(List.of(5), N.maxAll(counts.iterator()));
        assertEquals(Pair.of(1, 5), N.minMax(counts.iterator()));

        final ObjIterator<Integer> huge = Iterators.repeat(3, Long.MAX_VALUE);
        final ObjIterator<Integer> input = Iterators.concat(ObjIterator.just(3), huge.limit(15), huge, ObjIterator.just(5));
        assertEquals(List.of(5), N.maxAll(input));
        assertFalse(huge.hasNext());
        assertFalse(input.hasNext());

        final ObjIterator<Integer> ties = Iterators.concat(Iterators.repeat(3, 1_500_000_000), ObjIterator.just(5), Iterators.repeat(3, 1_500_000_000));
        assertThrows(ArithmeticException.class, () -> N.minAll(ties));
        assertFalse(ties.hasNext());
        final ObjIterator<Integer> all = Iterators.concat(Iterators.repeat(3, Long.MAX_VALUE), ObjIterator.just(3));
        assertThrows(ArithmeticException.class, () -> N.maxAll(all));
        assertFalse(all.hasNext());
    }

    @Test
    void mixedWinningRunsRetainEveryTiedReferenceInOrder() {
        final String first = new String("first");
        final String second = new String("first");
        final String last = new String("first");
        final ObjIterator<String> input = Iterators.concat(Iterators.repeat("later", Long.MAX_VALUE), ObjIterator.just(first), Iterators.repeat(second, 320),
                ObjIterator.just("later"), Iterators.repeat(first, 192), ObjIterator.just(last));
        final List<String> result = N.minAll(input);
        assertEquals(514, result.size());
        assertSame(first, result.getFirst());
        assertSame(second, result.get(1));
        assertSame(second, result.get(320));
        assertSame(first, result.get(321));
        assertSame(first, result.get(512));
        assertSame(last, result.getLast());
        result.clear();

        final AtomicInteger calls = new AtomicInteger();
        final ObjIterator<String> counted = Iterators.concat(Iterators.repeat(first, 512), Iterators.repeat(second, 321));
        final List<String> custom = N.maxAll(counted, (a, b) -> {
            calls.incrementAndGet();
            return 0;
        });
        assertEquals(832, calls.get());
        assertEquals(833, custom.size());
        assertSame(first, custom.get(511));
        assertSame(second, custom.get(512));
    }

    @Test
    void mixedExtremaKeepNullShortcutsAndFailurePositions() {
        final ObjIterator<Integer> nulls = Iterators.repeat(null, Long.MAX_VALUE);
        final ObjIterator<Integer> input = Iterators.concat(ObjIterator.just(4), nulls, ObjIterator.just(1));
        assertNull(N.min(input, Comparators.nullsFirst()));
        assertNull(Iterables.max(input, Comparators.nullsLast()).get());
        assertEquals(Long.MAX_VALUE - 3, nulls.count());
        assertEquals(1, input.next());

        final ObjIterator<Integer> repeated = Iterators.repeat(null, Long.MAX_VALUE);
        final ObjIterator<Integer> source = Iterators.concat(ObjIterator.just(7), repeated, ObjIterator.just(5));
        assertThrows(NullPointerException.class, () -> N.minMax(source, Comparator.naturalOrder()));
        assertEquals(Pair.of(5, 5), N.minMax(source));
        assertFalse(repeated.hasNext());

        final ObjIterator<Double> mixed = Iterators.concat(Iterators.repeat(0d, Long.MAX_VALUE), Iterators.repeat(-0d, Long.MAX_VALUE),
                Iterators.repeat(Double.NaN, Long.MAX_VALUE));
        assertEquals(Pair.of(Double.NaN, -0d), N.minMax(mixed, Comparator.reverseOrder()));
    }

    @Test
    void mixedLookupsCheckOnlyTheMatchingIndexAndCountForOverflow() {
        final ObjIterator<String> first = Iterators.repeat("a", Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, Iterators.indexOf(Iterators.concat(first, ObjIterator.just("b")), "b"));
        assertFalse(first.hasNext());

        final ObjIterator<String> input = Iterators.concat(Iterators.repeat("a", Long.MAX_VALUE), Iterators.repeat("c", Long.MAX_VALUE),
                ObjIterator.of("b", "tail"));
        assertThrows(ArithmeticException.class, () -> Iterators.indexOf(input, "b"));
        assertEquals("tail", input.next());
        assertEquals(-1, Iterators.indexOf(Iterators.concat(Iterators.repeat("a", Long.MAX_VALUE), Iterators.repeat("a", Long.MAX_VALUE)), "b"));

        final ObjIterator<Integer> excess = Iterators.repeat(3, 13);
        final ObjIterator<Integer> all = Iterators.concat(Iterators.repeat(3, Long.MAX_VALUE - 9), ObjIterator.just(1), excess);
        assertThrows(ArithmeticException.class, () -> Iterators.frequency(all, 3));
        assertEquals(3, excess.count());

        final ObjIterator<Integer> shared = Iterators.repeat(3, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, Iterators.frequency(Iterators.concat(shared.limit(4), shared, shared), 3));
        final ObjIterator<String> repeated = Iterators.repeat("same", Long.MAX_VALUE);
        assertEquals(List.of("a", "same", "b"), N.distinct(Iterators.concat(ObjIterator.just("a"), repeated, ObjIterator.just("b"))));
        assertFalse(repeated.hasNext());
    }

    @Test
    void mixedFrequencyMapsStopOnTheFirstExcessValue() {
        final ObjIterator<Integer> input = Iterators.concat(Iterators.repeat(1, Integer.MAX_VALUE - 4), ObjIterator.just(3), Iterators.repeat(1, 4));
        assertEquals(java.util.Map.of(1, Integer.MAX_VALUE, 3, 1), N.frequencyMap(input));
        final ObjIterator<Integer> excess = Iterators.repeat(1, Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(Iterators.concat(ObjIterator.just(1), excess)));
        assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE, excess.count());

        final ObjIterator<Integer> tail = Iterators.repeat(1, 7);
        final ObjIterator<Integer> values = Iterators.concat(Iterators.repeat(1, Integer.MAX_VALUE - 2), ObjIterator.just(2), tail);
        final LinkedHashMap<Integer, Integer> target = new LinkedHashMap<>();
        final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(values, () -> target));
        assertTrue(error.getMessage().contains("occurrencesToAdd=1"));
        assertTrue(target.isEmpty());
        assertEquals(4, tail.count());
    }

    @Test
    void callbacksMayAdvanceTheActiveRunWithoutLosingTheFollowingInput() {
        class Key {
            private Runnable advance;

            private void advanceOnce() {
                if (advance != null) {
                    final Runnable action = advance;
                    advance = null;
                    action.run();
                }
            }

            @Override
            public boolean equals(final Object other) {
                advanceOnce();
                return other instanceof Key;
            }

            @Override
            public int hashCode() {
                advanceOnce();
                return 1;
            }
        }

        final Key key = new Key();
        for (int operation = 0; operation < 5; operation++) {
            final ObjIterator<Key> child = Iterators.repeat(key, 12);
            final ObjIterator<Object> combined = Iterators.concat(child, ObjIterator.just("tail"));
            key.advance = child::next;
            switch (operation) {
                case 0 -> assertEquals(11, Iterators.frequency(combined, new Key()));
                case 1 -> assertEquals(11, Iterators.indexOf(combined, "tail"));
                case 2 -> assertEquals(List.of(key, "tail"), N.distinct(combined));
                case 3 -> assertEquals(11, N.frequencyMap(combined).get(key));
                default -> assertEquals(11, N.frequencyMap(combined, LinkedHashMap::new).get(key));
            }
            assertFalse(combined.hasNext());
        }
    }

    @Test
    void repeatedElementAndCyclePrefixesRespectBoundsAndSharedInputs() {
        final ObjIterator<String> values = Iterators.repeatElements(List.of("a", "b"), Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, Iterators.indexOf(values, "b"));
        assertEquals(Long.MAX_VALUE - 1, values.count());

        final ObjIterator<Integer> distributed = Iterators.repeatElementsToSize(List.of(1, 2), Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE / 2 + 1, Iterators.frequency(distributed, 1));
        assertFalse(distributed.hasNext());
        assertEquals(List.of(4, 5), N.distinct(Iterators.repeatElements(List.of(4, 5), Long.MAX_VALUE)));

        final ObjIterator<Integer> copies = Iterators.repeatElements(Collections.nCopies(2, 3), Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, Iterators.frequency(copies.limit(Long.MAX_VALUE), 3));
        assertEquals(Long.MAX_VALUE, Iterators.frequency(copies, 3));
        assertFalse(copies.hasNext());

        final ObjIterator<Integer> finite = Iterators.cycle(Collections.nCopies(3, 4), Long.MAX_VALUE / 3 + 1);
        assertEquals(2, Iterators.advance(finite, 2));
        assertEquals(Long.MAX_VALUE, Iterators.frequency(finite, 4));
        assertFalse(finite.hasNext());

        final ObjIterator<Integer> unbounded = Iterators.cycle(7);
        assertEquals(List.of(7), N.distinct(unbounded.limit(Long.MAX_VALUE)));
        assertEquals(7, unbounded.next());
        assertEquals(List.of(8), N.distinct(Iterators.cycleToSize(List.of(8), Long.MAX_VALUE)));
    }

    @Test
    void compactDistinctAndIndexLookupsUseTheWholeRun() {
        final CountedKey first = new CountedKey();
        final List<CountedKey> copies = Collections.nCopies(Integer.MAX_VALUE, first);
        final List<CountedKey> reverse = ImmutableList.wrap(copies).reversed();
        for (final List<CountedKey> values : List.of(copies, reverse)) {
            final List<CountedKey> result = N.distinct(values);
            assertSame(first, result.getFirst());
            assertEquals(1, result.size());
            result.add(null);
            assertEquals(List.of(first), N.distinct(values, 5, Integer.MAX_VALUE));
            assertTrue(N.distinct(values, Integer.MAX_VALUE, Integer.MAX_VALUE).isEmpty());

            assertEquals(Integer.MAX_VALUE - 1, N.indexOf(values, first, Integer.MAX_VALUE - 1));
            assertEquals(-1, N.indexOf(values, first, Integer.MAX_VALUE));
            assertEquals(-1, N.indexOf(values, new CountedKey()));
            assertEquals(Integer.MAX_VALUE - 1, N.lastIndexOf(values, first));
            assertEquals(8, N.lastIndexOf(values, first, 8));
            assertEquals(-1, N.lastIndexOf(values, new CountedKey()));
            assertArrayEquals(new int[] { Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1 }, N.indicesOfAll(values, first, Integer.MAX_VALUE - 2));
            assertArrayEquals(new int[0], N.indicesOfAll(values, first, Integer.MAX_VALUE));
            assertArrayEquals(new int[0], N.indicesOfAll(values, new CountedKey()));
            assertThrows(ArithmeticException.class, () -> N.indicesOfAll(values, first, -10));
        }

        final ObjIterator<CountedKey> source = Iterators.repeat(first, Long.MAX_VALUE);
        assertEquals(List.of(first), N.distinct(source.skip(3)));
        assertFalse(source.hasNext());
        assertEquals(Collections.singletonList(null), N.distinct(Iterators.repeat(null, Long.MAX_VALUE)));

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Collections.nCopies(4, first), N.distinctBy(Iterators.repeat(first, 4), ignored -> calls.incrementAndGet()));
        assertEquals(4, calls.get());
    }

    @Test
    void repeatedDistinctConsumesOnlyTheFailingFirstValue() {
        final IllegalStateException failure = new IllegalStateException("hash");
        final Object key = new Object() {
            @Override
            public int hashCode() {
                throw failure;
            }
        };
        final ObjIterator<Object> source = Iterators.repeat(key, 12);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.distinct(source)));
        assertEquals(11, source.count());
    }

    @Test
    void distinctAndIndexLookupsRespectChangesFromEqualityAndHashing() {
        class RewindingKey {
            private ObjListIterator<RewindingKey> cursor;
            private boolean first = true;

            @Override
            public int hashCode() {
                if (first) {
                    first = false;
                    cursor.previous();
                }
                return 41;
            }

            @Override
            public boolean equals(final Object other) {
                hashCode();
                return this == other;
            }
        }

        final RewindingKey key = new RewindingKey();
        final List<RewindingKey> copies = Collections.nCopies(7, key);
        key.cursor = ObjListIterator.of(copies);
        assertEquals(List.of(key), N.distinct(key.cursor));
        assertFalse(key.cursor.hasNext());

        key.first = true;
        key.cursor = ObjListIterator.of(copies);
        assertEquals(-1, Iterators.indexOf(key.cursor, new Object(), 2));
        assertFalse(key.cursor.hasNext());
    }

    @Test
    void repeatedIndexLookupKeepsMatchAndFailurePositions() {
        final ObjIterator<String> source = Iterators.repeat("a", Long.MAX_VALUE);
        assertEquals(7, Iterators.indexOf(source, "a", 7));
        assertEquals(-1, Iterators.indexOf(source, "b"));
        assertFalse(source.hasNext());

        final ObjIterator<String> parent = Iterators.repeat("x", Long.MAX_VALUE);
        assertEquals(-1, N.indexOf(parent.skip(3).limit(9), null));
        assertEquals(Long.MAX_VALUE - 12, parent.count());

        final IllegalStateException failure = new IllegalStateException("equals");
        final Object key = new Object() {
            @Override
            public boolean equals(final Object other) {
                throw failure;
            }

            @Override
            public int hashCode() {
                return 1;
            }
        };
        final ObjIterator<Object> inputs = Iterators.repeat(key, 20);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> Iterators.indexOf(inputs, new Object(), 3)));
        assertEquals(16, inputs.count());
    }

    @Test
    void compactExtremaKeepWinnerIdentityAndCheckOutputBounds() {
        final String winner = new String("winner");
        final List<String> copies = Collections.nCopies(Integer.MAX_VALUE, winner);
        final List<String> reverse = ImmutableList.wrap(copies).reversed();
        assertSame(winner, N.min(copies));
        assertSame(winner, N.max(reverse));
        assertSame(winner, N.min(copies, 5, Integer.MAX_VALUE, Comparator.naturalOrder()));
        assertSame(winner, N.max(reverse, 7, Integer.MAX_VALUE, Comparators.reverseOrder()));
        assertSame(winner, Iterables.min(reverse).get());
        assertSame(winner, Iterables.max(copies).get());
        assertEquals(Pair.of(winner, winner), N.minMax(reverse));
        assertEquals(Pair.of(winner, winner), Iterables.minMax(copies, Comparator.reverseOrder()).get());
        assertThrows(ArithmeticException.class, () -> N.indicesOfMin(reverse));
        assertThrows(ArithmeticException.class, () -> N.indicesOfMax(copies));
        assertThrows(ArithmeticException.class, () -> N.minAll(reverse));
        assertThrows(ArithmeticException.class, () -> N.maxAll(copies));
        assertArrayEquals(new int[] { 0, 1, 2 }, N.indicesOfMin(copies.subList(0, 3)));
        assertArrayEquals(new int[] { 0, 1, 2 }, N.indicesOfMax(copies.subList(0, 3)));

        final List<String> ties = N.minAll(Iterators.repeat(winner, 1024));
        assertEquals(Collections.nCopies(1024, winner), ties);
        assertSame(winner, ties.getLast());
        ties.clear();
        final ObjIterator<String> huge = Iterators.repeat(winner, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.maxAll(huge));
        assertEquals(Long.MAX_VALUE - 1, huge.count());

        final ObjIterator<Double> zeros = Iterators.repeat(-0.0d, Long.MAX_VALUE);
        assertEquals(-0.0d, N.min(zeros));
        assertFalse(zeros.hasNext());
        final ObjIterator<Double> nans = Iterators.repeat(Double.NaN, Long.MAX_VALUE);
        assertTrue(Iterables.max(nans).get().isNaN());
        assertFalse(nans.hasNext());
        assertEquals(Pair.of(winner, winner), N.minMax(Iterators.repeat(winner, Long.MAX_VALUE)));
        assertEquals(Pair.of(winner, winner), N.minMax(Iterators.repeat(winner, Long.MAX_VALUE), Comparator.reverseOrder()));
    }

    @Test
    void compactExtremaPreserveNullRulesAndEarlyCursorPosition() {
        final List<Integer> nulls = Collections.nCopies(Integer.MAX_VALUE, null);
        assertNull(N.max(nulls));
        assertNull(Iterables.min(nulls).get());
        assertEquals(Pair.of(null, null), Iterables.minMax(nulls).get());
        assertThrows(ArithmeticException.class, () -> N.minAll(nulls));
        assertThrows(NullPointerException.class, () -> N.maxAll(nulls, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> N.indicesOfMin(nulls, Comparator.reverseOrder()));
        assertThrows(NullPointerException.class, () -> N.minMax(nulls, Comparator.naturalOrder()));

        final ObjIterator<Integer> source = Iterators.repeat(null, Long.MAX_VALUE);
        assertNull(N.min(source, Comparators.nullsFirst()));
        assertNull(N.max(source, Comparators.nullsLast()));
        assertNull(Iterables.min(source, Comparators.nullsFirst()).get());
        assertNull(Iterables.max(source, Comparators.nullsLast()).get());
        assertThrows(NullPointerException.class, () -> N.max(source, Comparator.naturalOrder()));
        assertEquals(Long.MAX_VALUE - 10, source.count());
    }

    @Test
    void compactExtremaKeepUserComparisonCallbacks() {
        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> comparator = (a, b) -> {
            calls.incrementAndGet();
            return a.compareTo(b);
        };
        final List<Integer> values = Collections.nCopies(7, 42);
        assertEquals(42, N.min(values, comparator));
        assertEquals(42, Iterables.max(values, comparator).get());
        assertEquals(Pair.of(42, 42), N.minMax(values, comparator));
        assertEquals(values, N.maxAll(values, comparator));
        assertEquals(7, N.indicesOfMin(values, comparator).length);
        assertEquals(30, calls.getAndSet(0));

        final IllegalStateException failure = new IllegalStateException("third comparison");
        class Value implements Comparable<Value> {
            @Override
            public int compareTo(final Value other) {
                if (calls.incrementAndGet() == 3) {
                    throw failure;
                }
                return 0;
            }
        }
        final ObjIterator<Value> source = Iterators.repeat(new Value(), 9);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.minAll(source)));
        assertEquals(5, source.count());
    }

    @Test
    void compactExclusionsMaterializeOnlyTheSurvivingValues() {
        final AtomicInteger compares = new AtomicInteger();
        class Key {
            @Override
            public boolean equals(final Object other) {
                assertTrue(compares.incrementAndGet() < 30, "the repeated value should be tested as a run");
                return other instanceof Key;
            }

            @Override
            public int hashCode() {
                return 23;
            }
        }

        final Key value = new Key();
        final List<Key> repeated = Collections.nCopies(Integer.MAX_VALUE, value);
        final List<Key> reverse = ImmutableList.wrap(repeated).reversed();
        assertTrue(N.exclude(repeated, new Key()).isEmpty());
        assertTrue(N.excludeAll(reverse, Set.of(new Key())).isEmpty());
        assertTrue(N.excludeAllToSet(repeated, List.of(new Key(), new Key())).isEmpty());
        assertSame(value, N.excludeAllToSet(reverse, Set.of(1, 2, 3)).iterator().next());
        assertEquals(Collections.singleton(null), N.excludeAllToSet(Collections.nCopies(Integer.MAX_VALUE, null), Set.of(1)));
        assertThrows(ArithmeticException.class, () -> N.exclude(reverse, "other"));
        assertThrows(ArithmeticException.class, () -> N.excludeAll(repeated, Set.of(1, 2)));
    }

    @Test
    void customExclusionSetStillReceivesEachProbe() {
        final AtomicInteger probes = new AtomicInteger();
        final Set<String> exclusions = new HashSet<>(Set.of("a")) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean contains(final Object value) {
                return (probes.incrementAndGet() & 1) != 0;
            }
        };

        final List<String> repeated = Collections.nCopies(5, "a");
        assertEquals(List.of("a", "a"), N.excludeAll(repeated, exclusions));
        assertEquals(5, probes.getAndSet(0));
        assertEquals(Set.of("a"), N.excludeAllToSet(repeated, exclusions));
        assertEquals(5, probes.get());
    }

    @Test
    void exclusionSetFiltersInTheSameDirectionAsExclusionList() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        assertSame(stamp, N.excludeToSet(List.of(stamp), date).iterator().next());
        assertTrue(N.excludeToSet(List.of(date), stamp).isEmpty());
        assertTrue(N.excludeAllToSet(List.of(date), List.of(stamp)).isEmpty());
        assertSame(stamp, N.excludeAllToSet(List.of(date, stamp), List.of(date)).iterator().next());
    }

    @Test
    void exclusionSetUsesAConservativeHintForLazyCollections() {
        final IllegalStateException sentinel = new IllegalStateException("second read");
        final List<Integer> lazy = new java.util.AbstractList<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Integer get(final int index) {
                if (index != 0) {
                    throw sentinel;
                }
                return index;
            }
        };

        assertSame(sentinel, assertThrows(IllegalStateException.class, () -> N.excludeAllToSet(lazy, Set.of(1, 2))));
    }

    @Test
    void indexedBatchViewsFallBackToSnapshotsForAnUnaddressableTail() {
        // Model a long list whose size saturates. Its end cursor exposes the
        // values that a subList ending at Integer.MAX_VALUE cannot include.
        final class LongInput extends java.util.AbstractList<Integer> implements RandomAccess {
            private final List<Integer> tail;
            private int value = 7;

            LongInput(final List<Integer> tail) {
                this.tail = tail;
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Integer get(final int index) {
                java.util.Objects.checkIndex(index, size());
                return index == 0 ? 5 : value;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Iterators.concat(ObjIterator.of(5), Iterators.repeat(value, Integer.MAX_VALUE - 1L), tail.iterator());
            }

            @Override
            public java.util.ListIterator<Integer> listIterator(final int index) {
                return index == size() ? tail.listIterator() : super.listIterator(index);
            }
        }

        final int n = Integer.MAX_VALUE;
        final LongInput more = new LongInput(List.of(9, 10, 11));
        final List<List<Integer>> snapshots = N.callByBatch(more, n - 1, batch -> batch);
        assertEquals(2, snapshots.size());
        assertEquals(n - 1, snapshots.getFirst().size());
        assertEquals(5, snapshots.getFirst().getFirst());
        assertEquals(List.of(7, 9, 10, 11), snapshots.getLast());
        assertThrows(UnsupportedOperationException.class, snapshots.getLast()::clear);
        more.value = 20;
        assertEquals(7, snapshots.getFirst().getLast());

        final List<Integer> sizes = new ArrayList<>();
        N.runByBatch(more, n, batch -> sizes.add(batch.size()));
        assertEquals(List.of(n, 3), sizes);
        assertThrows(ArithmeticException.class, () -> N.callByBatch(more, 1, List::size));

        final LongInput exact = new LongInput(List.of());
        final List<List<Integer>> views = N.callByBatch(exact, n - 1, batch -> batch);
        exact.value = 21;
        assertEquals(21, views.getFirst().getLast());
        assertEquals(21, views.getLast().getFirst());
    }

    @Test
    void largeOutputEstimatesDoNotReserveEverySlotBeforeTheFirstCallback() {
        final int n = (1 << 20) + 1;
        final List<Integer> input = Collections.nCopies(n, 7);
        final IllegalStateException failure = new IllegalStateException("first callback");
        final Runnable[] operations = { () -> N.map(input, x -> {
            throw failure;
        }), () -> N.map(input, 0, n, x -> {
            throw failure;
        }), () -> N.zip(input, input, (x, y) -> {
            throw failure;
        }), () -> N.zip(input, input, input, (x, y, z) -> {
            throw failure;
        }), () -> N.zip(input, List.of(1), 0, 0, (x, y) -> {
            throw failure;
        }), () -> N.zip(input, List.of(1), List.of(2), 0, 0, 0, (x, y, z) -> {
            throw failure;
        }), () -> N.unzip(input, (x, pair) -> {
            throw failure;
        }), () -> N.unzip3(input, (x, triple) -> {
            throw failure;
        }), () -> N.merge(input, List.of(1), (x, y) -> {
            throw failure;
        }), () -> N.merge(List.of(input, List.of(1), List.of(2)), (x, y) -> {
            throw failure;
        }), () -> N.callByBatch(Collections.nCopies(n * 2, 7), 2, batch -> {
            throw failure;
        }), () -> N.iterateEach(Collections.nCopies(n, (Iterable<Integer>) () -> {
            throw failure;
        })) };
        checkEarlyFailures(failure, operations);
    }

    @Test
    void largeChunksAndDatasetColumnsDoNotHideAnEarlyReadFailure() {
        final int n = (1 << 20) + 1;
        final IllegalStateException failure = new IllegalStateException("failed read");
        final List<Integer> rows = new java.util.AbstractList<>() {
            @Override
            public int size() {
                return n;
            }

            @Override
            public Integer get(final int index) {
                if (index == 2) {
                    throw failure;
                }
                return index;
            }
        };
        final Map<String, Collection<?>> columns = new java.util.AbstractMap<>() {
            @Override
            public int size() {
                return n;
            }

            @Override
            public Set<Entry<String, Collection<?>>> entrySet() {
                throw failure;
            }
        };

        final Map<String, Integer> first = new LinkedHashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Integer get(final Object key) {
                throw failure;
            }
        };
        first.put("a", 1);
        first.put("b", 2);

        checkEarlyFailures(failure, () -> N.split(rows, 1), () -> N.split(rows, n), () -> N.splitByChunkCount(rows, 1),
                () -> N.newDataset(List.of("value"), rows), () -> N.newDataset(Collections.nCopies(n / 2 + 1, first)),
                () -> N.newDataset("key", "value", columns), () -> N.newDataset(columns));
    }

    private static void checkEarlyFailures(final IllegalStateException failure, final Runnable... operations) {
        for (final Runnable operation : operations) {
            assertSame(failure, assertThrows(IllegalStateException.class, operation::run));
        }

        // Warm up every path first and allow generous instrumentation overhead.
        // One eagerly allocated backing array alone would need at least 4 MiB.
        if (java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean counter
                && counter.isThreadAllocatedMemorySupported() && counter.isThreadAllocatedMemoryEnabled() && !Thread.currentThread().isVirtual()) {
            final long before = counter.getCurrentThreadAllocatedBytes();
            for (final Runnable operation : operations) {
                assertSame(failure, assertThrows(IllegalStateException.class, operation::run));
            }
            final long allocated = counter.getCurrentThreadAllocatedBytes() - before;
            assertTrue(allocated < 2L * 1024 * 1024, "Allocated " + allocated + " bytes before early callback failures");
        }
    }

    @Test
    void largeChunksAndDatasetColumnsRetainThePrefixAtExpansion() {
        final int n = (1 << 20) + 1;
        final Collection<Integer> sequence = new AbstractCollection<>() {
            @Override
            public int size() {
                return n;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Collections.nCopies(n, 7).iterator();
            }
        };
        final List<Integer> chunk = N.splitByChunkCount(sequence, 1).getFirst();
        assertEquals(n, chunk.size());
        assertEquals(7, chunk.getFirst());
        assertEquals(7, chunk.getLast());
        chunk.clear();

        final int rows = n / 2 + 1;
        final Dataset data = N.newDataset(List.of("a", "b"), Collections.nCopies(rows, new Object[] { null, "x" }));
        assertEquals(rows, data.size());
        assertNull(data.get(0, 0));
        assertEquals("x", data.get(0, 1));
        assertEquals("x", data.get(rows - 1, 1));
    }

    @Test
    void successfulLargeResultsUseOrdinaryListsAndCustomSuppliersKeepTheirHints() {
        final int n = (1 << 20) + 1;
        final List<Integer> input = Collections.nCopies(n, 7);
        final List<Integer> mapped = N.map(input, value -> value + 1);
        assertEquals(ArrayList.class, mapped.getClass());
        assertEquals(n, mapped.size());
        assertEquals(8, mapped.getLast());
        mapped.clear();
        assertTrue(mapped.isEmpty());

        final Collection<Integer> shrunk = new AbstractCollection<>() {
            @Override
            public int size() {
                return n;
            }

            @Override
            public Iterator<Integer> iterator() {
                return List.of(1, 2).iterator();
            }
        };
        final IntFunction<List<Integer>> factory = size -> {
            assertEquals(n, size);
            return new ArrayList<>() {
                private static final long serialVersionUID = 1L;

                @Override
                public int size() {
                    throw new AssertionError("The destination controls its own capacity");
                }
            };
        };
        assertArrayEquals(new Object[] { 1, 2 }, N.map(shrunk, value -> value, factory).toArray());
        assertArrayEquals(new Object[] { 1, 2 }, N.unzip(shrunk, (x, pair) -> pair.set(x, x), factory, factory).left().toArray());
        assertArrayEquals(new Object[] { 1, 2 }, N.unzip3(shrunk, (x, triple) -> triple.set(x, x, x), factory, factory, factory).middle().toArray());
    }

    @Test
    void batchViewsAndSteppedTraversalCheckArithmeticBoundaries() {
        final List<Integer> many = java.util.Collections.nCopies(Integer.MAX_VALUE, 1);
        assertThrows(ArithmeticException.class, () -> N.callByBatch(many, 1, List::size));
        assertEquals(List.of(Integer.MAX_VALUE), N.callByBatch(many, Integer.MAX_VALUE, List::size));

        final List<Integer> visited = new ArrayList<>();
        N.forEach(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, value -> visited.add(value));
        assertEquals(List.of(Integer.MIN_VALUE, -1, Integer.MAX_VALUE - 1), visited);
        visited.clear();
        N.forEach(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, visited, (index, target) -> target.add(index));
        assertEquals(List.of(Integer.MAX_VALUE, -1), visited);

        final AtomicInteger calls = new AtomicInteger();
        N.forEach(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, () -> calls.incrementAndGet());
        N.forEach(2, 1, Integer.MAX_VALUE, () -> calls.incrementAndGet());
        assertEquals(0, calls.get());
        N.forEach(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, () -> calls.incrementAndGet());
        assertEquals(2, calls.get());
    }

    @Test
    void iteratorBatchesRetainOnlyTheirOwnValuesAndStayImmutable() {
        final int n = Integer.MAX_VALUE;
        final Object head = new Object();
        final Object middle = new Object();
        final Object tail = new Object();
        final ObjIterator<Object> input = Iterators.concat(Iterators.repeat(head, n - 2L), ObjIterator.of(middle, tail), Iterators.repeat((Object) null, n));

        final List<List<Object>> batches = N.callByBatch(input, n, batch -> batch);
        assertFalse(input.hasNext());
        assertEquals(2, batches.size());
        final List<Object> first = batches.getFirst();
        final List<Object> last = batches.getLast();
        for (final List<Object> batch : batches) {
            assertTrue(batch instanceof RandomAccess);
            assertSame(batch, ImmutableList.copyOf(batch));
            assertEquals(n, batch.size());
            assertThrows(UnsupportedOperationException.class, () -> batch.set(0, new Object()));
            assertThrows(IndexOutOfBoundsException.class, () -> batch.get(-1));
            assertThrows(IndexOutOfBoundsException.class, () -> batch.get(n));
        }
        assertSame(head, first.getFirst());
        final List<Object> slice = first.subList(n - 3, n);
        assertEquals(List.of(head, middle, tail), slice);
        assertThrows(UnsupportedOperationException.class, slice::clear);
        assertNull(last.getFirst());
        assertNull(last.getLast());
        assertTrue(N.isCopiesList(last));
    }

    @Test
    void batchBoundariesCanSplitRunsWithoutAdvancingPastTheDeliveredBatch() {
        final int n = Integer.MAX_VALUE;
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, n - 512);
        counts.add(2, n);
        assertThrows(ArithmeticException.class, () -> N.callByBatch(counts, 1, List::size));
        assertThrows(ArithmeticException.class, () -> N.callByBatch(Iterators.repeat("a", Long.MAX_VALUE), n, List::size));
        final ObjIterator<Integer> pending = Iterators.concat(ObjIterator.of(0), Iterators.repeat(1, Long.MAX_VALUE).skip(1));
        assertThrows(ArithmeticException.class, () -> N.callByBatch(pending, 1, batch -> {
            assertEquals(0, batch.getFirst(), "The repeated tail cannot fit in the result list");
            return batch.size();
        }));
        assertEquals(Long.MAX_VALUE - 1, pending.count());

        final List<List<Integer>> batches = N.callByBatch(counts, n, batch -> batch);
        counts.clear();
        assertEquals(n, batches.getFirst().size());
        assertEquals(1, batches.getFirst().get(n - 513));
        assertEquals(2, batches.getFirst().get(n - 512));
        assertEquals(n - 512, batches.getLast().size());
        assertEquals(2, batches.getLast().getFirst());

        final ObjIterator<Integer> repeated = Iterators.repeat(1, n);
        final IllegalStateException failure = new IllegalStateException("stop");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.runByBatch(repeated, 100_000, batch -> {
            assertEquals(100_000, batch.size());
            throw failure;
        })));
        assertEquals(n - 100_000L, repeated.count());

        final ObjIterator<Integer> shared = Iterators.repeat(1, 500);
        final List<Integer> sizes = N.callByBatch(shared, 200, batch -> {
            Iterators.advance(shared, 125);
            return batch.size();
        });
        assertEquals(List.of(200, 175), sizes);
        assertFalse(shared.hasNext());
    }

    @Test
    void defaultUnzipChecksBothOutputSizesBeforeInvokingTheSplitter() {
        final List<Integer> many = Collections.nCopies(Integer.MAX_VALUE, 1);
        assertThrows(ArithmeticException.class, () -> N.unzip(many, (value, pair) -> {
            throw new AssertionError("No output lists can hold the input");
        }));
        assertThrows(ArithmeticException.class, () -> N.unzip3(many, (value, triple) -> {
            throw new AssertionError("No output lists can hold the input");
        }));
        final IllegalStateException failure = new IllegalStateException("first factory");
        final IntFunction<List<Integer>> custom = count -> {
            assertEquals(Integer.MAX_VALUE, count);
            throw failure;
        };
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.unzip(many, (value, pair) -> pair.set(value, value), custom, custom)));
        assertSame(failure,
                assertThrows(IllegalStateException.class, () -> N.unzip3(many, (value, triple) -> triple.set(value, value, value), custom, custom, custom)));
    }

    @Test
    void mappedResultsCheckTheirOwnBoundsBeforeAllocating() {
        final Multiset<Integer> huge = new Multiset<>();
        final int end = Integer.MAX_VALUE;
        huge.add(2, end);

        assertThrows(ArithmeticException.class, () -> N.mapToBoolean(huge, v -> v > 0));
        assertThrows(ArithmeticException.class, () -> N.mapToChar(huge, v -> (char) v.intValue()));
        assertThrows(ArithmeticException.class, () -> N.mapToByte(huge, Integer::byteValue));
        assertThrows(ArithmeticException.class, () -> N.mapToShort(huge, Integer::shortValue));
        assertThrows(ArithmeticException.class, () -> N.mapToInt(huge, Integer::intValue));
        assertThrows(ArithmeticException.class, () -> N.mapToLong(huge, Integer::longValue));
        assertThrows(ArithmeticException.class, () -> N.mapToFloat(huge, Integer::floatValue));
        assertThrows(ArithmeticException.class, () -> N.mapToDouble(huge, Integer::doubleValue));
        assertThrows(ArithmeticException.class, () -> N.mapToBoolean(huge, 0, end, v -> v > 0));
        assertThrows(ArithmeticException.class, () -> N.mapToChar(huge, 0, end, v -> (char) v.intValue()));
        assertThrows(ArithmeticException.class, () -> N.mapToByte(huge, 0, end, Integer::byteValue));
        assertThrows(ArithmeticException.class, () -> N.mapToShort(huge, 0, end, Integer::shortValue));
        assertThrows(ArithmeticException.class, () -> N.mapToInt(huge, 0, end, Integer::intValue));
        assertThrows(ArithmeticException.class, () -> N.mapToLong(huge, 0, end, Integer::longValue));
        assertThrows(ArithmeticException.class, () -> N.mapToFloat(huge, 0, end, Integer::floatValue));
        assertThrows(ArithmeticException.class, () -> N.mapToDouble(huge, 0, end, Integer::doubleValue));
        assertThrows(ArithmeticException.class, () -> N.map(huge, Object::toString));
        assertThrows(ArithmeticException.class, () -> N.map(huge, 0, end, Object::toString));
        assertArrayEquals(new int[] { 2, 2 }, N.mapToInt(huge, end - 2, end, Integer::intValue));
        assertEquals(List.of("2", "2"), N.map(huge, end - 2, end, Object::toString));
        assertThrows(IllegalArgumentException.class, () -> N.mapToInt(huge, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.mapToInt(huge, -1, end, null));
    }

    @Test
    void primitiveMappingPreservesTheWholeCollectionAndIndexedRangePolicies() {
        final AtomicInteger iteratorCalls = new AtomicInteger();
        final AtomicInteger indexedReads = new AtomicInteger();
        final List<Integer> values = new ArrayList<>(List.of(4, 7, 8)) {
            @Override
            public Iterator<Integer> iterator() {
                iteratorCalls.incrementAndGet();
                return super.iterator();
            }

            @Override
            public Integer get(final int index) {
                indexedReads.incrementAndGet();
                return super.get(index);
            }
        };

        assertArrayEquals(new int[] { 4, 7, 8 }, N.mapToInt(values, Integer::intValue));
        assertEquals(1, iteratorCalls.get());
        assertEquals(0, indexedReads.get());
        assertArrayEquals(new int[] { 4, 7 }, N.mapToInt(values, 0, 2, Integer::intValue));
        assertEquals(1, iteratorCalls.get());
        assertEquals(2, indexedReads.get());
    }

    @Test
    void zippedAndFlattenedResultsCheckTheLengthTheyWillMaterialize() {
        final Multiset<Integer> huge = new Multiset<>();
        huge.add(2, Integer.MAX_VALUE);

        assertThrows(ArithmeticException.class, () -> N.zip(huge, huge, Integer::sum));
        assertThrows(ArithmeticException.class, () -> N.zip(huge, huge, huge, (a, b, c) -> a + b + c));
        assertThrows(ArithmeticException.class, () -> N.zip(huge, List.of(3), 0, 0, Integer::sum));
        assertThrows(ArithmeticException.class, () -> N.zip(List.of(3), List.of(5), huge, 0, 0, 0, (a, b, c) -> a + b + c));
        assertEquals(List.of(5), N.zip(huge, List.of(3), Integer::sum));
        assertEquals(List.of(7), N.zip(huge, List.of(3), huge, (a, b, c) -> a + b + c));

        final Multiset<Iterable<Integer>> outer = new Multiset<>();
        outer.add(List.of(1), Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.iterateEach(outer));
        assertThrows(ArithmeticException.class, () -> N.flatMap(new Integer[] { 1 }, ignored -> huge));
        assertThrows(ArithmeticException.class, () -> N.flatMap(List.of(1), 0, 1, ignored -> huge));
        assertThrows(ArithmeticException.class, () -> N.flatMap(List.of(1).iterator(), ignored -> huge));
        final Function<Integer, List<Integer>> first = List::of;
        final Function<Integer, Multiset<Integer>> second = ignored -> huge;
        assertThrows(ArithmeticException.class, () -> N.flatMap(List.of(1), first, second));
        assertThrows(ArithmeticException.class, () -> N.filterAndFlatMap(List.of(1), v -> true, second));

        final IntFunction<Multiset<Integer>> compressed = ignored -> new Multiset<>();
        final Multiset<Integer> result = N.flatMap(List.of(1), second, compressed);
        assertEquals(Integer.MAX_VALUE, result.getCount(2));
        final Multiset<Integer> child = new Multiset<>(LinkedHashMap.class);
        child.add(null, 2);
        child.add(7, 3);
        assertEquals(Arrays.asList(null, null, 7, 7, 7), N.flatMap(List.of(1, 2), v -> v == 1 ? null : child));
    }

    @Test
    void largeMappedRunsRetainEncounterOrderAndLeaveTheSourceUnchanged() {
        final Object first = new Object();
        final Object last = new Object();
        final LinkedHashMap<Object, MutableInt> runs = new LinkedHashMap<>();
        runs.put(first, MutableInt.of(24_000));
        runs.put("absent", MutableInt.of(0));
        runs.put("negative", MutableInt.of(-1));
        runs.put(null, MutableInt.of(2));
        runs.put(last, MutableInt.of(3));
        final Multiset<Object> source = new Multiset<>(runs);
        final List<Object> expected = new ArrayList<>(Collections.nCopies(24_000, first));
        Collections.addAll(expected, null, null, last, last, last);
        final List<Object> actual = N.flatMap(List.of(1), value -> source);

        assertEquals(expected, actual);
        assertSame(first, actual.getFirst());
        assertSame(last, actual.getLast());
        assertNull(actual.get(24_000));
        assertEquals(24_000, source.getCount(first));

        final AtomicInteger calls = new AtomicInteger();
        final ArrayList<Object> custom = new ArrayList<>() {
            @Override
            public boolean addAll(final Collection<?> values) {
                calls.incrementAndGet();
                return super.addAll(values);
            }
        };
        final IntFunction<ArrayList<Object>> destination = ignored -> custom;
        assertSame(custom, N.flatMap(List.of(1), value -> source, destination));
        assertEquals(1, calls.get());
        assertEquals(expected, custom);
    }

    @Test
    void nestedSizeChecksOccurBeforeConstructingAResult() {
        final Multiset<String> child = new Multiset<>();
        child.add("x", Integer.MAX_VALUE);
        final List<Iterable<String>> nested = List.of(child);
        final AtomicInteger hint = new AtomicInteger(-1);
        final IntFunction<Multiset<String>> supplier = size -> {
            hint.set(size);
            return new Multiset<>();
        };

        assertThrows(ArithmeticException.class, () -> N.concat(nested));
        assertThrows(ArithmeticException.class, () -> N.flatten(nested));
        assertThrows(ArithmeticException.class, () -> N.merge(nested, (a, b) -> MergeResult.TAKE_FIRST));
        assertEquals(Integer.MAX_VALUE, N.concat(nested, supplier).getCount("x"));
        assertEquals(Integer.MAX_VALUE, hint.get());
        assertEquals(Integer.MAX_VALUE, N.flatten(nested, supplier).getCount("x"));

        child.add("y");
        hint.set(-1);
        assertThrows(ArithmeticException.class, () -> N.concat(nested, supplier));
        assertThrows(ArithmeticException.class, () -> N.flatten(nested, supplier));
        assertThrows(ArithmeticException.class, () -> N.merge(nested, (a, b) -> MergeResult.TAKE_FIRST, supplier));
        assertThrows(ArithmeticException.class, () -> N.merge(Arrays.asList(child, null), (a, b) -> MergeResult.TAKE_FIRST, supplier));
        assertThrows(ArithmeticException.class, () -> N.merge(List.of(child, List.of()), (a, b) -> MergeResult.TAKE_FIRST, supplier));
        assertThrows(ArithmeticException.class, () -> N.merge(List.of(child, List.of(), List.of()), (a, b) -> MergeResult.TAKE_FIRST, supplier));
        assertEquals(-1, hint.get());
    }

    @Test
    void repeatedNestedSourcesAvoidTemporaryExpansionAndCheckOutputLimits() {
        final List<Iterable<Integer>> empty = Collections.nCopies(Integer.MAX_VALUE, List.of());
        final List<Iterable<Integer>> repeated = Collections.nCopies(Integer.MAX_VALUE, List.of(9));
        final List<Integer> child = ImmutableList.wrap(Collections.nCopies(Integer.MAX_VALUE, 11)).reversed();
        final IntFunction<Multiset<Integer>> compressed = ignored -> new Multiset<>();

        assertEquals(List.of(), N.flatten(empty));
        assertEquals(List.of(), N.merge(empty, (a, b) -> MergeResult.TAKE_FIRST));
        assertEquals(List.of(), N.concat(Collections.nCopies(Integer.MAX_VALUE, (Iterable<Integer>) null)));
        assertThrows(ArithmeticException.class, () -> N.flatten(repeated));
        assertThrows(ArithmeticException.class, () -> N.concat(repeated));
        assertThrows(ArithmeticException.class, () -> N.merge(Collections.nCopies(Integer.MAX_VALUE / 2, List.of(1, 2)), (a, b) -> MergeResult.TAKE_FIRST));
        assertThrows(ArithmeticException.class, () -> N.flatMap(List.of(1), ignored -> child));

        assertEquals(Integer.MAX_VALUE, N.flatten(repeated, compressed).getCount(9));
        assertEquals(Integer.MAX_VALUE, N.concat(repeated, compressed).getCount(9));
        assertEquals(Integer.MAX_VALUE, N.concat(Collections.nCopies(Integer.MAX_VALUE, Set.of(10)), compressed).getCount(10));
        assertEquals(Integer.MAX_VALUE, N.flatMap(List.of(1), ignored -> child, compressed).getCount(11));
        assertEquals(Integer.MAX_VALUE - 2, N.skipRange(child, 3, 5, compressed).getCount(11));

        final CountedKey key = new CountedKey();
        final Set<CountedKey> set = N.flatten(Collections.nCopies(Integer.MAX_VALUE / 2, List.of(key, key)), ignored -> new HashSet<>());
        assertEquals(Set.of(key), set);

        final Multiset<CountedKey> many = new Multiset<>();
        many.add(key, Integer.MAX_VALUE);
        final HashSet<CountedKey> kept = N.skipRange(many, 1, 2, ignored -> new HashSet<>());
        assertEquals(Set.of(key), kept);
    }

    @Test
    void repeatedChildrenPreserveStatefulIterationAndCustomBulkAdds() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterable<Integer> changing = () -> List.of(calls.incrementAndGet()).iterator();
        final List<Iterable<Integer>> repeated = Collections.nCopies(3, changing);
        assertEquals(List.of(1, 2, 3), N.flatten(repeated));
        assertEquals(List.of(4, 5, 6), N.concat(repeated));
        assertEquals(List.of(7, 8, 9), N.merge(repeated, (a, b) -> MergeResult.TAKE_FIRST));

        final List<Integer> hints = new ArrayList<>();
        final Collection<Integer> varying = new AbstractCollection<>() {
            @Override
            public int size() {
                hints.add(hints.size() + 1);
                return hints.getLast();
            }

            @Override
            public Iterator<Integer> iterator() {
                return changing.iterator();
            }
        };

        assertEquals(List.of(10, 11, 12), N.flatten(Collections.nCopies(3, varying), hint -> {
            assertEquals(6, hint);
            assertEquals(List.of(1, 2, 3), hints);
            return new ArrayList<>(hint);
        }));

        final List<Collection<?>> supplied = new ArrayList<>();
        final ArrayList<Integer> custom = new ArrayList<>() {
            @Override
            public boolean addAll(final Collection<? extends Integer> values) {
                supplied.add(values);
                return super.addAll(values);
            }
        };
        final List<Integer> child = Collections.singletonList(5);
        assertSame(custom, N.concat(Collections.nCopies(3, child), ignored -> custom));
        assertSame(custom, N.flatten(Collections.nCopies(2, List.<Integer> of()), ignored -> custom));
        assertEquals(List.of(5, 5, 5), custom);
        assertEquals(5, supplied.size());
        for (int i = 0; i < 3; i++) {
            assertSame(child, supplied.get(i));
        }
    }

    @Test
    void repeatedMultisetChildrenPreserveSizeProbesAndEmptyBulkAdds() {
        final AtomicInteger sizes = new AtomicInteger();
        final Collection<Integer> measured = new AbstractCollection<>() {
            @Override
            public int size() {
                sizes.incrementAndGet();
                return 1;
            }

            @Override
            public Iterator<Integer> iterator() {
                return List.of(7).iterator();
            }
        };
        final List<Integer> empty = List.of();
        final Multiset<Iterable<Integer>> sources = new Multiset<>(LinkedHashMap.class);
        sources.add(empty, 2);
        sources.add(measured, 3);

        for (final boolean flatten : new boolean[] { false, true }) {
            sizes.set(0);
            final List<Collection<?>> added = new ArrayList<>();
            final IntFunction<List<Integer>> supplier = hint -> {
                assertEquals(3, hint);
                assertEquals(3, sizes.get());
                return new ArrayList<>() {
                    @Override
                    public boolean addAll(final Collection<? extends Integer> values) {
                        added.add(values);
                        return super.addAll(values);
                    }
                };
            };

            final List<Integer> result = flatten ? N.flatten(sources, supplier) : N.concat(sources, supplier);
            assertEquals(List.of(7, 7, 7), result);
            assertEquals(List.of(empty, empty, measured, measured, measured), added);
        }
    }

    @Test
    void skipRangeKeepsTheSuffixWhenCollectionSizeIsOnlyALowerBound() {
        final Collection<Integer> values = new AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Iterators.concat(Iterators.repeat(1, Integer.MAX_VALUE), ObjIterator.of(42, 43));
            }
        };

        assertEquals(List.of(42, 43), N.skipRange(values, 0, Integer.MAX_VALUE));
        assertEquals(List.of(1, 42, 43), N.skipRange(values, 1, Integer.MAX_VALUE, hint -> {
            assertEquals(1, hint);
            return new ArrayList<>(hint);
        }));
        assertEquals(List.of(1, 1, 42, 43), N.skipRange(values, 1, Integer.MAX_VALUE - 1));
    }

    @Test
    void nestedSourcesKeepRunOrderAndRequestEachPlainIterator() {
        final Multiset<Iterable<Integer>> outer = new Multiset<>(LinkedHashMap.class);
        final AtomicInteger requested = new AtomicInteger();
        final Iterable<Integer> stateful = () -> List.of(requested.incrementAndGet()).iterator();

        outer.add(null, Integer.MAX_VALUE);
        outer.add(List.of(), Integer.MAX_VALUE);
        outer.add(List.of(8, 9), 2);
        outer.add(stateful, 2);
        assertEquals(List.of(8, 9, 8, 9, 1, 2), N.concat(outer));
        assertEquals(List.of(8, 9, 8, 9, 3, 4), N.flatten(outer));
        assertEquals(List.of(8, 9, 8, 9, 5, 6), N.merge(outer, (a, b) -> MergeResult.TAKE_FIRST));
        assertEquals(6, requested.get());

        final Multiset<Iterable<Integer>> tooMany = new Multiset<>();
        tooMany.add(List.of(1, 2), Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.concat(tooMany));
        assertThrows(ArithmeticException.class, () -> N.flatten(tooMany));
        assertThrows(ArithmeticException.class, () -> N.merge(tooMany, (a, b) -> MergeResult.TAKE_FIRST));
    }

    @Test
    void splitChecksBothListDimensionsAndSkipRangeChecksTheRetainedList() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(4, Integer.MAX_VALUE);
        values.add(5, Integer.MAX_VALUE);
        final Iterable<Integer> iterable = values;

        assertThrows(ArithmeticException.class, () -> N.split(values, 2));
        assertThrows(ArithmeticException.class, () -> N.split(iterable, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.split(values, 0, Integer.MAX_VALUE, 1));
        assertThrows(ArithmeticException.class, () -> N.split(values, 0, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(List.of(List.of(4, 4)), N.split(values, Integer.MAX_VALUE - 2, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.skipRange(values, 0, Integer.MAX_VALUE));
        final Multiset<Integer> kept = N.skipRange(values, 0, Integer.MAX_VALUE, ignored -> new Multiset<>());
        assertEquals(Integer.MAX_VALUE, kept.getCount(5));
    }

    @Test
    void topChecksTheSizeOfTheResultAndDistinguishesSaturatedRanges() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(3, Integer.MAX_VALUE);
        values.add(7);
        values.add(5);

        assertEquals(List.of(7, 5), N.top(values, 2, true));
        assertEquals(List.of(3, 7, 5), N.top(values, 3, true));
        assertEquals(List.of(3, 3), N.top(values, 0, Integer.MAX_VALUE, 2));
        assertEquals(List.of(3, 3), N.top(values, Integer.MAX_VALUE - 2, Integer.MAX_VALUE, Integer.MAX_VALUE, true));
        assertThrows(ArithmeticException.class, () -> N.top(values, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.top(values, Integer.MAX_VALUE, true));
        assertThrows(ArithmeticException.class, () -> N.top(values, 0, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.top(values, 1, Integer.MAX_VALUE, Integer.MAX_VALUE, true));
    }

    @Test
    void topCopiesWholeAndClippedRunsInTheSelectedOrder() {
        final String first = new String("aa");
        final String tied = new String("bb");
        final String highest = new String("ccc");
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add(first, 1_024);
        values.add(tied, 1_024);
        values.add(highest, 1_024);
        final Comparator<String> byLength = Comparator.comparingInt(String::length);

        final List<String> ranked = N.top(values, 2_348, byLength, false);
        final List<String> ordered = N.top(values, 2_348, byLength, true);
        assertEquals(2_348, ranked.size());
        assertEquals(2_348, ordered.size());
        for (int i = 0; i < 2_348; i++) {
            assertSame(i < 1_024 ? highest : (i < 2_048 ? first : tied), ranked.get(i));
            assertSame(i < 1_024 ? first : (i < 1_324 ? tied : highest), ordered.get(i));
        }
    }

    @Test
    void ranksIncludeTheSuffixBeyondSaturatedSizeOnlyForWholeCollections() {
        final int max = Integer.MAX_VALUE;
        final Collection<Integer> values = withSuffix(2, max, List.of(4, 5));

        assertEquals(2, N.lowerMedian(values));
        assertEquals(2, Median.of(values).left());
        assertEquals(2, N.kthLargest(values, max / 2));
        assertEquals(4, N.kthLargest(values, 2));
        assertEquals(4, Iterables.kthLargest(values, 2).get());
        assertEquals(List.of(5), N.top(values, 1));
        assertEquals(List.of(4, 5), N.top(values, 2, true));
        assertEquals(List.of(2, 4, 5), N.top(values, 3, true));

        assertEquals(2, N.kthLargest(values, 0, max, 2));
        assertEquals(2, N.kthLargest(values, 0, max, max));
        assertEquals(List.of(2, 2), N.top(values, 0, max, 2, true));
        assertTrue(Median.of(values, 0, max).right().isNotPresent());

        // The reported size may be exact at the same boundary. An explicit range can
        // still span more values than fit in a single temporary array.
        for (final int size : new int[] { max - 5, max }) {
            final Collection<Integer> exact = withSuffix(2, size - 2, List.of(4, 5));
            assertEquals(size, exact.size());
            assertEquals(2, N.lowerMedian(exact));
            assertEquals(2, Median.of(exact, 1, size).left());
            assertEquals(2, N.kthLargest(exact, size));
            assertEquals(4, N.kthLargest(exact, 0, size, 2));
            assertEquals(List.of(4, 5), N.top(exact, 2, true));
        }
    }

    @Test
    void stableMediansAndOriginalSlotPreferenceSurviveOversizedTies() {
        final int half = Integer.MAX_VALUE / 2;
        final String first = new String("aa");
        final String tied = new String("bb");
        final String high = new String("ccc");
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(first, half);
        counts.add(tied, half);
        counts.add("z");
        counts.add(high);

        // The delegating collection exposes only the saturated size and the source iterator.
        final Collection<String> values = new AbstractCollection<>() {
            @Override
            public int size() {
                return counts.size();
            }

            @Override
            public Iterator<String> iterator() {
                return counts.iterator();
            }
        };

        final Comparator<String> length = Comparator.comparingInt(String::length);
        final var median = Median.of(values, length);
        assertSame(first, median.left());
        assertSame(tied, median.right().get());
        assertSame(tied, N.lowerMedian(values, length));
        assertSame(tied, Iterables.lowerMedian(values, length).get());
        assertSame(first, N.kthLargest(values, 2, length));
        assertSame(tied, N.kthLargest(values, Integer.MAX_VALUE, length));
        final List<String> top = N.top(values, 2, length, true);
        assertSame(first, top.getFirst());
        assertSame(high, top.getLast());

        final var prefix = Median.of(values, 0, Integer.MAX_VALUE, length);
        assertTrue(prefix.right().isNotPresent());
        assertSame(first, prefix.left());
        assertEquals(List.of(first, first), N.top(values, 0, Integer.MAX_VALUE, 2, length, true));
        assertSame(tied, N.kthLargest(values, 0, Integer.MAX_VALUE, Integer.MAX_VALUE - 1, length));
    }

    @Test
    void repeatedNullsAtVeryLargeRanksStillRespectTheComparator() {
        final Collection<String> nulls = withSuffix(null, Long.MAX_VALUE, List.of());
        assertNull(N.lowerMedian(nulls));
        assertNull(Median.of(nulls).left());
        assertNull(N.kthLargest(nulls, Integer.MAX_VALUE));
        assertEquals(Collections.nCopies(3, null), N.top(nulls, 3));
        assertThrows(NullPointerException.class, () -> N.lowerMedian(nulls, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> Median.of(nulls, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> N.kthLargest(nulls, 1, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> N.top(nulls, 1, Comparator.naturalOrder()));
    }

    @Test
    void oversizedRanksReportAnUnrepresentableOccurrenceCount() {
        final Collection<Integer> values = withSuffix(3, Long.MAX_VALUE, List.of(4));
        assertThrows(ArithmeticException.class, () -> N.top(values, 1));
        assertThrows(ArithmeticException.class, () -> N.kthLargest(values, 1));
        assertThrows(ArithmeticException.class, () -> N.lowerMedian(values));
        assertThrows(ArithmeticException.class, () -> Median.of(values));
        assertEquals(3, N.lowerMedian(values, 0, Integer.MAX_VALUE));
    }

    @Test
    void runSizeFollowsTheCurrentCursorAfterTheBackingCountChanges() {
        final LinkedHashMap<Integer, MutableInt> backing = new LinkedHashMap<>();
        backing.put(7, MutableInt.of(1_000));
        backing.put(8, MutableInt.of(4));
        final ObjIterator<Integer> cursor = new Multiset<>(backing).iterator();

        assertTrue(cursor.hasNext());
        backing.get(7).setValue(1);
        // hasNext() captured the first run already. The next entry is still read lazily.
        assertEquals(1_000, cursor.repeatedPrefixSize());
        assertEquals(999, Iterators.advance(cursor, 999));
        assertEquals(1, cursor.repeatedPrefixSize());
        assertEquals(7, cursor.next());
        backing.get(8).setValue(2);
        assertTrue(cursor.hasNext());
        assertEquals(2, cursor.repeatedPrefixSize());
        assertEquals(List.of(8, 8), cursor.toList());
    }

    private static <T> Collection<T> withSuffix(final T value, final long count, final List<T> suffix) {
        final int size = count >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.min(Integer.MAX_VALUE, count + suffix.size());
        return repeatedInput(size, () -> Iterators.concat(Iterators.repeat(value, count), suffix.iterator()));
    }

    private static <T> Collection<T> repeatedInput(final int size, final java.util.function.Supplier<ObjIterator<T>> inputs) {
        return new AbstractCollection<>() {
            @Override
            public int size() {
                return size;
            }

            @Override
            public Iterator<T> iterator() {
                return cappedReads(inputs.get());
            }

            @Override
            public Object[] toArray() {
                if (size > Integer.MAX_VALUE - 8) {
                    throw new AssertionError("Tried to expand an oversized collection");
                }
                return super.toArray();
            }
        };
    }

    @Test
    void orderedTopReusesSlotsWithoutChangingTheSelectedInstances() {
        final String firstWinner = new String("zz");
        final String secondWinner = new String("zz");
        final String[] values = { "zzz", "a", null, "b", firstWinner, "z", secondWinner, "zzzz" };
        final List<String> expected = List.of(firstWinner, "z", secondWinner);

        final List<String> top = N.top(values, 1, 7, 3, true);
        assertEquals(expected, top);
        assertSame(firstWinner, top.getFirst());
        assertSame(secondWinner, top.getLast());
        assertEquals(expected, N.top(Arrays.asList(values), 1, 7, 3, true));
        assertEquals(expected, N.top(new java.util.LinkedList<>(Arrays.asList(values)), 1, 7, 3, true));
        assertEquals(List.of("zzz", "zzzz"), N.top(values, 2, true));
        assertEquals(List.of("zzzz"), N.top(values, 1, true));
    }

    @Test
    void rangeExtremesAndOptionalExtremesCompareCompressedRuns() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(4, 2);
        values.add(7, Integer.MAX_VALUE - 4);
        values.add(3, 2);
        values.add(9);
        values.add(1);
        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> comparator = (a, b) -> {
            assertTrue(calls.incrementAndGet() < 50, "Comparisons should scale with distinct entries");
            return Integer.compare(a, b);
        };

        assertEquals(3, N.min(values, 1, Integer.MAX_VALUE, comparator));
        assertEquals(7, N.max(values, 1, Integer.MAX_VALUE, comparator));
        assertEquals(7, N.min(values, 2, Integer.MAX_VALUE - 2, comparator));
        assertEquals(3, N.max(values, Integer.MAX_VALUE - 2, Integer.MAX_VALUE, comparator));
        assertEquals(1, Iterables.min(values, comparator).get());
        assertEquals(9, Iterables.max(values, comparator).get());
        assertEquals(Pair.of(1, 9), Iterables.minMax(values, comparator).get());
        assertEquals(Pair.of(1, 9), Iterables.minMax(values).get());

        final AtomicInteger keys = new AtomicInteger();
        final Function<Integer, Integer> key = value -> {
            assertTrue(keys.incrementAndGet() <= 10, "Repeated occurrences share their key");
            return -value;
        };
        assertEquals(9, Iterables.minBy(values, key).get());
        assertEquals(1, Iterables.maxBy(values, key).get());
    }

    @Test
    void rangeExtremesCompareOnlyDuplicatesInsideTheSelectedRange() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(5, 3);
        values.add(null, 5);
        values.add(7, 2);
        assertNull(N.min(values, 3, 4, Comparator.naturalOrder()));
        assertNull(N.max(values, 7, 8, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> N.min(values, 3, 5, Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> N.max(values, 5, 7, Comparator.naturalOrder()));
        assertEquals(5, N.min(values, 2, 9));
        assertEquals(7, N.max(values, 2, 9));
    }

    @Test
    void repeatedBulkAdditionsRespectCountsAndDestinationType() {
        final CountedKey key = new CountedKey();
        final List<CountedKey> repeated = Collections.nCopies(Integer.MAX_VALUE, key);
        final List<CountedKey> reverse = ImmutableList.wrap(repeated).reversed();
        final Multiset<CountedKey> counts = new Multiset<>();
        assertTrue(N.addAll(counts, repeated));
        assertEquals(Integer.MAX_VALUE, counts.getCount(key));

        final Set<CountedKey> target = new HashSet<>();
        assertTrue(N.addAll(target, reverse));
        assertFalse(N.addAll(target, counts));
        assertEquals(Set.of(key), target);

        counts.clear();
        counts.add(key);
        assertThrows(IllegalArgumentException.class, () -> N.addAll(counts, reverse));
        assertEquals(Integer.MAX_VALUE, counts.getCount(key));

        final List<CountedKey> list = new ArrayList<>();
        assertThrows(ArithmeticException.class, () -> N.addAll(list, reverse));
        assertThrows(ArithmeticException.class, () -> N.insertAll(list, 0, counts));
        assertThrows(ArithmeticException.class, () -> N.insertAll(list, 0, repeated));
        assertTrue(list.isEmpty());

        final List<CountedKey> part = Collections.nCopies(3, key);
        assertTrue(N.addAll(list, part));
        assertTrue(N.insertAll(list, 1, part));
        assertTrue(N.insertAll(list, list.size(), part));
        assertEquals(Collections.nCopies(9, key), list);
    }

    @Test
    void customBulkReceiversCanChangeTheSnapshotAndFailAfterPartialInsertion() {
        final UnsupportedOperationException failure = new UnsupportedOperationException();
        final List<String> target = new ArrayList<>() {
            @Override
            public boolean addAll(final Collection<? extends String> values) {
                return addAll(size(), values);
            }

            @Override
            public boolean addAll(final int index, final Collection<? extends String> values) {
                assertSame(ArrayList.class, values.getClass());
                add(index, values.iterator().next());
                values.clear();
                throw failure;
            }
        };
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("first", 3);
        counts.add("last");
        assertSame(failure, assertThrows(UnsupportedOperationException.class, () -> N.addAll(target, counts)));
        assertEquals(List.of("first"), target);
        assertEquals(List.of("first", "first", "first", "last"), new ArrayList<>(counts));
        final List<String> repeated = Collections.nCopies(266, "before");
        assertSame(failure, assertThrows(UnsupportedOperationException.class, () -> N.insertAll(target, 0, repeated)));
        assertEquals(List.of("before", "first"), target);
        assertEquals(266, repeated.size());
    }

    @Test
    void repeatedIteratorAdditionsSnapshotBeforeMutatingTheDestination() {
        final List<String> list = new ArrayList<>(List.of("initial"));
        final ObjIterator<String> source = Iterators.repeat("x", Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.addAll(list, source));
        assertEquals(List.of("initial"), list);
        assertEquals(Long.MAX_VALUE, source.count());

        final Set<String> set = new HashSet<>(Set.of("other"));
        final ObjIterator<String> additions = Iterators.repeat("x", Long.MAX_VALUE);
        assertTrue(N.addAll(set, additions));
        assertFalse(additions.hasNext());
        assertEquals(Set.of("other", "x"), set);

        final ObjIterator<String> removals = Iterators.repeat("x", Long.MAX_VALUE);
        assertTrue(N.removeAll(set, removals));
        assertFalse(removals.hasNext());
        assertEquals(Set.of("other"), set);

        final ObjIterator<String> delayed = Iterators.repeat("skipped", Long.MAX_VALUE);
        assertTrue(N.addAll(set, delayed.skip(2).limit(Long.MAX_VALUE - 8)));
        assertEquals(6, delayed.count());
        final ObjListIterator<String> skipped = ObjListIterator.of(Collections.nCopies(Integer.MAX_VALUE, "skipped")).skip(3);
        assertTrue(N.removeAll(set, ObjIterator.of(skipped)));
        assertFalse(skipped.hasNext());
        assertEquals(Set.of("other"), set);

        assertTrue(N.addAll(list, Iterators.repeat("v", 512)));
        assertEquals(Collections.nCopies(512, "v"), list.subList(1, 513));
    }

    @Test
    void aCustomComparatorCanRejectARepeatedMiss() {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException rejected = new IllegalStateException();
        final Set<Integer> target = new java.util.TreeSet<>((probe, key) -> {
            if (probe == 1 && calls.incrementAndGet() == 2) {
                throw rejected;
            }
            return Integer.compare(probe, key);
        });
        target.add(2);
        final Multiset<Integer> repetitions = Multiset.of(1, 1, 1);

        for (final Collection<Integer> source : List.of(repetitions, Collections.nCopies(3, 1))) {
            calls.set(0);
            assertSame(rejected, assertThrows(IllegalStateException.class, () -> N.removeAll(target, source)));
            assertEquals(2, calls.get());
            assertEquals(Set.of(2), target);
        }

        calls.set(0);
        assertSame(rejected, assertThrows(IllegalStateException.class, () -> N.removeAll(target, repetitions.iterator())));
        assertEquals(2, calls.get());
        assertEquals(Set.of(2), target);
    }

    @Test
    void repeatedSetRemovalsPreserveDistinctMatchesAndCustomProbes() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        final List<java.util.Date> repeated = Collections.nCopies(Integer.MAX_VALUE, date);
        final Multiset<java.util.Date> counts = new Multiset<>();
        counts.add(date, Integer.MAX_VALUE);
        final java.util.Date other = new java.util.Date(5);
        for (final Collection<java.util.Date> values : List.of(repeated, counts)) {
            final Set<java.util.Date> target = new java.util.LinkedHashSet<>(List.of(date, stamp, other));
            assertTrue(N.removeAll(target, values));
            assertEquals(Set.of(other), target);
            assertFalse(N.removeAll(target, values));
        }

        final AtomicInteger probes = new AtomicInteger();
        final Set<Integer> custom = new HashSet<>(Set.of(1, 2)) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean remove(final Object value) {
                probes.incrementAndGet();
                return super.remove(value);
            }
        };
        assertTrue(N.removeAll(custom, Collections.nCopies(5, 1)));
        assertEquals(5, probes.get());
        assertEquals(Set.of(2), custom);

        custom.add(1);
        probes.set(0);
        final Multiset<Integer> repetitions = new Multiset<>();
        repetitions.add(1, 5);
        assertTrue(N.removeAll(custom, repetitions));
        assertEquals(5, probes.get());
        assertEquals(Set.of(2), custom);
    }

    @Test
    void repeatedRemovalUsesTheReceiversMembershipRuleForEachOccurrence() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        final java.util.Date other = new java.util.Date(5);
        final Multiset<java.util.Date> dates = Multiset.of(date, date);
        final Set<java.util.Date> custom = Collections.newSetFromMap(new LinkedHashMap<>());
        final Set<java.util.Date> concurrent = new java.util.concurrent.CopyOnWriteArraySet<>();

        // A Date can match both objects, while Timestamp.equals(Date) is false.
        for (final Set<java.util.Date> target : List.of(custom, concurrent)) {
            target.add(date);
            target.add(stamp);
            target.add(other);
            assertEquals(3, target.size());
            assertTrue(N.removeAll(target, dates));
            assertEquals(Set.of(other), target);
        }

        // A list checks argument.contains(element), reversing the equality call.
        final List<java.util.Date> list = new ArrayList<>(List.of(stamp, other));
        assertFalse(N.removeAll(list, dates));
        assertEquals(List.of(stamp, other), list);
        assertTrue(N.removeAll(list, Multiset.of(stamp)));
        assertEquals(List.of(other), list);
    }

    @Test
    void oneSidedEqualityCanRemoveMoreThanOneHashSetEntry() {
        // Model a probe that matches several mutually distinct stored keys in one hash bucket.
        record Key(int value) implements Comparable<Object> {
            @Override
            public int hashCode() {
                return 0;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof Key other && (value == -1 || value == other.value);
            }

            @Override
            public int compareTo(final Object obj) {
                return obj instanceof Key other ? Integer.compare(value, other.value) : 0;
            }
        }
        final Set<Key> target = new HashSet<>(List.of(new Key(1), new Key(2), new Key(3)));
        final Multiset<Key> probes = new Multiset<>();
        probes.add(new Key(-1), 2);
        assertTrue(N.removeAll(target, probes));
        assertEquals(1, target.size());

        // Reverse ordering calls the stored key's compareTo, even for a String probe.
        final Set<Key> reversed = new java.util.TreeSet<>(Comparator.reverseOrder());
        reversed.addAll(List.of(new Key(1), new Key(2), new Key(3)));
        assertTrue(N.removeAll(reversed, Multiset.of("probe", "probe")));
        assertEquals(1, reversed.size());
    }

    @Test
    void repeatedSetRemovalsSnapshotKeysAndCountsBeforeInvokingCustomCode() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("first", 2);
        values.add("last", 3);
        final List<Object> calls = new ArrayList<>();
        final AtomicInteger emptyChecks = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException();
        final Set<String> target = new HashSet<>(Set.of("first", "last")) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isEmpty() {
                emptyChecks.incrementAndGet();
                return super.isEmpty();
            }

            @Override
            public boolean remove(final Object value) {
                values.clear();
                calls.add(value);
                if (calls.size() > 4) {
                    throw new AssertionError("Probed an empty receiver");
                }
                if (calls.size() == 3) {
                    throw failure;
                }
                return super.remove(value);
            }
        };
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.removeAll(target, values)));
        assertEquals(List.of("first", "first", "last"), calls);
        assertEquals(Set.of("last"), target);

        values.add("last", Integer.MAX_VALUE);
        emptyChecks.set(0);
        assertTrue(N.removeAll(target, values));
        assertEquals(2, emptyChecks.get());
        assertTrue(target.isEmpty());
        assertEquals(4, calls.size());
    }

    @Test
    void mixedRepeatedSetProbesStayCompactAndKeepEqualReferencesDistinct() {
        final String first = new String("first");
        final String last = new String("last");
        final String other = new String("first");
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add(first, Integer.MAX_VALUE);
        values.add(last, Integer.MAX_VALUE);

        for (final Set<String> target : List.of(new HashSet<String>(), new java.util.TreeSet<String>(), new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER),
                new java.util.concurrent.ConcurrentSkipListSet<String>(), new java.util.concurrent.CopyOnWriteArraySet<String>())) {
            target.addAll(List.of(first, last, "keep"));
            final ObjIterator<String> all = cappedReads(values.iterator());
            assertTrue(N.removeAll(target, all));
            assertFalse(all.hasNext());
            assertEquals(Set.of("keep"), target);
            assertFalse(N.removeAll(target, values));
        }

        final Set<String> target = new IdentityHashSet<>();
        target.addAll(List.of(first, last, other));
        final ObjIterator<String> all = cappedReads(values.iterator());
        assertTrue(N.removeAll(target, all.skip(1).limit(Integer.MAX_VALUE)));
        assertEquals(1, target.size());
        assertSame(other, target.iterator().next());
        assertEquals(Integer.MAX_VALUE - 1L, all.count());
    }

    @Test
    void lastElementsConsumesOnlyTheSelectedRunsAndPreservesReferenceIdentity() {
        final String first = new String("same");
        final String second = new String("same");
        final ObjIterator<String> remaining = Iterators.repeat(second, Long.MAX_VALUE);
        final ObjIterator<String> source = cappedReads(
                Iterators.concat(Iterators.repeat(first, Long.MAX_VALUE), remaining.limit(2), ObjIterator.of((String) null)));

        final List<String> result = N.lastElements((Iterable<String>) () -> source, 5);
        assertEquals(ArrayList.class, result.getClass());
        assertEquals(Arrays.asList(first, first, second, second, null), result);
        assertSame(first, result.get(1));
        assertSame(second, result.get(2));
        assertFalse(source.hasNext());
        assertEquals(Long.MAX_VALUE - 2, remaining.count());
        result.clear();
    }

    @Test
    void lastElementsHandlesLongRunsLoadedAfterTheFirstRead() {
        final ObjIterator<Integer> expanded = cappedReads(Iterators.repeatElements(Arrays.asList(1, null, 3), Long.MAX_VALUE));
        assertEquals(List.of(3, 3), N.lastElements(expanded, 2));
        assertFalse(expanded.hasNext());

        // The advertised prefix is capped at Long.MAX_VALUE. Its last element can
        // still be followed by many more batches from this same repeated value.
        final ObjIterator<String> cycles = cappedReads(Iterators.cycle(Collections.nCopies(50, "x"), Long.MAX_VALUE));
        assertEquals(List.of("x", "x"), N.lastElements(cycles, 2));
        assertFalse(cycles.hasNext());
    }

    @Test
    void lastElementsUsesExactMultiplicitiesAndChecksOnlyTheSelectedSize() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", Integer.MAX_VALUE);
        counts.add(null, Integer.MAX_VALUE);
        counts.add("z");

        final List<String> expected = Arrays.asList(null, null, "z");
        assertEquals(expected, N.lastElements(cappedReads(counts.iterator()), 3));
        assertEquals(expected, N.lastElements(ImmutableCollection.wrap(counts), 3));
        assertEquals(expected, N.lastElements(counts, 3));
        assertThrows(ArithmeticException.class, () -> N.lastElements(counts, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.lastElements(ImmutableCollection.wrap(counts), Integer.MAX_VALUE - 1));

        final List<String> copies = Collections.nCopies(Integer.MAX_VALUE, "x");
        assertEquals(List.of("x", "x"), N.lastElements(ImmutableCollection.wrap(copies), 2));
        assertThrows(ArithmeticException.class, () -> N.lastElements(copies, Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.lastElements(ImmutableList.wrap(copies).reversed(), Integer.MAX_VALUE - 1));
        assertThrows(ArithmeticException.class, () -> N.lastElements(ImmutableCollection.wrap(copies), Integer.MAX_VALUE));
        assertEquals(List.of("x", "x"), N.lastElements(Iterators.repeat("x", 2), Integer.MAX_VALUE));
    }

    @Test
    void lastElementsDelaysExpansionUntilTheSuffixIsKnown() {
        final ObjIterator<Integer> tooLarge = cappedReads(Iterators.concat(Iterators.repeat(1, N.MAX_ARRAY_SIZE), Iterators.repeat(2, 50)));
        assertThrows(ArithmeticException.class, () -> N.lastElements(tooLarge, Integer.MAX_VALUE));
        assertEquals(2, tooLarge.next());

        // A nearly full first run must stay compact while the next input is opened.
        final IllegalStateException failure = new IllegalStateException();
        final ObjIterator<Integer> failing = cappedReads(Iterators.concat(Iterators.repeat(1, N.MAX_ARRAY_SIZE), ObjIterator.defer(() -> {
            throw failure;
        })));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.lastElements(failing, Integer.MAX_VALUE)));

        final ObjIterator<Integer> untouched = Iterators.repeat(1, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.lastElements(untouched, Integer.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, untouched.count());
    }

    @Test
    void lastElementsDoesNotTrustASaturatedSizeHintForStorage() {
        final Collection<String> shortened = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return List.of("x", "y").iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertEquals(List.of("x", "y"), N.lastElements(shortened, Integer.MAX_VALUE));
        assertEquals(List.of("x", "y"), N.lastElements(shortened, Integer.MAX_VALUE - 1));
    }

    @Test
    void lastElementsSkipsNestedRepeatProductsAndRespectsSharedLimits() {
        final ObjIterator<Integer> one = cappedReads(Iterators.repeat(1, Long.MAX_VALUE));
        final ObjIterator<Integer> product = Iterators.repeatElements((Iterable<Integer>) () -> one, Long.MAX_VALUE);
        assertEquals(List.of(1, 1, 1), N.lastElements(product, 3));
        assertFalse(one.hasNext());
        assertFalse(product.hasNext());

        final ObjIterator<Integer> raw = cappedReads(Iterators.repeat(2, Long.MAX_VALUE));
        final ObjIterator<Integer> triples = Iterators.repeatElements((Iterable<Integer>) () -> raw, 3);
        assertEquals(List.of(2, 2), N.lastElements(triples.limit(1_000_001), 2));
        assertEquals(Long.MAX_VALUE - 333_334, raw.count());
        assertEquals(2, triples.next()); // The limit consumed two copies of the last input.
        assertFalse(triples.hasNext());
    }

    @Test
    void lastElementsRejectsAnOversizedCycleEvenWhenItFitsTheLimit() {
        final int rounds = Integer.MAX_VALUE / 2;
        final ObjIterator<Integer> fixed = Iterators.cycle(List.of(4, 5), rounds);
        assertThrows(ArithmeticException.class, () -> N.lastElements(fixed, Integer.MAX_VALUE));
        assertEquals(2L * rounds, fixed.count());
        assertThrows(ArithmeticException.class, () -> N.lastElements(Iterators.cycleToSize(List.of(4, 5), Integer.MAX_VALUE), Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.lastElements(Iterators.cycle(new ArrayList<>(List.of(4, 5)), rounds), Integer.MAX_VALUE));
    }

    @Test
    void lastElementsPreservesNextFailureAfterAlmostFullRun() {
        final IllegalStateException failure = new IllegalStateException();
        final Iterator<Integer> failing = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                throw failure;
            }
        };
        final ObjIterator<Integer> joined = cappedReads(Iterators.concat(Iterators.repeat(3, N.MAX_ARRAY_SIZE), failing));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.lastElements(joined, Integer.MAX_VALUE)));
    }

    @Test
    void lastElementsRecognizesNestedRunsBehindShortPrefixesAndBounds() {
        for (int before = 1; before <= 12; before++) {
            final ObjIterator<Integer> input = cappedReads(Iterators.repeat(8, Long.MAX_VALUE));
            final ObjIterator<Integer> expanded = Iterators.repeatElements((Iterable<Integer>) () -> input, 4);
            final ObjIterator<Integer> source = Iterators.concat(Iterators.repeat(1, before), expanded.limit(1_000_001), ObjIterator.of(9));
            assertEquals(List.of(8, 8, 9), N.lastElements(source, 3));
            assertEquals(Long.MAX_VALUE - 250_001, input.count());
            assertEquals(List.of(8, 8, 8), expanded.toList());
        }
    }

    @Test
    void lastElementsCountsACycleTogetherWithTheValuesBeforeIt() {
        final ObjIterator<Integer> cycle = Iterators.cycleToSize(List.of(1, 2), N.MAX_ARRAY_SIZE);
        assertThrows(ArithmeticException.class, () -> N.lastElements(Iterators.concat(ObjIterator.of(3), cycle), Integer.MAX_VALUE));
        assertEquals(N.MAX_ARRAY_SIZE, cycle.count());
    }

    private static <T> ObjIterator<T> cappedReads(final ObjIterator<T> input) {
        return new ObjIterator<>() {
            private int reads;

            @Override
            public boolean hasNext() {
                return input.hasNext();
            }

            @Override
            public T next() {
                if (++reads > 20) {
                    throw new AssertionError("Expanded a compact run");
                }
                return input.next();
            }

            @Override
            long repeatedPrefixSize() {
                return input.repeatedPrefixSize();
            }

            @Override
            long advanceBatch(final long limit) {
                return input.advanceBatch(limit);
            }

            @Override
            public long count() {
                return input.count();
            }
        };
    }

    @Test
    void setCopiesSkipMixedScalarRunsWithoutLosingLaterKeys() {
        final Multiset<String> probes = new Multiset<>(LinkedHashMap.class);
        probes.add("first", Integer.MAX_VALUE);
        probes.add(null, Integer.MAX_VALUE);
        probes.add("last", Integer.MAX_VALUE);
        final List<String> target = new ArrayList<>(Arrays.asList("keep", "first", "last", null));
        assertTrue(N.removeAll(target, cappedReads(probes.iterator())));
        assertEquals(List.of("keep"), target);

        final String first = new String("same");
        final String second = new String("same");
        final ObjIterator<String> input = cappedReads(Iterators.concat(Iterators.repeat(first, Long.MAX_VALUE), Iterators.repeat(second, 12)));
        final Set<String> byIdentity = N.toCollection(input, IdentityHashSet::new);
        assertFalse(input.hasNext());
        assertEquals(2, byIdentity.size());
        assertTrue(byIdentity.contains(first));
        assertTrue(byIdentity.contains(second));

        final ObjIterator<Double> numbers = cappedReads(Iterators.concat(Iterators.repeat(0.0, Long.MAX_VALUE), Iterators.repeat(-0.0, 17),
                Iterators.repeat(Double.NaN, 50), Iterators.repeat(Double.longBitsToDouble(0x7ff8000000000001L), 21)));
        assertEquals(Set.of(0.0, -0.0, Double.NaN), N.toSet(numbers));
    }

    @Test
    void insertingAnUnseenScalarCanRebalanceEarlierKeysAndMoveASharedCursor() {
        record Collision(int value, ObjIterator<String> shared) implements Comparable<Collision> {
            @Override
            public int hashCode() {
                return 0;
            }

            @Override
            public int compareTo(final Collision other) {
                Iterators.advance(shared, 2);
                return Integer.compare(value, other.value);
            }
        }

        // The empty string hashes to the same bucket. Inserting it can trigger a
        // tree conversion and comparisons of earlier keys. The tail must survive
        // whether or not this JDK actually performs that conversion here.
        final ObjIterator<String> shared = Iterators.repeat("", 3);
        final Object[] prefix = new Object[11];
        for (int i = 0; i < 10; i++) {
            prefix[i] = new Collision(i, shared);
        }
        prefix[10] = prefix[0];
        final ObjIterator<Object> input = Iterators.concat(ObjIterator.of(prefix), shared, ObjIterator.just("tail"));
        assertTrue(N.toSet(input).contains("tail"));
        assertFalse(input.hasNext());
    }

    @Test
    void mixedSetCopiesPreserveCustomCallbacksAndFailedHashProgress() {
        final IllegalStateException failure = new IllegalStateException();
        class Key {
            ObjIterator<Object> input;
            int hashes;

            @Override
            public int hashCode() {
                if (++hashes == 1) {
                    assertSame(this, input.next());
                } else {
                    throw failure;
                }
                return 1;
            }
        }
        final Key key = new Key();
        key.input = Iterators.concat(Iterators.repeat(key, 4), ObjIterator.just("tail"));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.toSet(key.input)));
        assertSame(key, key.input.next());
        assertEquals("tail", key.input.next());
        assertFalse(key.input.hasNext());

        final List<Integer> added = new ArrayList<>();
        final Set<Integer> custom = new HashSet<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final Integer value) {
                added.add(value);
                return super.add(value);
            }
        };
        final ObjIterator<Integer> values = Iterators.concat(Iterators.repeat(1, 4), Iterators.repeat(2, 3));
        assertSame(custom, N.toCollection(values, () -> custom));
        assertEquals(List.of(1, 1, 1, 1, 2, 2, 2), added);
    }

    @Test
    void repeatedRemovalWaitsForTheWholeSourceBeforeMutation() {
        final IllegalStateException failure = new IllegalStateException();
        final Set<String> target = new HashSet<>(Set.of("keep"));
        final ObjIterator<String> repeated = Iterators.repeat("keep", Long.MAX_VALUE);
        final ObjIterator<String> values = Iterators.concat(repeated, ObjIterator.defer(() -> {
            throw failure;
        }));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.removeAll(target, values)));
        assertFalse(repeated.hasNext());
        assertEquals(Set.of("keep"), target);
    }

    @Test
    void repeatedPrefixesDoNotOverflowAnIntCounterWhenCollectingTheSmallIntersection() {
        final String first = new String("a");
        final String second = new String("a");
        final int max = Integer.MAX_VALUE;
        final Collection<String> extended = withSuffix(first, max + 1L, List.of("tail"));
        assertEquals(List.of(), N.intersection(Collections.nCopies(max, "b"), extended));
        assertEquals(List.of("tail"), N.intersection(extended, List.of("tail")));
        assertSame(first, N.intersection(extended, List.of(second)).getFirst());
        assertSame(second, N.intersection(List.of(second), extended).getFirst());
        assertEquals(List.of(first, "tail"), N.intersection(List.of(extended, List.of("tail", second), extended)));
        assertThrows(ArithmeticException.class, () -> N.intersection(extended, Collections.nCopies(max, second)));
    }

    @Test
    void occurrenceDifferencesUseOnlyExactSizesToAllocateTheResult() {
        final int max = Integer.MAX_VALUE;
        final long total = 3L * max;
        final Collection<String> source = withSuffix("a", total, List.of("left"));
        final Multiset<String> other = new Multiset<>(java.util.IdentityHashMap.class);
        for (int i = 0; i < 3; i++) {
            other.add(new String("a"), max);
        }
        other.add("right");
        assertEquals(List.of("left"), N.difference(source, other));
        assertEquals(List.of("right"), N.difference(other, source));
        assertEquals(List.of("left", "right"), N.symmetricDifference(source, other));
        assertEquals(List.of("right", "left"), N.symmetricDifference(other, source));

        final Collection<String> shorter = withSuffix("a", total - 1, List.of("right"));
        assertEquals(List.of("a", "left", "right"), N.symmetricDifference(source, shorter));
        assertEquals(List.of("a", "left"), N.difference(source, shorter));
        assertEquals(List.of("a", "right"), N.difference(other, withSuffix("a", total - 1, List.of())).stream().sorted().toList());
    }

    @Test
    void cannotMaterializeASaturatedResultEvenWithoutExclusions() {
        final Collection<String> source = withSuffix("a", Integer.MAX_VALUE, List.of("tail"));
        assertThrows(ArithmeticException.class, () -> N.difference(source, List.of()));
        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(null, source));
        assertThrows(ArithmeticException.class, () -> N.intersection(List.of(source)));
        assertThrows(ArithmeticException.class, () -> N.difference(source, List.of("missing")));
        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(List.of("missing"), source));
    }

    @Test
    void comparingSaturatedIteratorsCountsTheSuffixBeyondTheReportedSize() {
        final long n = 2L * Integer.MAX_VALUE;
        final Collection<String> source = withSuffix("x", n, List.of("tail"));
        final Collection<String> same = withSuffix(new String("x"), n, List.of("tail"));
        final Collection<String> more = withSuffix("x", n + 1, List.of("tail"));
        assertTrue(N.containsSameElements(source, same));
        assertFalse(N.containsSameElements(source, more));
        assertTrue(N.isSubCollection(same, source));
        assertTrue(N.isProperSubCollection(source, more));
        assertFalse(N.isProperSubCollection(more, same));
        assertTrue(N.isSubCollection(List.of("tail"), source));
        assertFalse(N.isSubCollection(List.of("missing"), source));
    }

    @Test
    void smallDifferencesRemainExactBeyondTheLongLimit() {
        final Collection<String> oneMore = withSuffix("a", Long.MAX_VALUE, List.of("a"));
        final String extra = new String("a");
        final Collection<String> twoMore = withSuffix("a", Long.MAX_VALUE, List.of("a", extra));
        assertFalse(N.containsSameElements(oneMore, twoMore));
        assertTrue(N.isProperSubCollection(oneMore, twoMore));
        assertTrue(N.isSubCollection(oneMore, twoMore));
        assertSame(extra, N.difference(twoMore, oneMore).getFirst());
        assertSame(extra, N.symmetricDifference(oneMore, twoMore).getFirst());
        assertTrue(N.difference(oneMore, twoMore).isEmpty());
        assertEquals(List.of(), N.intersection(List.of(oneMore, twoMore, List.of("b"))));
    }

    @Test
    void exactInputSizesCanAlsoContainLongRepeatedPrefixes() {
        for (final int n : new int[] { 65_536, Integer.MAX_VALUE - 17, Integer.MAX_VALUE - 1 }) {
            final Collection<String> left = withSuffix("a", n - 1, List.of("left"));
            final Collection<String> right = withSuffix("a", n - 1, List.of("right"));
            assertFalse(N.containsSameElements(left, right));
            assertTrue(N.containsSameElements(left, withSuffix("a", n - 1, List.of("left"))));
            assertTrue(N.isSubCollection(List.of("left"), left));
            assertFalse(N.isProperSubCollection(List.of("right"), left));
            assertEquals(List.of("left"), N.intersection(left, List.of("left")));
            assertEquals(List.of("left"), N.difference(left, right));
            assertEquals(List.of("left", "right"), N.symmetricDifference(left, right));
        }
    }

    @Test
    void repeatedInputsStopAtTheDecisiveOccurrence() {
        final ObjIterator<String> first = Iterators.repeat("a", 100);
        assertTrue(N.isSubCollection(Collections.nCopies(53, "a"), repeatedInput(100, () -> first)));
        assertEquals(47, first.count());

        final ObjIterator<String> second = Iterators.repeat("a", 100);
        final Collection<String> expected = repeatedInput(100, () -> Iterators.concat(Iterators.repeat("a", 53), Iterators.repeat("b", 47)));
        assertFalse(N.containsSameElements(expected, repeatedInput(100, () -> second)));
        assertEquals(46, second.count());

        final ObjIterator<String> third = Iterators.repeat("a", 100);
        assertEquals(Collections.nCopies(53, "a"), N.intersection(repeatedInput(100, () -> third), Collections.nCopies(53, "a")));
        assertEquals(47, third.count());
    }

    @Test
    void weightedMultisetAdditionConsumesTheOverflowingItemAndKeepsTheAcceptedCount() {
        final Multiset<String> target = new Multiset<>();
        target.add("a", 3);
        final int increment = 7;
        final int accepted = (Integer.MAX_VALUE - 3) / increment;
        final ObjIterator<String> source = Iterators.repeat("a", accepted + 42);
        assertThrows(IllegalArgumentException.class, () -> target.addAll(repeatedInput(accepted + 42, () -> source), increment));
        assertEquals(3 + accepted * increment, target.getCount("a"));
        assertEquals(41, source.count());
        final Iterable<String> values = () -> cappedReads(Iterators.repeat("a", Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, new Multiset<>(values).getCount("a"));
    }

    @Test
    void repeatedAdditionsPreserveCustomMapAndElementCallbacks() {
        final AtomicInteger lookups = new AtomicInteger();
        final Map<String, MutableInt> map = new java.util.HashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public MutableInt get(final Object key) {
                lookups.incrementAndGet();
                return super.get(key);
            }
        };
        final Multiset<String> target = new Multiset<>(() -> map);
        assertTrue(target.addAll(withSuffix("a", 8, List.of("tail"))));
        assertEquals(9, lookups.get());

        final CountedKey key = new CountedKey();
        final Multiset<CountedKey> normal = new Multiset<>();
        normal.add(key);
        final int before = key.hashCalls;
        assertTrue(normal.addAll(withSuffix(key, 8, List.of())));
        assertEquals(8, key.hashCalls - before);
    }

    @Test
    void deferredCopiesPreserveInterleavedSingletonsAcrossBothSides() {
        final int max = Integer.MAX_VALUE;
        final Collection<String> left = repeatedInput(max, () -> Iterators.concat(Iterators.repeat("common", max), ObjIterator.just("start"),
                Iterators.repeat("a", 3), ObjIterator.just("middle"), Iterators.repeat("b", 2), ObjIterator.just("end")));
        final Collection<String> right = repeatedInput(max,
                () -> Iterators.concat(Iterators.repeat("common", max), Iterators.repeat("c", 2), ObjIterator.just("last")));
        assertEquals(List.of("start", "a", "a", "a", "middle", "b", "b", "end"), N.difference(left, right));
        assertEquals(List.of("start", "a", "a", "a", "middle", "b", "b", "end", "c", "c", "last"), N.symmetricDifference(left, right));
        assertEquals(List.of("c", "c", "last", "start", "a", "a", "a", "middle", "b", "b", "end"), N.symmetricDifference(right, left));

        // Each half alone would fit the list size limit. Expanding either before checking
        // the second would require gigabytes of heap just to discover the overflow.
        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(withSuffix("a", 1L << 30, List.of()), withSuffix("b", 1L << 30, List.of())));
    }

    @Test
    void repeatedCountsRespectTheIdentityAndOrderOfStandardBackingMaps() {
        final String first = new String("same");
        final String last = new String("same");
        final int n = Integer.MAX_VALUE - 5;
        final Collection<String> source = withSuffix(first, n, List.of("middle", last));
        final Multiset<String> identity = new Multiset<>(java.util.IdentityHashMap.class);
        assertTrue(identity.addAll(source));
        assertEquals(n, identity.getCount(first));
        assertEquals(1, identity.getCount(last));

        final Multiset<String> ordered = new Multiset<>(LinkedHashMap.class);
        assertTrue(ordered.addAll(source));
        assertEquals(n + 1, ordered.getCount(first));
        assertEquals(List.of("same", "middle"), new ArrayList<>(ordered.elementSet()));
        assertSame(first, ordered.iterator().next());

        final Multiset<String> concurrent = new Multiset<>(java.util.concurrent.ConcurrentHashMap.class);
        assertTrue(concurrent.addAll(source));
        assertEquals(n + 1, concurrent.getCount(last));
    }

    @Test
    void intersectionAndDifferencesSkipSaturatedRunsInBothInputs() {
        final CountedKey common = new CountedKey();
        final CountedKey left = new CountedKey();
        final CountedKey right = new CountedKey();
        final Multiset<CountedKey> a = new Multiset<>(LinkedHashMap.class);
        a.add(common, Integer.MAX_VALUE);
        a.add(left);
        final Multiset<CountedKey> b = new Multiset<>(LinkedHashMap.class);
        b.add(common, Integer.MAX_VALUE - 1);
        b.add(right);

        assertEquals(List.of(left), N.intersection(List.of(left), a));
        assertEquals(List.of(left), N.intersection(a, List.of(left)));
        assertEquals(List.of(common, left), N.difference(a, b));
        assertEquals(List.of(right), N.difference(b, a));
        assertEquals(List.of(common, left, right), N.symmetricDifference(a, b));
        assertEquals(List.of(right, common, left), N.symmetricDifference(b, a));
        assertEquals((long) Integer.MAX_VALUE + 1, a.sumOfOccurrences());
        assertEquals(Integer.MAX_VALUE, b.sumOfOccurrences());
    }

    @Test
    void occurrenceCountsCanExceedIntegerMaxValueAcrossEqualKeys() {
        final Multiset<String> a = new Multiset<>(Suppliers.ofIdentityHashMap());
        a.add(new String("key"), Integer.MAX_VALUE);
        a.add(new String("key"), 4);
        final Multiset<String> b = new Multiset<>(Suppliers.ofIdentityHashMap());
        b.add(new String("key"), Integer.MAX_VALUE);
        b.add(new String("key"), 2);

        assertEquals(List.of("key", "key"), N.difference(a, b));
        assertEquals(List.of(), N.difference(b, a));
        assertEquals(List.of("key", "key"), N.symmetricDifference(a, b));
        assertEquals(List.of("key", "key"), N.intersection(List.of("key", "key"), b));
        assertThrows(ArithmeticException.class, () -> N.intersection(a, b));
        assertThrows(ArithmeticException.class, () -> N.difference(a, List.of("absent")));
        assertThrows(ArithmeticException.class, () -> N.exclude(a, "absent"));
    }

    @Test
    void manyWayIntersectionExpandsOnlyTheFinalResult() {
        final String first = new String("same");
        final Multiset<String> a = new Multiset<>();
        a.add(first, Integer.MAX_VALUE);
        final Multiset<String> b = new Multiset<>();
        b.add("same", Integer.MAX_VALUE);
        final List<String> c = List.of("same", "same", "other");

        final List<String> result = N.intersection(List.of(a, b, c));
        assertEquals(List.of(first, first), result);
        assertSame(first, result.getFirst());
        assertSame(first, result.getLast());
        assertEquals(result, N.intersection(List.of(c, a, b, c)));
        assertThrows(ArithmeticException.class, () -> N.intersection(List.of(a)));
    }

    @Test
    void symmetricDifferenceChecksBothSurplusesBeforeAllocatingEither() {
        final Multiset<String> a = new Multiset<>();
        a.add("left", 1_200_000_000);
        final Multiset<String> b = new Multiset<>();
        b.add("right", 1_200_000_000);

        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(a, b));
    }

    @Test
    void smallerFirstInputRetainsTheRightOccurrencesAndNulls() {
        final String first = new String("same");
        final String second = new String("same");
        final String lastOther = new String("other");
        final String[] a = { first, "other", null, second };
        final String[] b = { "same", "other", "one", lastOther, null, "two" };
        final List<String> matches = N.intersection(a, b);
        assertEquals(Arrays.asList(first, "other", null), matches);
        assertSame(first, matches.getFirst());
        assertSame(second, N.difference(a, b).getFirst());

        final List<String> surplus = N.symmetricDifference(Arrays.asList(a), Arrays.asList(b));
        assertEquals(List.of(second, "one", lastOther, "two"), surplus);
        assertSame(second, surplus.getFirst());
        assertSame(lastOther, surplus.get(2));
        assertEquals(surplus, N.symmetricDifference(a, b));
    }

    @Test
    void comparesMultisetsWhoseSizesSaturateAtIntegerMaxValue() {
        final Multiset<String> subset = new Multiset<>();
        subset.add("common", Integer.MAX_VALUE - 1);
        subset.add(null, 3);

        final Multiset<String> equal = new Multiset<>();
        equal.add(null, 3);
        equal.add("common", Integer.MAX_VALUE - 1);

        final Multiset<String> moreOccurrences = new Multiset<>();
        moreOccurrences.add("common", Integer.MAX_VALUE);
        moreOccurrences.add(null, 3);

        final Multiset<String> moreElements = new Multiset<>();
        moreElements.add("common", Integer.MAX_VALUE - 1);
        moreElements.add(null, 3);
        moreElements.add("extra");

        final Multiset<String> missingOccurrences = new Multiset<>();
        missingOccurrences.add("common", Integer.MAX_VALUE);
        missingOccurrences.add(null, 2);
        missingOccurrences.add("extra", 10);

        assertEquals(Integer.MAX_VALUE, subset.size());
        assertEquals((long) Integer.MAX_VALUE + 2, subset.sumOfOccurrences());
        assertTrue(N.isSubCollection(subset, equal));
        assertFalse(N.isProperSubCollection(subset, equal));
        assertTrue(N.isSubCollection(subset, moreOccurrences));
        assertTrue(N.isProperSubCollection(subset, moreOccurrences));
        assertTrue(N.isSubCollection(subset, moreElements));
        assertTrue(N.isProperSubCollection(subset, moreElements));
        assertFalse(N.isSubCollection(subset, missingOccurrences));
        assertFalse(N.isProperSubCollection(subset, missingOccurrences));
    }

    @Test
    void comparesListOccurrencesWithSaturatedMultisetsInBothDirections() {
        final Multiset<String> large = new Multiset<>();
        large.add("common", Integer.MAX_VALUE);
        large.add("rare");

        final List<String> contained = List.of("rare", "common", "common");
        final List<String> repeatsRareElement = List.of("rare", "rare");

        assertTrue(N.isSubCollection(contained, large));
        assertTrue(N.isProperSubCollection(contained, large));
        assertFalse(N.isSubCollection(repeatsRareElement, large));
        assertFalse(N.isProperSubCollection(repeatsRareElement, large));
        assertFalse(N.isSubCollection(large, contained));
        assertFalse(N.isProperSubCollection(large, contained));
    }

    @Test
    void combinesEqualKeysFromIdentityBackedMultisetsWhenCountingOccurrences() {
        final String first = new String("same");
        final String second = new String("same");
        final Multiset<String> splitCount = new Multiset<>(Suppliers.ofIdentityHashMap());
        splitCount.add(first, Integer.MAX_VALUE);
        splitCount.add(second, 1);

        final Multiset<String> withSurplus = new Multiset<>(Suppliers.ofIdentityHashMap());
        withSurplus.add(first, Integer.MAX_VALUE);
        withSurplus.add(second, 2);

        assertEquals(2, splitCount.countOfDistinctElements());
        assertTrue(N.isSubCollection(splitCount, withSurplus));
        assertTrue(N.isProperSubCollection(splitCount, withSurplus));
        assertFalse(N.isSubCollection(withSurplus, splitCount));
    }

    @Test
    void repeatedListsKeepExactFrequenciesEvenAtTheMaximumSize() {
        final CountedKey key = new CountedKey();
        final List<CountedKey> full = Collections.nCopies(Integer.MAX_VALUE, key);
        final List<CountedKey> shorter = Collections.nCopies(Integer.MAX_VALUE - 1, key);
        final List<CountedKey> reversed = ImmutableList.copyOf(full).reversed();
        final Multiset<CountedKey> counts = new Multiset<>();
        counts.add(key, Integer.MAX_VALUE);

        assertTrue(N.containsSameElements(full, counts));
        assertTrue(N.containsSameElements(counts, reversed));
        assertTrue(N.isEqualCollection(reversed, full));
        assertFalse(N.containsSameElements(shorter, full));
        assertTrue(N.isSubCollection(full, counts));
        assertTrue(N.isSubCollection(counts, reversed));
        assertTrue(N.isProperSubCollection(shorter, reversed));
        assertFalse(N.isProperSubCollection(full, reversed));

        counts.add(new CountedKey());
        assertFalse(N.containsSameElements(full, counts));
        assertTrue(N.isProperSubCollection(full, counts));
        assertFalse(N.isSubCollection(counts, full));
    }

    @Test
    void repeatedListComparisonsUseElementEqualityRegardlessOfTheMultisetMap() {
        final String first = new String("same");
        final String last = new String("same");
        final Multiset<String> byIdentity = new Multiset<>(Suppliers.ofIdentityHashMap());
        byIdentity.add(first, 3);
        byIdentity.add(last, 2);
        final List<String> copies = Collections.nCopies(5, "same");

        assertTrue(N.containsSameElements(copies, byIdentity));
        assertTrue(N.containsSameElements(byIdentity, copies));
        assertTrue(N.isSubCollection(copies, byIdentity));
        assertTrue(N.isSubCollection(byIdentity, copies));
        assertEquals(List.of(), N.symmetricDifference(copies, byIdentity));
        assertSame(first, N.intersection(Collections.nCopies(2, first), byIdentity).getFirst());
        assertSame(last, N.difference(Collections.nCopies(6, last), byIdentity).getFirst());

        final Multiset<String> insensitive = new Multiset<>(() -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        insensitive.add("Same", 3);
        insensitive.add("same", 2);
        assertFalse(N.containsSameElements(insensitive, copies));
        assertFalse(N.isSubCollection(copies, insensitive));
        assertTrue(N.containsSameElements(insensitive, Collections.nCopies(5, "Same")));
        assertEquals(Arrays.asList(null, null), N.intersection(Collections.nCopies(3, null), Arrays.asList(null, "x", null)));
    }

    @Test
    void exactOccurrenceLookupConsumesEachRunAndStopsAtTheFirstSurplus() {
        final String value = new String("value");
        final List<Object> items = Arrays.asList(value, value, 7, 7, null, null, false, false, 0.0d, -0.0d, Double.NaN, Double.NaN);
        final List<Object> shuffled = new ArrayList<>(items.reversed());
        assertTrue(N.containsSameOccurrences(items, shuffled));
        shuffled.set(0, Double.longBitsToDouble(0x7ff8000000000001L));
        assertTrue(N.containsSameOccurrences(items, shuffled));
        shuffled.set(2, 0.0d);
        assertFalse(N.containsSameOccurrences(items, shuffled));
        assertFalse(N.containsSameOccurrences(items, items.subList(0, items.size() - 1)));
        assertFalse(N.containsSameOccurrences(List.of(value), List.of(value, value)));

        // A plain Date can consume one Timestamp after the first Date's count reaches zero.
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        assertTrue(N.containsSameOccurrences(List.of(date, stamp), List.of(date, date)));
    }

    @Test
    void repeatedExactLookupsStillInvokeCustomHashAndEqualityForEachOccurrence() {
        class Key {
            private int hashes;
            private int comparisons;

            @Override
            public int hashCode() {
                hashes++;
                return 37;
            }

            @Override
            public boolean equals(final Object obj) {
                comparisons++;
                return obj instanceof Key;
            }
        }

        final Key probe = new Key();
        final List<Key> source = Collections.nCopies(3, new Key());
        assertTrue(N.containsSameOccurrences(source, List.of(probe, probe, probe)));
        assertEquals(3, probe.hashes);
        assertEquals(3, probe.comparisons);
    }

    @Test
    void repeatedListMatchingStopsAtTheFirstSurplusFromAnUnknownCollection() {
        final CountedKey key = new CountedKey();
        final List<CountedKey> copies = Collections.nCopies(Integer.MAX_VALUE, key);
        final AtomicInteger reads = new AtomicInteger();
        final Collection<CountedKey> saturated = new AbstractCollection<>() {
            @Override
            public Iterator<CountedKey> iterator() {
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public CountedKey next() {
                        assertTrue(reads.incrementAndGet() <= 2);
                        return new CountedKey();
                    }
                };
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertFalse(N.containsSameElements(copies, saturated));
        assertFalse(N.containsSameElements(saturated, copies));
        assertEquals(2, reads.get());
    }

    @Test
    void repeatedListsExpandOnlyTheSurvivingOccurrences() {
        final CountedKey key = new CountedKey();
        final CountedKey other = new CountedKey();
        final List<CountedKey> full = Collections.nCopies(Integer.MAX_VALUE, key);
        final List<CountedKey> shorter = Collections.nCopies(Integer.MAX_VALUE - 1, key);
        final List<CountedKey> absent = Collections.nCopies(Integer.MAX_VALUE, other);

        assertEquals(List.of(), N.intersection(full, absent));
        assertEquals(List.of(key), N.difference(full, shorter));
        assertEquals(List.of(key), N.symmetricDifference(shorter, full));
        assertEquals(List.of(key), N.intersection(List.of(full, shorter, List.of(key, other))));
        assertEquals(Collections.singleton(key), N.commonSet(full, shorter));
        assertTrue(N.commonSet(full, absent).isEmpty());
        assertThrows(ArithmeticException.class, () -> N.intersection(full, shorter));
        assertThrows(ArithmeticException.class, () -> N.difference(full, List.of()));
        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(full, absent));
    }

    @Test
    void aRepeatedLookupCanMatchAnotherKeyAfterConsumingTheFirstOne() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        final List<java.util.Date> both = List.of(date, stamp);
        final List<java.util.Date> copies = Collections.nCopies(2, date);

        // Date.equals(Timestamp) and Timestamp.equals(Date) disagree. The second key only matches
        // the Date lookup once its first match has been removed.
        assertTrue(N.containsSameElements(both, copies));
        assertTrue(N.isSubCollection(both, copies));
        assertEquals(List.of(), N.difference(copies, both));
        assertSame(date, N.intersection(copies, both).getLast());
        assertEquals(2, N.commonSet(both, both).size());
    }

    @Test
    void multiInputDateIntersectionPreservesPairwiseLookupDirectionAndReferences() {
        final java.util.Date date = new java.util.Date(1234);
        final java.util.Date otherDate = new java.util.Date(1234);
        final java.util.Date stamp = new java.sql.Timestamp(1234);
        final List<List<java.util.Date>> inputs = List.of(List.of(date), List.of(stamp), List.of(date, stamp), List.of(stamp, date),
                List.of(date, otherDate, stamp), List.of(stamp, otherDate, date));

        for (final List<java.util.Date> first : inputs) {
            for (final List<java.util.Date> second : inputs) {
                for (final List<java.util.Date> third : inputs) {
                    final List<java.util.Date> expected = N.intersection(N.intersection(first, second), third);
                    final List<java.util.Date> actual = N.intersection(List.of(first, second, third));
                    assertEquals(expected.size(), actual.size());
                    for (int i = 0; i < expected.size(); i++) {
                        assertSame(expected.get(i), actual.get(i));
                    }
                }
            }
        }
    }

    @Test
    void multiInputDateIntersectionOnlyExpandsTheFinalResult() {
        final java.util.Date date = new java.util.Date(1234);
        final java.util.Date stamp = new java.sql.Timestamp(1234);
        final List<java.util.Date> dates = Collections.nCopies(Integer.MAX_VALUE, date);
        final List<java.util.Date> stamps = Collections.nCopies(Integer.MAX_VALUE, stamp);
        final List<java.util.Date> result = N.intersection(List.of(dates, stamps, List.of(date)));
        assertEquals(1, result.size());
        assertSame(date, result.getFirst());
        assertTrue(N.intersection(List.of(stamps, dates, List.of(stamp))).isEmpty());
    }

    @Test
    void multisetDateMatchingUsesTheSameLookupDirectionAsLists() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        final Multiset<java.util.Date> mixed = new Multiset<>(LinkedHashMap.class);
        mixed.add(date);
        mixed.add(stamp);
        final Multiset<java.util.Date> repeated = new Multiset<>(LinkedHashMap.class);
        repeated.add(date, 2);
        final List<java.util.Date> expanded = List.of(date, stamp);

        for (final Collection<java.util.Date> both : List.of(mixed, expanded)) {
            for (final Collection<java.util.Date> copies : List.of(repeated, Collections.nCopies(2, date))) {
                assertTrue(N.containsSameElements(both, copies));
                assertFalse(N.containsSameElements(copies, both));
                assertTrue(N.isSubCollection(both, copies));
                assertFalse(N.isSubCollection(copies, both));
                assertEquals(2, N.intersection(copies, both).size());
                assertEquals(1, N.intersection(both, copies).size());
                assertTrue(N.difference(copies, both).isEmpty());
                assertSame(stamp, N.difference(both, copies).getFirst());
                final List<java.util.Date> symmetric = N.symmetricDifference(copies, both);
                assertEquals(1, symmetric.size());
                assertSame(stamp, symmetric.getFirst());
                assertEquals(1, N.symmetricDifference(both, copies).size());
            }
        }

        repeated.add(date);
        assertTrue(N.isProperSubCollection(mixed, repeated));
        assertEquals(2, N.intersection(List.of(repeated, mixed, repeated)).size());
    }

    @Test
    void aDateCountedUnderAnExistingTimestampStillParticipatesInReverseMatching() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp first = new java.sql.Timestamp(1234);
        final java.sql.Timestamp second = new java.sql.Timestamp(1234);
        second.setNanos(first.getNanos() + 1);

        // In the first direction date is counted under first. In reverse it accepts second.
        final List<java.util.Date> result = N.symmetricDifference(Collections.nCopies(2, second), List.of(first, date));
        assertEquals(3, result.size());
        assertSame(second, result.get(0));
        assertSame(second, result.get(1));
        assertSame(first, result.get(2));
    }

    @Test
    void denseTimestampCollisionsRetainListMatchingOrder() {
        final java.util.Date date = new java.util.Date(1234);
        final Multiset<java.util.Date> grouped = new Multiset<>(LinkedHashMap.class);
        grouped.add(date);
        final List<java.util.Date> probes = new ArrayList<>();
        final int nanos = new java.sql.Timestamp(1234).getNanos();

        // Enough keys share one millisecond to trigger a tree bin on the reference JDK.
        for (int i = 1; i <= 40; i++) {
            final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
            stamp.setNanos(nanos + i);
            grouped.add(stamp);
            probes.add((i & 1) == 0 ? date : stamp);
        }
        probes.add(date);

        final List<java.util.Date> expanded = new ArrayList<>(grouped);
        final List<java.util.Date> expected = N.intersection(probes, expanded);
        final List<java.util.Date> actual = N.intersection(probes, grouped);
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertSame(expected.get(i), actual.get(i));
        }

        final java.util.Random random = new java.util.Random(593);
        probes.clear();
        probes.addAll(expanded);
        probes.add(date);
        for (int i = 0; i < 80; i++) {
            Collections.shuffle(probes, random);
            final List<java.util.Date> prefix = probes.subList(0, expanded.size());
            assertEquals(N.containsSameElements(expanded, prefix), N.containsSameElements(grouped, prefix));
            assertEquals(N.isSubCollection(expanded, probes), N.isSubCollection(grouped, probes));
            final List<java.util.Date> expectedSurplus = N.difference(probes, expanded);
            expectedSurplus.addAll(N.difference(expanded, probes));
            final List<java.util.Date> actualSurplus = N.symmetricDifference(probes, grouped);
            assertEquals(expectedSurplus.size(), actualSurplus.size());
            for (int j = 0; j < expectedSurplus.size(); j++) {
                assertSame(expectedSurplus.get(j), actualSurplus.get(j));
            }
        }
    }

    @Test
    void saturatedRepeatedDateConsumesDistinctTimestampKeys() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp stamp = new java.sql.Timestamp(1234);
        final java.sql.Timestamp another = new java.sql.Timestamp(1234);
        another.setNanos(stamp.getNanos() + 1);
        final Multiset<java.util.Date> mixed = new Multiset<>(LinkedHashMap.class);
        mixed.add(date, Integer.MAX_VALUE);
        mixed.add(stamp);
        mixed.add(another);
        final Multiset<java.util.Date> dates = new Multiset<>(java.util.IdentityHashMap.class);
        dates.add(date, Integer.MAX_VALUE);
        dates.add(new java.util.Date(1234), 2);

        assertTrue(N.isSubCollection(mixed, dates));
        assertTrue(N.containsSameElements(mixed, dates));
        assertTrue(N.difference(dates, mixed).isEmpty());
        final List<java.util.Date> rightOnly = N.difference(mixed, dates);
        assertEquals(2, rightOnly.size());
        assertSame(stamp, rightOnly.get(0));
        assertSame(another, rightOnly.get(1));
        assertEquals(rightOnly, N.symmetricDifference(dates, mixed));
    }

    @Test
    void repeatedCollectionsDoNotChangeSetMembershipOrMinimumCounts() {
        final List<CountedKey> values = Collections.nCopies(2, new CountedKey());
        final List<List<CountedKey>> inputs = Collections.nCopies(Integer.MAX_VALUE, values);
        assertEquals(values, N.intersection(inputs));
        assertEquals(Set.of(values.getFirst()), N.commonSet(ImmutableList.wrap(inputs)));
    }

    @Test
    void equalSaturatedDateCountsStayEqualWhenTheirTotalRequiresLongs() {
        final Multiset<java.util.Date> a = new Multiset<>(LinkedHashMap.class);
        final Multiset<java.util.Date> b = new Multiset<>(LinkedHashMap.class);
        for (final Multiset<java.util.Date> values : List.of(a, b)) {
            values.add(new java.util.Date(1234), Integer.MAX_VALUE);
            values.add(new java.sql.Timestamp(1234), 2);
        }

        assertTrue(N.containsSameElements(a, b));
        assertTrue(N.isSubCollection(a, b));
        assertFalse(N.isProperSubCollection(a, b));
        assertTrue(N.difference(a, b).isEmpty());
        assertTrue(N.symmetricDifference(a, b).isEmpty());
    }
}
