package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, group G01: {@code Stream.java} lines 1-6007 (the class-level documentation, the leading
 * operation declarations and the concrete {@code flatMapJdkStream}, {@code countBy*}, {@code distinct(BinaryOperator)}
 * and {@code distinctBy(Function, BinaryOperator)}).
 *
 * <p>This round changed documentation only. The tests pin the behaviour that the added or corrected statements
 * describe, so that the Javadoc and the implementations cannot drift apart unnoticed.</p>
 */
public class DeepReview20261130G01Test extends TestBase {

    private static List<Integer> range(final int endExclusive) {
        final List<Integer> list = new ArrayList<>(endExclusive);

        for (int i = 0; i < endExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    /** Parallel array-backed and parallel iterator-backed sources with no parallel stage before the operation under test. */
    private static List<Supplier<Stream<Integer>>> parallelSources(final int size) {
        final List<Supplier<Stream<Integer>>> result = new ArrayList<>();
        result.add(() -> Stream.of(range(size).toArray(new Integer[0])).parallel(4));
        result.add(() -> Stream.of(range(size).iterator()).parallel(4));
        return result;
    }

    private static long countPrefixed(final List<String> list, final String prefix) {
        long count = 0;

        for (final String s : list) {
            if (s.startsWith(prefix)) {
                count++;
            }
        }

        return count;
    }

    /** A collector that records, in {@code log}, when its supplier and accumulator run. */
    private static Collector<Integer, List<Integer>, List<Integer>> loggingCollector(final List<String> log) {
        return Collector.of(() -> {
            log.add("supplier");
            return new ArrayList<>();
        }, (list, e) -> {
            log.add("acc" + e);
            list.add(e);
        }, (a, b) -> {
            a.addAll(b);
            return a;
        });
    }

    // mapLastOrElse: "Notes on parallel streams" (added) - exactly one element takes mapperForLast, and it is the last
    // element of the immediate upstream, which is the source's last element when no parallel stage precedes it.

    @Test
    public void testMapLastOrElse_parallel_onlyTheLastUpstreamElementTakesMapperForLast() {
        for (final Supplier<Stream<Integer>> source : parallelSources(100)) {
            for (int round = 0; round < 20; round++) {
                final List<String> result = source.get().mapLastOrElse(x -> "L" + x, x -> "E" + x).toList();

                assertEquals(100, result.size());
                assertEquals(1, countPrefixed(result, "L"));
                assertTrue(result.contains("L99"));
                assertEquals(99, countPrefixed(result, "E"));
            }
        }

        // One element: it is the last one.
        assertEquals(Arrays.asList("L7"), Stream.of(7).parallel(4).mapLastOrElse(x -> "L" + x, x -> "E" + x).toList());
        assertEquals(Collections.emptyList(), Stream.<Integer> empty().parallel(4).mapLastOrElse(x -> "L" + x, x -> "E" + x).toList());
    }

    @Test
    public void testMapFirstOrElse_parallel_onlyTheFirstUpstreamElementTakesMapperForFirst() {
        for (final Supplier<Stream<Integer>> source : parallelSources(100)) {
            for (int round = 0; round < 20; round++) {
                final List<String> result = source.get().mapFirstOrElse(x -> "F" + x, x -> "E" + x).toList();

                assertEquals(100, result.size());
                assertEquals(1, countPrefixed(result, "F"));
                assertTrue(result.contains("F0"));
            }
        }
    }

    // splitAt(.., Collector): "the first part ... is read into memory before it is collected; the second part is
    // collected as it is read" (corrected operation characteristics).

    @Test
    public void testSplitAtWithCollector_firstPartIsReadBeforeItIsCollected_secondPartIsCollectedAsRead() {
        final List<String> log = new ArrayList<>();

        try (Stream<List<Integer>> parts = Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).peek(e -> log.add("read" + e)).splitAt(2, loggingCollector(log))) {
            assertTrue(log.isEmpty(), "nothing is read or collected before the result is traversed");

            final Iterator<List<Integer>> iter = parts.iterator();

            assertEquals(Arrays.asList(1, 2), iter.next());
            assertEquals(Arrays.asList("read1", "read2", "supplier", "acc1", "acc2"), log);

            log.clear();
            assertEquals(Arrays.asList(3, 4), iter.next());
            assertEquals(Arrays.asList("supplier", "read3", "acc3", "read4", "acc4"), log);
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testSplitAtPredicateWithCollector_firstPartIsReadBeforeItIsCollected_secondPartIsCollectedAsRead() {
        final List<String> log = new ArrayList<>();

        try (Stream<List<Integer>> parts = Stream.of(Arrays.asList(1, 2, 3, 4).iterator())
                .peek(e -> log.add("read" + e))
                .splitAt(e -> e == 3, loggingCollector(log))) {
            assertTrue(log.isEmpty(), "nothing is read or collected before the result is traversed");

            final Iterator<List<Integer>> iter = parts.iterator();

            assertEquals(Arrays.asList(1, 2), iter.next());
            // The boundary element 3 has to be read to find the split point; it belongs to the second part.
            assertEquals(Arrays.asList("read1", "read2", "read3", "supplier", "acc1", "acc2"), log);

            log.clear();
            assertEquals(Arrays.asList(3, 4), iter.next());
            assertEquals(Arrays.asList("supplier", "acc3", "read4", "acc4"), log);
            assertFalse(iter.hasNext());
        }
    }

    // sliding(windowSize[, IntFunction | Collector]): "A stream with fewer than windowSize elements (but at least one)
    // yields a single window holding all of them" (added).

    @Test
    public void testSliding_fewerElementsThanTheWindow_yieldsOneShortWindow() {
        final List<Supplier<Stream<Integer>>> sources = new ArrayList<>();
        sources.add(() -> Stream.of(1, 2));
        sources.add(() -> Stream.of(Arrays.asList(1, 2).iterator()));
        sources.add(() -> Stream.of(1, 2).parallel(3));
        sources.add(() -> Stream.of(Arrays.asList(1, 2).iterator()).parallel(3));

        for (final Supplier<Stream<Integer>> source : sources) {
            assertEquals(Arrays.asList(Arrays.asList(1, 2)), source.get().sliding(3).toList());
            assertEquals(Arrays.asList(Arrays.asList(1, 2)), source.get().sliding(3, Collectors.toList()).toList());

            final List<Integer> requestedSizes = new ArrayList<>();
            final List<LinkedHashSet<Integer>> windows = source.get().sliding(3, n -> {
                requestedSizes.add(n);
                return new LinkedHashSet<Integer>();
            }).toList();

            assertEquals(1, windows.size());
            assertEquals(new LinkedHashSet<>(Arrays.asList(1, 2)), windows.get(0));
            // The supplier is told how many elements the short window receives.
            assertEquals(Arrays.asList(2), requestedSizes);
        }

        // "but at least one": an empty stream yields no window at all.
        assertEquals(Collections.emptyList(), Stream.<Integer> empty().sliding(3).toList());
        assertEquals(Collections.emptyList(), Stream.<Integer> of(Collections.<Integer> emptyIterator()).sliding(3, Collectors.toList()).toList());
        // Exactly windowSize elements: one full window, no trailing partial windows.
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3)), Stream.of(1, 2, 3).sliding(3).toList());
    }

