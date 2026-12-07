package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BiMap;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.ListMultimap;

/**
 * Tests for the deep review 2026-12-04 of {@code Collectors} (group G09: base lines 9175-13763).
 */
public class DeepReview20261204G09Test extends TestBase {

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T, R> R reduceInTwoParts(final Collector<T, ?, R> collector, final List<T> first, final List<T> second) {
        final Collector<T, Object, R> c = (Collector) collector;
        final Object a = c.supplier().get();
        final Object b = c.supplier().get();

        for (final T t : first) {
            c.accumulator().accept(a, t);
        }

        for (final T t : second) {
            c.accumulator().accept(b, t);
        }

        final Object combined = c.combiner().apply(a, b);

        return c.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH) ? (R) combined : c.finisher().apply(combined);
    }

    // ---------------------------------------------------------------------------------------------------------
    // G09-1: groupingByConcurrent with an IDENTITY_FINISH downstream whose combiner returns null
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testGroupingByConcurrent_identityFinish_nullCombinedContainer_throwsInsteadOfDroppingGroup() {
        final Collector<String, List<String>, List<String>> nullCombiner = Collector.of(ArrayList::new, List::add, (a, b) -> null,
                Collector.Characteristics.IDENTITY_FINISH);

        final Collector<String, ?, ConcurrentMap<Integer, List<String>>> collector = Collectors.groupingByConcurrent(String::length, nullCombiner);

        // key 1 is in both partial maps, so the downstream combiner runs for it; key 2 is only in the second one.
        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> reduceInTwoParts(collector, Arrays.asList("x"), Arrays.asList("y", "zz")));
        assertEquals("downstream combiner returned null", e.getMessage());
    }

    @Test
    public void testGroupingByConcurrent_identityFinish_combinerStillMergesGroups() {
        final Collector<String, ?, ConcurrentMap<Integer, List<String>>> collector = Collectors.groupingByConcurrent(String::length);

        final ConcurrentMap<Integer, List<String>> result = reduceInTwoParts(collector, Arrays.asList("x", "aa"), Arrays.asList("y", "zz", "ccc"));

        assertEquals(3, result.size());
        assertEquals(Arrays.asList("x", "y"), result.get(1));
        assertEquals(Arrays.asList("aa", "zz"), result.get(2));
        assertEquals(Arrays.asList("ccc"), result.get(3));

        // the same input through a parallel stream (single concurrent container)
        final ConcurrentMap<Integer, List<String>> parallel = Stream.of("x", "aa", "y", "zz", "ccc").parallel(2).collect(collector);
        assertEquals(3, parallel.size());
        assertEquals(2, parallel.get(1).size());
        assertEquals(2, parallel.get(2).size());
        assertEquals(1, parallel.get(3).size());
    }

    @Test
    public void testGroupingByConcurrent_notIdentityFinish_nullCombinedContainerStillKept() {
        // unchanged: a downstream with a finisher keeps a null combined container in its box and finishes it
        final Collector<String, List<String>, Integer> nullCombinerSize = Collector.of(ArrayList::new, List::add, (a, b) -> null,
                l -> l == null ? -1 : l.size());

        final ConcurrentMap<Integer, Integer> result = reduceInTwoParts(Collectors.groupingByConcurrent(String::length, nullCombinerSize), Arrays.asList("x"),
                Arrays.asList("y", "zz"));

        assertEquals(2, result.size());
        assertEquals(-1, result.get(1));
        assertEquals(1, result.get(2));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G09-2 (Javadoc): a mapFactory that returns null fails with NullPointerException, also for an empty stream
    // ---------------------------------------------------------------------------------------------------------

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testMapFactoryReturningNull_throwsNullPointerExceptionOnEmptyStream() {
        final Supplier nullFactory = () -> null;

        final List<Collector<Object, ?, ?>> collectors = new ArrayList<>();
        collectors.add((Collector) Collectors.countingBy(Fn.identity(), nullFactory));
        collectors.add((Collector) Collectors.countingToIntBy(Fn.identity(), nullFactory));
        collectors.add((Collector) Collectors.toMap(nullFactory));
        collectors.add((Collector) Collectors.toMap((a, b) -> a, nullFactory));
        collectors.add((Collector) Collectors.toMap(Fn.identity(), Fn.identity(), nullFactory));
        collectors.add((Collector) Collectors.toMap(Fn.identity(), Fn.identity(), (a, b) -> a, nullFactory));
        collectors.add((Collector) Collectors.toConcurrentMap(Fn.identity(), Fn.identity(), nullFactory));
        collectors.add((Collector) Collectors.toConcurrentMap(Fn.identity(), Fn.identity(), (a, b) -> a, nullFactory));
        collectors.add((Collector) Collectors.toBiMap(Fn.identity(), Fn.identity(), (Supplier<BiMap<Object, Object>>) nullFactory));
        collectors.add((Collector) Collectors.toBiMap(Fn.identity(), Fn.identity(), (a, b) -> a, nullFactory));
        collectors.add((Collector) Collectors.toMultimap((Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors.add((Collector) Collectors.toMultimap(Fn.identity(), (Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors.add((Collector) Collectors.toMultimap(Fn.identity(), Fn.identity(), (Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors
                .add((Collector) Collectors.flatMappingValueToMultimap(Fn.identity(), e -> Stream.of(e), (Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors.add(
                (Collector) Collectors.flatmappingValueToMultimap(Fn.identity(), e -> Arrays.asList(e), (Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors.add((Collector) Collectors.flatMappingKeyToMultimap(e -> Stream.of(e), Fn.identity(), (Supplier<ListMultimap<Object, Object>>) nullFactory));
        collectors.add(
                (Collector) Collectors.flatmappingKeyToMultimap(e -> Arrays.asList(e), Fn.identity(), (Supplier<ListMultimap<Object, Object>>) nullFactory));

        for (int i = 0; i < collectors.size(); i++) {
            final Collector<Object, ?, ?> collector = collectors.get(i);
            final Executable onEmpty = () -> Stream.empty().collect(collector);
            final Executable onElements = () -> Stream.of((Object) "a").collect(collector);

            assertThrows(NullPointerException.class, onEmpty, "collector #" + i + " on an empty stream");
            assertThrows(NullPointerException.class, onElements, "collector #" + i);
        }
    }

    @Test
    public void testMapFactoryCollectors_stillWorkWithAFactory() {
        final Map<Integer, Long> counts = Stream.of("a", "bb", "c").collect(Collectors.countingBy(String::length, java.util.TreeMap::new));
        assertEquals("{1=2, 2=1}", counts.toString());
        assertTrue(Stream.<String> empty()
                .collect(Collectors.toMap(Fn.identity(), String::length, () -> new java.util.LinkedHashMap<String, Integer>()))
                .isEmpty());
    }
}
