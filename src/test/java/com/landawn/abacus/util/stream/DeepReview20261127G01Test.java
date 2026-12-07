package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;

/**
 * Deep review 2026-11-27, group G01: {@code Stream.java} lines 1-5939 (the leading operation declarations and the
 * concrete {@code flatMapJdkStream}, {@code countBy*}, {@code distinct(BinaryOperator)} and
 * {@code distinctBy(Function, BinaryOperator)}).
 */
public class DeepReview20261127G01Test extends TestBase {

    private static final Integer[] DATA = { 1, 2, 3, 1, 4, 2, 5, 1 };

    /** Sequential array-backed, sequential iterator-backed, parallel array-backed and parallel iterator-backed sources. */
    private static List<Supplier<Stream<Integer>>> sources(final Integer... data) {
        final List<Supplier<Stream<Integer>>> result = new ArrayList<>();
        result.add(() -> Stream.of(data));
        result.add(() -> Stream.of(Arrays.asList(data).iterator()));
        result.add(() -> Stream.of(data).parallel(3));
        result.add(() -> Stream.of(Arrays.asList(data).iterator()).parallel(3));
        return result;
    }

    private static <T> List<T> sortedCopy(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        copy.sort((a, b) -> String.valueOf(a).compareTo(String.valueOf(b)));
        return copy;
    }

    /** An iterator that counts how many elements were read from it. */
    private static Iterator<Integer> countingIterator(final AtomicInteger reads, final int size) {
        return new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < size;
            }

