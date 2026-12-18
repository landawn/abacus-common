package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.AbstractCollection;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.XmlSerConfig;

class NTraversalReviewTest extends TestBase {
    private static final class FailingInput<T> implements Iterator<T> {
        private final Iterator<T> items;
        private int reads;
        private boolean exhausted;

        FailingInput(final List<T> items) {
            this.items = items.iterator();
        }

        @Override
        public boolean hasNext() {
            assertFalse(exhausted, "Unexpected probe after end");
            exhausted = !items.hasNext();
            return !exhausted;
        }

        @Override
        public T next() {
            if (reads++ == 1) {
                throw new IllegalStateException("Transient read failure");
            }

            return items.next();
        }
    }

    @Test
    void removeAllPreservesIdentityForEverySetProbe() {
        final String first = new String("same");
        final String second = new String("same");
        final Set<String> values = new IdentityHashSet<>();
        values.add(first);
        values.add(second);
        assertTrue(N.removeAll(values, first, second));
        assertTrue(values.isEmpty());

        values.add(first);
        values.add(second);
        assertTrue(N.removeAll(values, values.iterator()));
        assertTrue(values.isEmpty());
    }

    @Test
    void multiIndexRemovalPreservesOriginalIndicesAndComponentType() {
        final int[] positions = { 4, 0, 4, 2, 1 };
        assertArrayEquals(new int[] { 3, 5 }, N.removeAt(new int[] { 0, 1, 2, 3, 4, 5 }, positions));
        final Number[] input = new Integer[] { 0, 1, 2, 3, 4, 5 };
        final Number[] result = N.removeAt(input, positions);
        assertEquals(Integer[].class, result.getClass());
        assertArrayEquals(new Integer[] { 3, 5 }, result);
        assertArrayEquals(new int[] { 4, 0, 4, 2, 1 }, positions);
    }

    @Test
    void largeMultisetsAreProcessedByKey() {
        final Multiset<String> values = new Multiset<>();
        values.add("a", Integer.MAX_VALUE);
        values.add("b", Integer.MAX_VALUE);
        final List<String> list = new ArrayList<>(List.of("a", "b", "c"));
        assertTrue(N.removeAll(list, values));
        assertEquals(List.of("c"), list);
        assertTrue(N.removeDuplicates(values, true));
        assertEquals(2, values.size());
        values.add("b", Integer.MAX_VALUE - 1);
        assertTrue(N.removeDuplicates(values));
        assertEquals(2, values.size());
    }

