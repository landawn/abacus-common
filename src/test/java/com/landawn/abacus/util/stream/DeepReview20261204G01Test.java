package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G01: Stream.java lines 1-6341 (class Javadoc, the intermediate operations from
 * {@code filter} to {@code skipLast}, and the concrete {@code flatMapJdkStream}, {@code countBy*}, {@code distinct(merge)}
 * and {@code distinctBy(keyMapper, merge)}).
 */
public class DeepReview20261204G01Test extends TestBase {

    private static List<Supplier<Stream<String>>> sources() {
        return Arrays.asList(Stream::<String> empty, () -> Stream.of("a", "bb", "c"), () -> Stream.of(Collections.<String> emptyIterator()),
                () -> Stream.of(Arrays.asList("a", "bb", "c").iterator()), () -> Stream.of("a", "bb", "c", "dd").parallel(2),
                () -> Stream.of(Arrays.asList("a", "bb", "c", "dd").iterator()).parallel(2));
    }

    // The groupBy / groupByToEntry / countBy / countByToEntry overloads taking a mapFactory document a
    // NullPointerException when mapFactory returns null: thrown by the traversal (the grouping is lazy), also for an empty
    // stream, never by the call that builds the stage.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testGroupByFamilyMapFactoryReturningNull() {
        final Supplier nullMap = () -> null;
        final List<Function<Stream<String>, Stream<?>>> ops = Arrays.asList( //
                s -> s.groupBy(String::length, nullMap), //
                s -> s.groupBy(String::length, x -> x, nullMap), //
                s -> s.groupBy(String::length, Collectors.counting(), nullMap), //
                s -> s.groupBy(String::length, x -> x, Collectors.counting(), nullMap), //
                s -> s.groupBy(String::length, x -> x, (a, b) -> a, nullMap), //
                s -> s.groupByToEntry(String::length, nullMap).entries(), //
                s -> s.groupByToEntry(String::length, x -> x, nullMap).entries(), //
                s -> s.groupByToEntry(String::length, Collectors.counting(), nullMap).entries(), //
                s -> s.groupByToEntry(String::length, x -> x, Collectors.counting(), nullMap).entries(), //
                s -> s.groupByToEntry(String::length, x -> x, (a, b) -> a, nullMap).entries(), //
                s -> s.countBy(String::length, nullMap), //
                s -> s.countByToEntry(String::length, nullMap).entries());

        for (final Supplier<Stream<String>> source : sources()) {
            for (final Function<Stream<String>, Stream<?>> op : ops) {
                final AtomicInteger closed = new AtomicInteger();
                final Stream<?> stage = op.apply(source.get().onClose(closed::incrementAndGet));
                assertEquals(0, closed.get());
                assertThrows(NullPointerException.class, stage::toList);
                assertEquals(1, closed.get());
            }
        }
    }

    // Javadoc examples of distinct(merge) / distinctBy(keyMapper, merge), including the null-merge-result rules.
    @Test
    public void testDistinctMergeJavadocExamples() {
        assertEquals(Arrays.asList(1, null), Stream.of(null, 1, null, null).distinct((a, b) -> a).toList());
        assertEquals(Arrays.asList("b", "a"), Stream.of("a", "b", "a", "a").distinct((x, y) -> null).toList());
        assertEquals(Arrays.asList("aa", "bb", "c"), Stream.of("a", "b", "a", "c", "b").distinct((s1, s2) -> s1 + s2).toList());
        assertEquals(Arrays.asList("a1+a2", "b1+b2"), Stream.of("a1", "b1", "a2", "b2").distinctBy(s -> s.charAt(0), (s1, s2) -> s1 + "+" + s2).toList());
        // with (x, y) -> null a key that occurs twice disappears, one that occurs three times survives with its last element
        assertEquals(Arrays.asList("b1"), Stream.of("a1", "b1", "a2").distinctBy(s -> s.charAt(0), (x, y) -> null).toList());
        assertEquals(Arrays.asList("b1", "a3"), Stream.of("a1", "b1", "a2", "a3").distinctBy(s -> s.charAt(0), (x, y) -> null).toList());
        // Equal contents in separate arrays retain both groups.
        assertEquals(Arrays.asList("[1]", "[1]", "[2]"),
                Stream.of(new int[] { 1 }, new int[] { 1 }, new int[] { 2 }).distinctBy(a -> a, (x, y) -> x).map(Arrays::toString).toList());
    }

    // distinct(merge) on a parallel stream keeps the parallel settings for the downstream operations.
    @Test
    public void testDistinctMergeParallelKeepsSettings() {
        final Stream<String> result = Stream.of("a", "b", "a", "c", "b").parallel(3).distinct((s1, s2) -> s1 + s2);
        assertTrue(result.isParallel());
        assertEquals(3, result.maxThreadNum());
        assertEquals(Arrays.asList("aa", "bb", "c"), result.sorted().toList());
    }

    // slidingMap(BiFunction) / slidingMap(TriFunction) (increment 1) document the stop-after-close of the iterator-backed
    // form, as their increment overloads do; the array-backed form is not stopped.
    @SuppressWarnings("deprecation")
    @Test
    public void testSlidingMapIncrementOneStopsAfterCloseOnIteratorSource() {
        final Stream<String> pairs = Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).slidingMap((a, b) -> a + "-" + b);
        final java.util.Iterator<String> pairIter = pairs.iterator();
        assertEquals("1-2", pairIter.next());
        pairs.close();
        assertTrue(!pairIter.hasNext());

        final Stream<String> triples = Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).slidingMap((a, b, c) -> a + "-" + b + "-" + c);
        final java.util.Iterator<String> tripleIter = triples.iterator();
        assertEquals("1-2-3", tripleIter.next());
        triples.close();
        assertTrue(!tripleIter.hasNext());

        final Stream<String> arrayPairs = Stream.of(1, 2, 3).slidingMap((a, b) -> a + "-" + b);
        final java.util.Iterator<String> arrayIter = arrayPairs.iterator();
        assertEquals("1-2", arrayIter.next());
        arrayPairs.close();
        assertEquals("2-3", arrayIter.next());
    }

    // countBy counts null keys under the null key (default HashMap) and in parallel.
    @Test
    public void testCountByNullKeyAndParallel() {
        final Map<String, Integer> sequential = Stream.of("a", null, "b", null).countBy(Function.identity()).toMap(Map.Entry::getKey, Map.Entry::getValue);
        assertEquals(2, sequential.get(null));
        assertEquals(1, sequential.get("a"));

        final Map<String, Integer> parallel = Stream.of("a", null, "b", null, "a")
                .parallel(2)
                .countBy(Function.identity())
                .toMap(Map.Entry::getKey, Map.Entry::getValue);
        assertEquals(2, parallel.get(null));
        assertEquals(2, parallel.get("a"));
        assertEquals(1, parallel.get("b"));
    }
}