            @Override
            public Integer next() {
                if (next >= size) {
                    throw new NoSuchElementException();
                }

                reads.incrementAndGet();
                return next++;
            }
        };
    }

    // distinct(BinaryOperator) now delegates to distinctBy(Fn.identity(), BinaryOperator): pin both paths.

    @Test
    public void testDistinctMergeSequentialKeepsFirstOccurrenceOrder() {
        assertEquals(Arrays.asList(3, 4, 3, 4, 5), Stream.of(DATA).distinct(Integer::sum).toList());
        assertEquals(Arrays.asList(3, 4, 3, 4, 5), Stream.of(Arrays.asList(DATA).iterator()).distinct(Integer::sum).toList());
        assertEquals(Arrays.asList("aa", "bb", "c"), Stream.of("a", "b", "a", "c", "b").distinct((s1, s2) -> s1 + s2).toList());
    }

    @Test
    public void testDistinctMergeSameElementsInEverySource() {
        for (final Supplier<Stream<Integer>> source : sources(DATA)) {
            assertEquals(Arrays.asList(3, 3, 4, 4, 5), sortedCopy(source.get().distinct(Integer::sum).toList()));
            assertEquals(Arrays.asList(3, 3, 4, 4, 5), sortedCopy(source.get().distinctBy(x -> x, Integer::sum).toList()));
        }
    }

    @Test
    public void testDistinctMergeNullElementsAndNullMergeResult() {
        // Documented examples: a null merge result removes the group; a later duplicate re-creates it at the end.
        assertEquals(Arrays.asList(1, null), Stream.of(null, 1, null, null).distinct((a, b) -> a).toList());
        assertEquals(Arrays.asList("b", "a"), Stream.of("a", "b", "a", "a").distinct((x, y) -> null).toList());
        assertEquals(Arrays.asList("b1", "c1", "a3", "d1"),
                Stream.of("a1", "b1", "a2", "c1", "a3", "d1").distinctBy(s -> s.charAt(0), (x, y) -> null).toList());

        for (final Supplier<Stream<Integer>> source : sources(1, null, 3, null, 5)) {
            // the second null removes the null group: (a, b) -> a returns null
            assertEquals(Arrays.asList(1, 3, 5), sortedCopy(source.get().distinct((a, b) -> a).toList()));
        }
    }

    @Test
    public void testDistinctMergeArgumentAndStateChecks() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(1, 2).onClose(closed::incrementAndGet);
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> s.distinct(null));
        assertTrue(e.getMessage().contains("mergeFunction"), e.getMessage());
        assertEquals(1, closed.get()); // a rejected argument closes the stream

        final Stream<Integer> closedStream = Stream.of(1, 2);
        closedStream.close();
        assertThrows(IllegalStateException.class, () -> closedStream.distinct(Integer::sum));
    }

    @Test
    public void testDistinctMergeIsLazyAndRunsCloseHandlersOnce() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(countingIterator(reads, 5)).onClose(closed::incrementAndGet).distinct((a, b) -> a);
        assertEquals(0, reads.get()); // nothing is read before traversal
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), s.toList());
        assertEquals(5, reads.get());
        assertEquals(1, closed.get());

        final AtomicInteger closedParallel = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2, 3),
                sortedCopy(Stream.of(1, 2, 3, 2, 1).parallel(2).onClose(closedParallel::incrementAndGet).distinct((a, b) -> a).toList()));
        assertEquals(1, closedParallel.get());
    }

    // mapFirstOrElse: no source element is read before traversal (Javadoc corrected; r157 made the parallel variants lazy).

    @Test
    public void testMapFirstOrElseReadsNothingBeforeTraversal() {
        for (final boolean parallel : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            Stream<Integer> s = Stream.of(countingIterator(reads, 6));

            if (parallel) {
                s = s.parallel(3);
            }

            final Stream<String> mapped = s.mapFirstOrElse(x -> "F" + x, x -> "E" + x);
            assertEquals(0, reads.get(), "parallel=" + parallel);
            assertEquals(Arrays.asList("E1", "E2", "E3", "E4", "E5", "F0"), sortedCopy(mapped.toList()), "parallel=" + parallel);
            assertEquals(6, reads.get(), "parallel=" + parallel);
        }

        for (final Supplier<Stream<Integer>> source : sources(1, 2, 3, 4)) {
            assertEquals(Arrays.asList(10, 4, 6, 8), sortedCopy(source.get().mapFirstOrElse(x -> x * 10, x -> x * 2).toList()));
            assertEquals(Arrays.asList(2, 4, 40, 6), sortedCopy(source.get().mapLastOrElse(x -> x * 10, x -> x * 2).toList()));
        }

        for (final Supplier<Stream<Integer>> source : sources(7)) {
            assertEquals(Arrays.asList("F7"), source.get().mapFirstOrElse(x -> "F" + x, x -> "E" + x).toList());
        }
    }

    // slidingMap(int, BiFunction) / slidingMap(int, TriFunction) are slidingMap(increment, false, mapper) (Javadoc added).

    @Test
    public void testSlidingMapWithIncrementPartialWindowRule() {
        for (final Supplier<Stream<Integer>> source : sources(1, 2, 3)) {
            assertEquals(Arrays.asList("1:2", "2:3"), sortedCopy(source.get().slidingMap(1, (a, b) -> a + ":" + b).toList()));
        }

        for (final Supplier<Stream<Integer>> source : sources(1, 2, 3, 4, 5)) {
            assertEquals(Arrays.asList("1:2:3", "3:4:5"), sortedCopy(source.get().slidingMap(2, (a, b, c) -> a + ":" + b + ":" + c).toList()));
            assertEquals(Arrays.asList("1:2", "3:4", "5:null"), sortedCopy(source.get().slidingMap(2, (a, b) -> a + ":" + b).toList()));
            assertEquals(sortedCopy(source.get().slidingMap(2, false, (a, b, c) -> a + ":" + b + ":" + c).toList()),
                    sortedCopy(source.get().slidingMap(2, (a, b, c) -> a + ":" + b + ":" + c).toList()));
        }

        for (final Supplier<Stream<Integer>> source : sources(1, 2, 3, 4, 5, 6, 7, 8)) {
            assertEquals(Arrays.asList("1:2:3", "4:5:6", "7:8:null"), sortedCopy(source.get().slidingMap(3, (a, b, c) -> a + ":" + b + ":" + c).toList()));
        }
    }

    // splitAt: the second part takes over this stream's close handlers once it is pulled (Javadoc added).

    @Test
    public void testSplitAtSecondPartOwnsSourceCloseHandlers() {
        final AtomicInteger closed = new AtomicInteger();
        final List<Stream<Integer>> parts = Stream.of(Arrays.asList(0, 1, 2, 3, 4).iterator()).onClose(closed::incrementAndGet).splitAt(2).toList();
        assertEquals(0, closed.get()); // the outer stream is closed, but the pulled tail owns the source handlers
        assertEquals(Arrays.asList(0, 1), parts.get(0).toList());
        assertEquals(0, closed.get());
        assertEquals(Arrays.asList(2, 3, 4), parts.get(1).toList());
        assertEquals(1, closed.get());

        final AtomicInteger closedArray = new AtomicInteger();
        final List<Stream<Integer>> arrayParts = Stream.of(0, 1, 2, 3, 4).onClose(closedArray::incrementAndGet).splitAt(it -> it == 3).toList();
        assertEquals(0, closedArray.get());
        assertEquals(Arrays.asList(0, 1, 2), arrayParts.get(0).toList());
        assertEquals(Arrays.asList(3, 4), arrayParts.get(1).toList());
        assertEquals(1, closedArray.get());
    }

    // countBy / countByToEntry (concrete in Stream.java).

    @Test
    public void testCountByFamily() {
        for (final Supplier<Stream<Integer>> source : sources(DATA)) {
            final Map<Integer, Integer> expected = N.asMap(1, 3, 2, 2, 3, 1, 4, 1, 5, 1);
            assertEquals(expected, source.get().countBy(x -> x).toMap(Map.Entry::getKey, Map.Entry::getValue));
            assertEquals(expected, source.get().countByToEntry(x -> x).toMap());
            assertEquals(expected, source.get().countBy(x -> x, Suppliers.ofTreeMap()).toMap(Map.Entry::getKey, Map.Entry::getValue));
            assertEquals(expected, source.get().countByToEntry(x -> x, Suppliers.ofTreeMap()).toMap());
        }

        // insertion order of a LinkedHashMap factory, sequentially
        assertEquals(Arrays.asList("3=2", "5=1", "4=2"),
                Stream.of("one", "two", "three", "four", "five")
                        .countByToEntry(String::length, Suppliers.ofLinkedHashMap())
                        .entries()
                        .map(e -> e.getKey() + "=" + e.getValue())
                        .toList());

        // (round 12, D1): a null key is counted like any other key, as in Seq.countBy (was NullPointerException).
        assertEquals(Arrays.asList("b=1", "null=1"),
                Stream.of("a", "b").countBy(s -> s.equals("a") ? null : s).map(e -> e.getKey() + "=" + e.getValue()).sorted().toList());

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).countBy(null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).countBy(x -> x, null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).countByToEntry(null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).countByToEntry(x -> x, null));
    }

    // flatMapJdkStream (concrete alias of flattMap).

    @Test
    public void testFlatMapJdkStreamClosesMappedStreamsAndRejectsNullMapper() {
        for (final Supplier<Stream<Integer>> source : sources(1, 2, 3)) {
            final AtomicInteger mappedClosed = new AtomicInteger();
            final List<Integer> result = source.get()
                    .flatMapJdkStream(n -> n == 2 ? null : java.util.stream.Stream.of(n, n * 10).onClose(mappedClosed::incrementAndGet))
                    .toList();
            assertEquals(Arrays.asList(1, 10, 3, 30), sortedCopy(result));
            assertEquals(2, mappedClosed.get());
        }

        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(1).onClose(closed::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> s.flatMapJdkStream(null));
        assertEquals(1, closed.get());
    }

}