    // collapse(TriPredicate, Supplier): the added note - a constructor reference is usable when the class has no
    // two-argument constructor (TreeSet, ArrayList); otherwise a lambda is needed (LinkedHashSet::new and HashSet::new do
    // not compile here: "reference to collapse is ambiguous").

    @Test
    public void testCollapseTriPredicate_supplierAsConstructorReferenceOrLambda() {
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(1, 3, 6), Arrays.asList(10), Arrays.asList(15, 16));

        final List<TreeSet<Integer>> treeSets = Stream.of(1, 3, 6, 10, 15, 16).collapse((first, last, next) -> next - last <= 3, TreeSet::new).toList();
        final List<ArrayList<Integer>> arrayLists = Stream.of(1, 3, 6, 10, 15, 16).collapse((first, last, next) -> next - last <= 3, ArrayList::new).toList();
        final List<LinkedHashSet<Integer>> linkedHashSets = Stream.of(1, 3, 6, 10, 15, 16)
                .collapse((first, last, next) -> next - last <= 3, () -> new LinkedHashSet<Integer>())
                .toList();

        assertEquals(expected, arrayLists);
        assertEquals(expected.size(), treeSets.size());
        assertEquals(expected.size(), linkedHashSets.size());

        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), new ArrayList<>(treeSets.get(i)));
            assertEquals(expected.get(i), new ArrayList<>(linkedHashSets.get(i)));
        }
    }

    // intersperse: "@param delimiter ...; may be null" (added).

    @Test
    public void testIntersperse_nullDelimiter() {
        assertEquals(Arrays.asList(1, null, 2, null, 3), Stream.of(1, 2, 3).intersperse(null).toList());
        assertEquals(Arrays.asList(1, null, 2, null, 3), Stream.of(Arrays.asList(1, 2, 3).iterator()).intersperse(null).toList());
        assertEquals(Arrays.asList(1, null, 2, null, 3), Stream.of(1, 2, 3).parallel(3).intersperse(null).toList());
        assertEquals(Arrays.asList(1), Stream.of(1).intersperse(null).toList());
        assertEquals(Collections.emptyList(), Stream.<Integer> empty().intersperse(null).toList());
    }

    // scan(BinaryOperator): the accumulator (documented as a BinaryOperator now) is not called for the first element.

    @Test
    public void testScanBinaryOperator_firstElementIsEmittedWithoutCallingTheAccumulator() {
        final AtomicInteger calls = new AtomicInteger();

        assertEquals(Arrays.asList(1, 3, 6, 10), Stream.of(1, 2, 3, 4).scan((a, b) -> {
            calls.incrementAndGet();
            return a + b;
        }).toList());
        assertEquals(3, calls.get());

        calls.set(0);
        assertEquals(Arrays.asList(5), Stream.of(5).scan((a, b) -> {
            calls.incrementAndGet();
            return a + b;
        }).toList());
        assertEquals(0, calls.get());
    }

    // Class-level comparison table, iterator() row (reworded): iterating to the end does not close the stream;
    // closing it does, exactly once.

    @Test
    public void testIterator_iteratingToTheEndDoesNotCloseTheStream() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> stream = Stream.of(1, 2, 3).onClose(closed::incrementAndGet);
        final Iterator<Integer> iter = stream.iterator();
        final List<Integer> seen = new ArrayList<>();

        while (iter.hasNext()) {
            seen.add(iter.next());
        }

        assertEquals(Arrays.asList(1, 2, 3), seen);
        assertEquals(0, closed.get());

        stream.close();
        stream.close();
        assertEquals(1, closed.get());
    }

    // The concrete delegates of this range keep the parallel settings of the stream they are called on.

    @Test
    public void testCountByAndDistinctMerge_onParallelStream_returnParallelStreamWithSequentialResults() {
        final Integer[] data = { 1, 2, 3, 1, 4, 2, 5, 1 };

        try (Stream<java.util.Map.Entry<Integer, Integer>> s = Stream.of(data).parallel(3).countBy(x -> x % 2)) {
            assertTrue(s.isParallel());
            assertEquals(Stream.of(data).countBy(x -> x % 2).toMap(e -> e.getKey(), e -> e.getValue()), s.toMap(e -> e.getKey(), e -> e.getValue()));
        }

        try (EntryStream<Integer, Integer> s = Stream.of(data).parallel(3).countByToEntry(x -> x % 2)) {
            assertTrue(s.isParallel());
            assertEquals(Stream.of(data).countByToEntry(x -> x % 2).toMap(), s.toMap());
        }

        try (Stream<Integer> s = Stream.of(data).parallel(3).distinct(Integer::sum)) {
            assertTrue(s.isParallel());

            final List<Integer> actual = s.toList();
            final List<Integer> expected = Stream.of(data).distinct(Integer::sum).toList();
            Collections.sort(actual);
            Collections.sort(expected);
            assertEquals(expected, actual);
        }

        try (Stream<Integer> s = Stream.of(data).parallel(3).flatMapJdkStream(x -> java.util.stream.Stream.of(x, -x))) {
            assertTrue(s.isParallel());

            final List<Integer> actual = s.toList();
            final List<Integer> expected = Stream.of(data).flatMapJdkStream(x -> java.util.stream.Stream.of(x, -x)).toList();
            Collections.sort(actual);
            Collections.sort(expected);
            assertEquals(expected, actual);
        }
    }
}