    @Test
    void skipRangeKeepsOccurrencesBeyondSaturatedSize() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", Integer.MAX_VALUE);
        values.add("b", 2);
        assertEquals(List.of("b", "b"), N.skipRange(values, 0, Integer.MAX_VALUE));
        assertEquals(List.of("a", "a", "b", "b"), N.skipRange(values, 1, Integer.MAX_VALUE - 1, size -> {
            assertEquals(4, size);
            return new ArrayList<>(size);
        }));
        final Multiset<String> wholeRun = N.skipRange(values, 1, 3, ignored -> new Multiset<>());
        assertEquals(Integer.MAX_VALUE, wholeRun.size());
        assertThrows(ArithmeticException.class, () -> N.skipRange(values, 0, 1));
        assertEquals(Integer.MAX_VALUE + 2L, values.sumOfOccurrences());
    }

    @Test
    void skipRangePreservesPartialMultisetIncrementsForWrappedSources() {
        final Multiset<Integer> target = new Multiset<>();
        final Multiset<Integer> source = Multiset.of(1, 1, 1);
        target.add(1, Integer.MAX_VALUE - 1);
        assertThrows(IllegalArgumentException.class, () -> N.skipRange(source, 0, 1, ignored -> target));
        assertEquals(Integer.MAX_VALUE - 1, target.getCount(1));
        assertThrows(IllegalArgumentException.class, () -> N.skipRange(ImmutableCollection.wrap(source), 0, 1, ignored -> target));
        assertEquals(Integer.MAX_VALUE, target.getCount(1));

        target.setCount(1, Integer.MAX_VALUE - 1);
        final Collection<Integer> copies = ImmutableCollection.wrap(Collections.nCopies(3, 1));
        assertThrows(IllegalArgumentException.class, () -> N.skipRange(copies, 0, 1, ignored -> target));
        assertEquals(Integer.MAX_VALUE, target.getCount(1));
    }

    @Test
    void skipRangeUsesExactCountsThroughImmutableViews() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", Integer.MAX_VALUE);
        values.add("b", 2);
        final ImmutableCollection<String> wrapped = ImmutableCollection.wrap(values);
        assertEquals(List.of("b", "b"), N.skipRange(wrapped, 0, Integer.MAX_VALUE, size -> {
            assertEquals(2, size);
            return new ArrayList<>(size);
        }));
        assertEquals(List.of("a", "a", "b", "b"), N.skipRange(wrapped, 1, Integer.MAX_VALUE - 1));
        assertThrows(ArithmeticException.class, () -> N.skipRange(wrapped, 0, 1, ignored -> {
            throw new AssertionError("overflow must be reported before the factory is called");
        }));
        final Multiset<String> kept = N.skipRange(wrapped, 1, 3, ignored -> new Multiset<>());
        assertEquals(Integer.MAX_VALUE - 2, kept.getCount("a"));
        assertEquals(2, kept.getCount("b"));

        final ImmutableCollection<String> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "v"));
        assertEquals(Set.of("v"), N.skipRange(copies, 1, 3, ignored -> new HashSet<>()));
        assertEquals(List.of("v", "v"), N.skipRange(copies, 1, Integer.MAX_VALUE - 1, ignored -> new ArrayList<String>() {
            @Override
            public boolean addAll(final Collection<? extends String> c) {
                throw new AssertionError("a non-list input adds each value to a custom output");
            }
        }));
    }

    @Test
    void skipRangeRejectsOversizedCombinedRunsBeforeAddingEitherRun() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(1, 2);
        values.add(2, Integer.MAX_VALUE - 1);
        final List<Integer> output = new ArrayList<>();

        assertThrows(ArithmeticException.class, () -> N.skipRange(values, 1, 2, ignored -> output));
        assertTrue(output.isEmpty());
        assertThrows(ArithmeticException.class, () -> N.skipRange(Collections.nCopies(Integer.MAX_VALUE, 1), 1, 2, ignored -> output));
        assertTrue(output.isEmpty());
    }

    @Test
    void distinctAndRemovalRecognizeRepeatedValuesThroughImmutableViews() {
        final AtomicInteger calls = new AtomicInteger();
        final Object value = new Object() {
            @Override
            public int hashCode() {
                assertTrue(calls.incrementAndGet() <= 8, "repeated hash for the same run");
                return 17;
            }
        };
        final ImmutableCollection<Object> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, value));
        assertEquals(List.of(value), N.distinct(copies, 2, Integer.MAX_VALUE));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(copies, true));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(copies, false));

        final Multiset<Object> values = new Multiset<>(LinkedHashMap.class);
        values.add(null, 3);
        values.add(value, Integer.MAX_VALUE);
        assertEquals(Arrays.asList(null, value), N.distinct(ImmutableCollection.wrap(values), 2, Integer.MAX_VALUE));
    }

    @Test
    void reverseRangeReadsOnlyIntersectingRunsThroughImmutableViews() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", Integer.MAX_VALUE - 2);
        values.add("b", 4);
        final ImmutableCollection<String> wrapped = ImmutableCollection.wrap(values);
        final IllegalStateException stop = new IllegalStateException();
        assertSame(stop, assertThrows(IllegalStateException.class, () -> N.forEachIndexed(wrapped, Integer.MAX_VALUE, -1, (index, element) -> {
            assertEquals(Integer.MAX_VALUE - 1, index);
            assertEquals("b", element);
            throw stop;
        })));
        final List<String> tail = new ArrayList<>();
        N.forEach(wrapped, Integer.MAX_VALUE, Integer.MAX_VALUE - 5, tail::add);
        assertEquals(List.of("b", "b", "a", "a"), tail);

        final ImmutableCollection<String> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "v"));
        assertSame(stop, assertThrows(IllegalStateException.class, () -> N.forEach(copies, Integer.MAX_VALUE, -1, element -> {
            assertEquals("v", element);
            throw stop;
        })));
    }

    @Test
    void reverseRangeGrowsTheBufferOnlyForObservedElements() {
        final Collection<Integer> source = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Arrays.asList(1, null, 3).iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        final List<Integer> reversed = new ArrayList<>();
        N.forEachIndexed(source, Integer.MAX_VALUE, -1, (index, value) -> {
            assertEquals(2 - reversed.size(), index);
            reversed.add(value);
        });
        assertEquals(Arrays.asList(3, null, 1), reversed);
    }

    @Test
    void moveRangeHandlesOverlappingCopyOnWriteWindows() {
        final CopyOnWriteArrayList<Integer> values = new CopyOnWriteArrayList<>(List.of(0, 1, 2, 3, 4, 5));
        assertTrue(N.moveRange(values, 1, 4, 2));
        assertEquals(List.of(0, 4, 1, 2, 3, 5), values);
        assertTrue(N.moveRange(values, 2, 5, 1));
        assertEquals(List.of(0, 1, 2, 3, 4, 5), values);
    }

    @Test
    void extremaIncludeKeysBeyondSaturatedSizeAndOnlyExpandWinners() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("middle", Integer.MAX_VALUE);
        values.add("a", 2);
        values.add("A", 1);
        values.add("zebra", 3);
        assertEquals("A", N.min(values));
        assertEquals("zebra", N.max(values));
        assertEquals(Pair.of("A", "zebra"), N.minMax(values));
        assertEquals("a", N.minBy(values, String::length));
        assertEquals(List.of("a", "a", "A"), N.minAll(values, String.CASE_INSENSITIVE_ORDER));
        assertEquals(List.of("zebra", "zebra", "zebra"), N.maxAll(values));
        assertThrows(ArithmeticException.class, () -> N.maxAll(values, (a, b) -> 0));
    }

    @Test
    void repeatedSingleMultisetKeyStillRequiresComparison() {
        final Multiset<String> values = new Multiset<>();
        values.add(null, 3);
        assertThrows(NullPointerException.class, () -> N.minBy(values, String::length));
        assertThrows(NullPointerException.class, () -> N.maxAll(values, String.CASE_INSENSITIVE_ORDER));
    }

    @Test
    void multisetSelectionUsesExactRanksAndClipsRangesBeforeSorting() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(2, Integer.MAX_VALUE);
        values.add(3, 10);
        values.add(5, Integer.MAX_VALUE);
        assertEquals(3, N.lowerMedian(values));
        assertEquals(3, Iterables.lowerMedian(values).get());
        assertEquals(2, N.lowerMedian(values, 0, Integer.MAX_VALUE));
        assertEquals(5, N.kthLargest(values, Integer.MAX_VALUE));
        assertEquals(2, N.kthLargest(values, 0, Integer.MAX_VALUE, 2));
        assertEquals(List.of(5, 5, 5), N.top(values, 3));
        assertEquals(List.of(2, 2, 2), N.top(values, 0, Integer.MAX_VALUE, 3, true));

        final Multiset<String> ties = new Multiset<>(LinkedHashMap.class);
        ties.add("a", 30);
        ties.add("A", 31);
        ties.add("z", 2);
        assertEquals("A", N.lowerMedian(ties, String.CASE_INSENSITIVE_ORDER));
        assertEquals(List.of("A", "z", "z"), N.top(ties, 50, 63, 3, true));
        assertEquals("A", N.kthLargest(ties, 50, 63, 3));
    }

    @Test
    void positionedCursorsRetainCompactRunsAndMultisetSuffixes() {
        final int end = Integer.MAX_VALUE;
        final List<Integer> repeated = Collections.nCopies(end, 7);
        for (final Collection<Integer> values : List.of(repeated, ImmutableCollection.wrap(repeated), ImmutableList.wrap(repeated).reversed())) {
            final Iterator<Integer> from = InternalUtil.iteratorFrom(values, end - 2);
            assertEquals(2, Iterators.repeatedPrefixSize(from));
            assertEquals(List.of(7, 7), N.toList(from));
            final Iterator<Integer> suffix = InternalUtil.occurrenceIteratorFrom(values, end - 1);
            assertEquals(7, suffix.next());
            assertFalse(suffix.hasNext());
            assertFalse(InternalUtil.occurrenceIteratorFrom(values, end).hasNext());
        }
        assertFalse(InternalUtil.occurrenceIteratorFrom(Collections.nCopies(1, 3), 2).hasNext());

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, end);
        counts.add(2, 2);
        final ImmutableCollection<Integer> values = ImmutableCollection.wrap(counts);
        assertEquals(List.of(1, 2, 2), N.toList(InternalUtil.iteratorFrom(values, end - 1)));
        assertEquals(List.of(2, 2), N.toList(InternalUtil.occurrenceIteratorFrom(values, end)));
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(3, N.sumInt(values, end - 2, end, ignored -> calls.incrementAndGet()));
        assertEquals(2, calls.get());
    }

    @Test
    void rangeOperationsCanStartInsideLateMultisetRuns() {
        final int end = Integer.MAX_VALUE;
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(1, end - 2);
        values.add(2, 3);
        final Iterator<Integer> cursor = InternalUtil.iteratorFrom(values, end - 3);
        assertEquals(1, cursor.next());
        assertEquals(2, cursor.next());
        assertEquals(5, N.sumInt(values, end - 3, end));
        assertEquals(5.0 / 3, N.averageLong(values, end - 3, end));
        assertArrayEquals(new int[] { 1, 2, 2 }, N.mapToInt(values, end - 3, end, x -> x));
        assertEquals(List.of("1", "2", "2"), N.map(values, end - 3, end, Object::toString));
        assertEquals(List.of(2, 2), N.filter(values, end - 3, end, x -> x == 2));
        assertEquals(List.of(1, 2, 2), N.top(values, end - 3, end, 5, true));
        assertEquals(2, N.count(values, end - 3, end, x -> x == 2));
        assertEquals(List.of(1, 2), N.distinct(values));
        assertEquals(List.of(1, 2), N.distinct(values, 0, end));
        assertEquals(List.of(2), N.distinct(values, end - 2, end));
        assertEquals(List.of(1, 2), N.distinctBy(values, end - 3, end, x -> x));
        assertEquals(List.of(1, 2, 2), N.groupBy(values, end - 3, end, x -> 1).get(1));
        assertEquals(List.of(1, 2, 2), N.flatMap(values, end - 3, end, x -> List.of(x)));
    }

    @Test
    void reverseTraversalUsesMultisetRunBoundaries() {
        final int end = Integer.MAX_VALUE;
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(1, end - 2);
        values.add(2, 3);
        final List<Integer> result = new ArrayList<>();
        N.forEach(values, end - 3, end, x -> result.add(x));
        N.forEach(values, end, end - 4, x -> result.add(x));
        assertEquals(List.of(1, 2, 2, 2, 2, 1), result);

        final List<Integer> indices = new ArrayList<>();
        N.forEachIndexed(values, end, end - 4, (i, x) -> indices.add(i));
        assertEquals(List.of(end - 1, end - 2, end - 3), indices);
        assertThrows(IOException.class, () -> N.forEach(values, end, -1, x -> {
            assertEquals(2, x);
            throw new IOException();
        }));
    }

    @Test
    void deepXmlFormattingPreservesMixedContentAndResumesIndentation() {
        // Allow space for the wrappers below within the JDK 25 default element depth of 100.
        final int depth = 96;
        final String mixed = "<a>".repeat(depth) + "<b>before<c/>after</b>" + "</a>".repeat(depth);
        final String expected = "<a>\n".repeat(depth) + "<b>before<c/>after</b>" + "\n</a>".repeat(depth);
        assertEquals(expected, N.formatXml(mixed, new XmlSerConfig().setIndentation("")));
        final String preserved = "<text xml:space=\"preserve\">" + mixed + "</text>";
        assertEquals("<r>\n    " + preserved + "\n    <other/>\n</r>", N.formatXml("<r>" + preserved + "<other/></r>"));
    }

    @Test
    void groupFinishingFallbackDetachesEntriesBeforeWritingValues() {
        final Map<Integer, Integer> map = new LinkedHashMap<>() {
            @Override
            public void replaceAll(final java.util.function.BiFunction<? super Integer, ? super Integer, ? extends Integer> fn) {
                fn.apply(1, get(1));
                throw new UnsupportedOperationException();
            }

            @Override
            public Integer put(final Integer key, final Integer value) {
                if (key == 1 && containsKey(2)) {
                    super.put(2, -1);
                }
                return super.put(key, value);
            }
        };
        map.put(1, 10);
        map.put(2, 20);
        N.updateIntermediateValue(map, value -> value + 1);
        assertEquals(Map.of(1, 11, 2, 21), map);
    }

    @Test
    void directParallelWorkersRespectExhaustionAndSubmissionFailure() {
        final List<Integer> results = new ArrayList<>();
        N.forEachInParallel(new FailingInput<>(List.of(1)), results::add, 3, Runnable::run);
        N.forEachIndexedInParallel(new FailingInput<>(List.of(2)), (i, x) -> results.add(i + x), 3, Runnable::run);
        assertEquals(List.of(1, 2), results);

        final java.util.concurrent.RejectedExecutionException failure = new java.util.concurrent.RejectedExecutionException();
        assertSame(failure, assertThrows(java.util.concurrent.RejectedExecutionException.class,
                () -> N.forEachIndexedInParallel(results.iterator(), (i, x) -> results.add(x), Integer.MAX_VALUE, task -> {
                    throw failure;
                })));
    }

    @Test
    void commonSetChecksDistinctMultisetKeys() {
        final Multiset<String> values = new Multiset<>();
        values.add("a", Integer.MAX_VALUE);
        values.add("b", Integer.MAX_VALUE);
        assertEquals(Set.of("b"), N.commonSet(values, List.of("b", "c")));
        assertEquals(Set.of("a"), N.commonSet(List.of("a"), values));
    }

    @Test
    void copyThenSetAllUsesOriginalSlots() {
        final Integer[] input = { 1, 2, 3 };
        final Integer[] output = N.copyThenSetAll(input, (index, value) -> {
            input[2] = 42;
            return index + value;
        });
        assertArrayEquals(new Integer[] { 1, 3, 5 }, output);
    }

    @Test
    void copyOnWriteUpdatesExposeCompletedWritesAndPreserveCheckedFailures() {
        final CopyOnWriteArrayList<Integer> values = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        final IOException failure = new IOException("failed update");
        assertSame(failure, assertThrows(IOException.class, () -> N.updateAll(values, value -> {
            if (value == 2) {
                throw failure;
            }
            return value + 5;
        })));
        assertEquals(List.of(6, 2, 3), values);
        N.setAll(values, i -> {
            assertEquals(i == 0 ? 6 : 10, values.get(0));
            return 10 + i;
        });
        N.setAll(values, (i, value) -> {
            if (i > 0) {
                assertEquals(10 + 2 * (i - 1), values.get(i - 1));
            }
            return value + i;
        });
        assertEquals(List.of(10, 12, 14), values);
    }

    @Test
    void knownRepeatedTailsCheckCapacityBeforeConsumption() {
        final List<Integer> many = Collections.nCopies(Integer.MAX_VALUE, 1);
        assertThrows(ArithmeticException.class, () -> N.dropWhile(many, ignored -> false));
        assertThrows(ArithmeticException.class, () -> N.skipUntil(ImmutableList.wrap(many), ignored -> true));

        assertThrows(ArithmeticException.class, () -> N.newArrayList(many));
        assertThrows(ArithmeticException.class, () -> N.toReversedList(ImmutableList.wrap(many).reversed()));
        assertThrows(ArithmeticException.class, () -> N.toCollection(many, IntFunctions.ofList()));
        assertThrows(ArithmeticException.class, () -> N.toCollection(many, ignored -> new CopyOnWriteArrayList<>()));
        final Multiset<Integer> counts = Multiset.of(1);
        counts.add(2, Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> N.newArrayList(counts));
        assertThrows(IllegalStateException.class, () -> N.toReversedList(counts));
        assertThrows(ArithmeticException.class, () -> N.toCollection(counts, IntFunctions.ofList()));
        assertThrows(ArithmeticException.class, () -> N.toCollection(counts, ignored -> new ArrayList<>()));

        final ObjIterator<Integer> input = Iterators.repeat(1, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.toList(input));
        assertThrows(ArithmeticException.class, () -> input.toCollection(ArrayList::new));
        assertThrows(ArithmeticException.class, () -> N.toCollection(input, CopyOnWriteArrayList::new));
        assertThrows(ArithmeticException.class, () -> N.dropWhile(input, ignored -> false));
        assertThrows(ArithmeticException.class, () -> N.skipUntil(input, ignored -> true));
        // Each predicate consumed just its boundary. The other operations read no values.
        assertEquals(Long.MAX_VALUE - 2, input.count());
    }

    @Test
    void repeatedListsCopyEveryOccurrenceAndKeepTheSameReferences() {
        final Object first = new Object();
        final Object last = new Object();
        final Multiset<Object> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(first, 517);
        counts.add(null, 256);
        counts.add(last, 2049);
        final List<Object> copies = Collections.nCopies(517, last);

        for (final Collection<Object> values : List.of(counts, copies, ImmutableList.wrap(copies).reversed())) {
            final List<Object> expected = Arrays.asList(values.toArray());
            final List<Object> forward = N.newArrayList(values);
            final List<Object> reverse = N.toReversedList(values);
            assertEquals(expected, forward);
            assertEquals(expected.reversed(), reverse);
            assertEquals(expected, N.toCollection(values, IntFunctions.ofList()));
            forward.clear();
            reverse.set(0, null);
            assertEquals(expected, Arrays.asList(values.toArray()));

            for (final List<Object> list : List.of(new ArrayList<>(), new CopyOnWriteArrayList<>())) {
                list.add(first);
                assertTrue(N.addAll(list, values));
                assertTrue(N.insertAll(list, 1, values));
                assertSame(first, list.getFirst());
                assertEquals(expected, list.subList(1, 1 + values.size()));
                assertEquals(expected, list.subList(1 + values.size(), list.size()));
            }
        }
    }

    @Test
    void repeatedMultisetChildrenTraverseCustomBackingMapsOnEachOccurrence() {
        for (final boolean flatten : new boolean[] { false, true }) {
            for (final Collection<String> result : List.<Collection<String>> of(new ArrayList<>(), new HashSet<>(), new Multiset<>())) {
                final IllegalStateException failure = new IllegalStateException();
                final Multiset<String> child = new Multiset<>(() -> new LinkedHashMap<String, Object>() {
                    @Override
                    public Set<Map.Entry<String, Object>> entrySet() {
                        if (!result.isEmpty()) {
                            throw failure;
                        }
                        return super.entrySet();
                    }
                });
                child.add("item");

                for (final Collection<Multiset<String>> inputs : List.of(Collections.nCopies(3, child), Multiset.of(child, child, child))) {
                    final IntFunction<Collection<String>> destination = ignored -> result;
                    assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                        if (flatten) {
                            N.flatten(inputs, destination);
                        } else {
                            N.concat(inputs, destination);
                        }
                    }));
                    assertEquals(List.of("item"), List.copyOf(result));
                    result.clear();
                }
            }
        }
    }

    @Test
    void compactBulkReadsFinishBeforeModifyingAnExposedArrayList() {
        class Source extends LinkedHashMap<String, Object> {
            Runnable beforeLast;

            @Override
            public Set<Map.Entry<String, Object>> entrySet() {
                final Set<Map.Entry<String, Object>> entries = super.entrySet();
                return new AbstractSet<>() {
                    @Override
                    public int size() {
                        return entries.size();
                    }

                    @Override
                    public Iterator<Map.Entry<String, Object>> iterator() {
                        return entries.stream().peek(entry -> {
                            if ("last".equals(entry.getKey())) {
                                beforeLast.run();
                            }
                        }).iterator();
                    }
                };
            }
        }

        final Source source = new Source();
        final Multiset<String> counts = new Multiset<>(() -> source);
        counts.add("first", 3);
        counts.add("last");
        final List<String> list = new ArrayList<>();
        final IllegalStateException failure = new IllegalStateException();
        source.beforeLast = () -> {
            assertTrue(list.isEmpty());
            throw failure;
        };
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.toCollection(counts, ignored -> list)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.addAll(list, counts)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.insertAll(list, 0, counts)));
        assertTrue(list.isEmpty());

        // Exercise the large-child path. An ArrayList supplied by the caller is observable
        // while the source map is still being read.
        counts.setCount("first", 17_000);
        final IntFunction<List<String>> destination = ignored -> list;
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.concat(List.of(counts), destination)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.flatten(List.of(counts), destination)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.flatMap(List.of(1), ignored -> counts, destination)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.filterAndFlatMap(List.of(1), ignored -> true, ignored -> counts, destination)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.merge(List.of(counts), (x, y) -> MergeResult.TAKE_FIRST, destination)));
        final ListMultimap<String, String> map = ListMultimap.of("key", "before");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> map.putValues("key", counts)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> map.putValues(Map.of("key", counts))));
        assertEquals(1, map.get("key").size());
        assertEquals("before", map.get("key").getFirst());
        assertTrue(list.isEmpty());

        source.beforeLast = () -> list.add("during");
        assertSame(list, N.flatMap(List.of(1), ignored -> counts, destination));
        assertEquals(17_002, list.size());
        assertEquals("during", list.getFirst());
        assertEquals("last", list.getLast());
        list.clear();
        counts.setCount("first", 3);
        assertTrue(N.addAll(list, counts));
        assertEquals(List.of("during", "first", "first", "first", "last"), list);

        // The position must be rechecked after reading the input, since the backing
        // map is allowed to call code that moves the destination.
        source.beforeLast = list::clear;
        assertThrows(IndexOutOfBoundsException.class, () -> N.insertAll(list, 2, counts));
        assertTrue(list.isEmpty());

        // The last count can grow after the initial size check.
        source.beforeLast = () -> counts.setCount("last", Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> N.newArrayList(counts));
    }

    @Test
    void repeatedTailsUseTheCursorAfterThePredicateAndRespectCustomAdds() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIterator<Integer> input = Iterators.repeat(1, 1_000);
        final List<Integer> values = N.skipUntil(input, ignored -> {
            if (calls.incrementAndGet() == 3) {
                assertEquals(495, Iterators.advance(input, 495));
                return true;
            }
            return false;
        });
        assertEquals(3, calls.get());
        assertEquals(Collections.nCopies(503, 1), values);
        values.clear();
        assertFalse(input.hasNext());

        final ObjIterator<Integer> source = Iterators.repeat(42, 1_000);
        final List<Integer> custom = new ArrayList<>() {
            @Override
            public boolean add(final Integer value) {
                if (isEmpty()) {
                    assertEquals(995, Iterators.advance(source, 995));
                }
                return super.add(value);
            }
        };
        assertSame(custom, N.toCollection(source, () -> custom));
        assertEquals(Collections.nCopies(5, 42), custom);
    }

    @Test
    void oversizedHintsDoNotForceAllocationOrRepeatedExhaustionChecks() {
        final AbstractCollection<Integer> source = new AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Iterator<Integer> iterator() {
                return new FailingInput<>(List.of(1));
            }
        };
        assertEquals(List.of(1), N.toCollection(source, IntFunctions.ofList()));
        assertEquals(Set.of(1), N.toCollection(source, IntFunctions.ofSet()));
        final IllegalArgumentException failure = new IllegalArgumentException();
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> N.toCollection(source, size -> {
            assertEquals(Integer.MAX_VALUE, size);
            throw failure;
        })));
    }

    @Test
    void exhaustedInputsAreNotQueriedWhileDrainingOtherSources() {
        final Iterable<Integer> first = () -> new FailingInput<>(List.of(1));
        final Iterable<Integer> second = () -> new FailingInput<>(List.of(2));
        final List<Integer> third = List.of(3, 4, 5);
        assertEquals(List.of(), N.dropWhile(first.iterator(), x -> true));
        assertEquals(List.of(), N.skipUntil(second, x -> false));
        assertEquals(List.of(1, 3, 4, 5), N.merge(first, third, (x, y) -> MergeResult.TAKE_FIRST));
        assertEquals(List.of(1, 2, 3, 4, 5), N.merge(List.of(first, second, third), (x, y) -> MergeResult.TAKE_FIRST));
        assertEquals(List.of(4, 4, 5), N.zip(first, third, 0, 0, Integer::sum));
        assertEquals(List.of(6, 4, 5), N.zip(first, second, third, 0, 0, 0, (x, y, z) -> x + y + z));
    }

    @Test
    void unpaddedRowsRejectSharedIteratorsBeforeReadingValues() {
        final Iterator<Integer> shared = List.of(1, 2, 3).iterator();
        final Iterable<Integer> oneShot = () -> shared;
        final List<Integer> seen = new ArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> N.zip(oneShot, oneShot, Integer::sum));
        assertThrows(IllegalArgumentException.class, () -> N.zip(oneShot, List.of(9), oneShot, (x, y, z) -> x + y + z));
        assertThrows(IllegalArgumentException.class, () -> N.forEach(shared, shared, (x, y) -> seen.add(x)));
        assertThrows(IllegalArgumentException.class, () -> N.forEach(List.of(9).iterator(), shared, shared, (x, y, z) -> seen.add(x)));
        assertThrows(IllegalArgumentException.class, () -> N.forEach(shared, shared, shared, (x, y, z) -> seen.add(x)));

        // No shared values are needed if one input is empty or null.
        N.forEach(shared, shared, new FailingInput<Integer>(List.of()), (x, y, z) -> seen.add(x));
        N.forEach(shared, (Iterator<Integer>) null, shared, (x, y, z) -> seen.add(x));
        final Iterator<Integer> empty = new FailingInput<>(List.of());
        N.forEach(empty, empty, (x, y) -> seen.add(x));
        assertTrue(seen.isEmpty());
        assertEquals(1, shared.next());

        final List<Integer> independent = List.of(1, 2, 3);
        assertEquals(List.of(2, 4, 6), N.zip(independent, independent, Integer::sum));
    }

    @Test
    void paddedRowsReadSharedInputsFromLeftToRightAndLatchExhaustion() {
        final Iterator<Integer> shared = Arrays.asList(1, null, 3).iterator();
        final Iterable<Integer> oneShot = () -> shared;
        assertEquals(List.of(Pair.of(1, null), Pair.of(3, -2)), N.zip(oneShot, oneShot, -1, -2, Pair::of));

        for (int independentSlot = 0; independentSlot < 3; independentSlot++) {
            final Iterator<Integer> single = new FailingInput<>(List.of(7));
            final Iterator<Integer> longer = List.of(10, 20, 30).iterator();
            final List<Triple<Integer, Integer, Integer>> rows = new ArrayList<>();
            N.forEach(independentSlot == 0 ? longer : single, independentSlot == 1 ? longer : single, independentSlot == 2 ? longer : single, -1, -2, -3,
                    (x, y, z) -> rows.add(Triple.of(x, y, z)));
            final List<Triple<Integer, Integer, Integer>> expected = switch (independentSlot) {
                case 0 -> List.of(Triple.of(10, 7, -3), Triple.of(20, -2, -3), Triple.of(30, -2, -3));
                case 1 -> List.of(Triple.of(7, 10, -3), Triple.of(-1, 20, -3), Triple.of(-1, 30, -3));
                default -> List.of(Triple.of(7, -2, 10), Triple.of(-1, -2, 20), Triple.of(-1, -2, 30));
            };
            assertEquals(expected, rows);
        }

        final Iterator<Integer> all = List.of(1, 2, 3, 4, 5).iterator();
        final Iterable<Integer> repeated = () -> all;
        assertEquals(List.of(Triple.of(1, 2, 3), Triple.of(4, 5, -3)), N.zip(repeated, repeated, repeated, -1, -2, -3, Triple::of));

        final IOException failure = new IOException("stop");
        final Iterator<Integer> input = List.of(1, 2, 3).iterator();
        assertSame(failure, assertThrows(IOException.class, () -> N.forEach(input, input, -1, -2, (x, y) -> {
            throw failure;
        })));
        assertEquals(3, input.next());
    }

    @Test
    void splitKeepsPartialChunkAndDoesNotReprobeAfterEnd() {
        final ObjIterator<List<Integer>> chunks = N.split(new FailingInput<>(List.of(1, 2, 3)), 2);
        assertThrows(IllegalStateException.class, chunks::next);
        assertTrue(chunks.hasNext());
        assertEquals(List.of(1, 2), chunks.next());
        assertEquals(List.of(3), chunks.next());
        assertFalse(chunks.hasNext());
        assertThrows(NoSuchElementException.class, chunks::next);
    }

    @Test
    void flattenDiscardsExhaustedChildBeforeFailedOuterRead() {
        final Iterator<Iterator<Integer>> outer = new FailingInput<>(List.of(new FailingInput<>(List.of(1)), new FailingInput<>(List.of(2))));
        final ObjIterator<Integer> flattened = N.flatten(outer);
        assertEquals(1, flattened.next());
        assertThrows(IllegalStateException.class, flattened::hasNext);
        assertEquals(2, flattened.next());
        assertFalse(flattened.hasNext());
        assertThrows(NoSuchElementException.class, flattened::next);
    }

    @Test
    void flattenDistinguishesSharedBranchesFromCycles() {
        final List<Object> outer = new ArrayList<>();
        final List<Object> inner = new ArrayList<>();
        outer.add(inner);
        inner.add(outer);
        assertThrows(IllegalArgumentException.class, () -> N.flattenEachElement(outer));

        Iterable<?> nested = Arrays.asList(1, null, 2);
        for (int i = 0; i < 20_000; i++) {
            nested = List.of(nested);
        }
        assertEquals(Arrays.asList(1, null, 2, 1, null, 2), N.flattenEachElement(List.of(nested, nested)));
    }

    @Test
    void arrayChunksAndFlattenedRowsAreIndependent() {
        final int[] row = { 1, 2 };
        final int[] flat = N.flatten(new int[][] { row });
        assertNotSame(row, flat);
        assertArrayEquals(row, flat);
        assertArrayEquals(new int[] { 1, 2, 1, 2 }, N.flatten(new int[][] { null, row, {}, row }));
        final List<int[]> chunks = N.split(row, Integer.MAX_VALUE);
        assertEquals(1, chunks.size());
        assertNotSame(row, chunks.get(0));
        assertArrayEquals(row, chunks.get(0));
    }
}
