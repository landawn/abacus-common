package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.N;

/**
 * Tests for the deep review 2026-11-30 of {@code Collectors} (group G09: base lines 9075-13612).
 */
public class DeepReview20261130G09Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------
    // G09-1: Collectors.merge(Map, ...) takes the single-lookup putIfAbsent path for TreeMap too
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMerge_treeMap_newKeysAndThrowingMergerDuplicate() {
        final BinaryOperator<Integer> throwing = Fn.throwingMerger();
        final TreeMap<String, Integer> map = new TreeMap<>();

        Collectors.merge(map, "b", 2, throwing);
        Collectors.merge(map, "a", 1, throwing);
        Collectors.merge(map, "c", null, throwing); // a null value is stored for a new key

        assertEquals(Arrays.asList("a", "b", "c"), new ArrayList<>(map.keySet()));
        assertEquals(Arrays.asList(1, 2, null), new ArrayList<>(map.values()));

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> Collectors.merge(map, "b", 3, throwing));
        assertEquals("Duplicate key b (attempted merging values 2 and 3)", e.getMessage());
        assertEquals(Integer.valueOf(2), map.get("b"));
        assertEquals(3, map.size());
    }

    @Test
    public void testMerge_treeMap_throwingMerger_keyMappedToNull() {
        final BinaryOperator<Integer> throwing = Fn.throwingMerger();
        final TreeMap<String, Integer> map = new TreeMap<>();
        map.put("n", null);

        // A key that is present with a null value is a duplicate, and the failed call must leave the null in place.
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> Collectors.merge(map, "n", 3, throwing));
        assertEquals("Duplicate key n (attempted merging values null and 3)", e.getMessage());
        assertTrue(map.containsKey("n"));
        assertNull(map.get("n"));
        assertEquals(1, map.size());

        assertThrows(IllegalStateException.class, () -> Collectors.merge(map, "n", null, throwing));
        assertTrue(map.containsKey("n"));
        assertNull(map.get("n"));
    }

    @Test
    public void testMerge_treeMap_mergeFunction_nullMappedKeyAndNullResult() {
        final TreeMap<String, Integer> map = new TreeMap<>();
        map.put("n", null);

        Collectors.merge(map, "n", 3, (a, b) -> (a == null ? 100 : a) + b); // the null old value reaches the merge function
        Collectors.merge(map, "x", 1, Integer::sum);
        Collectors.merge(map, "x", 5, Integer::sum);
        Collectors.merge(map, "y", 1, Integer::sum);
        Collectors.merge(map, "y", 1, (a, b) -> null); // a null merge result removes the key
        Collectors.merge(map, "z", null, Integer::sum);

        assertEquals(Arrays.asList("n", "x", "z"), new ArrayList<>(map.keySet()));
        assertEquals(Arrays.asList(103, 6, null), new ArrayList<>(map.values()));
    }

    @Test
    public void testMerge_treeMap_failingMergeFunction_leavesMapUnchanged() {
        final BinaryOperator<String> failing = (a, b) -> {
            throw new IllegalArgumentException("boom");
        };

        final TreeMap<String, String> map = new TreeMap<>();
        map.put("x", "old");
        map.put("n", null);

        assertThrows(IllegalArgumentException.class, () -> Collectors.merge(map, "x", "new", failing));
        assertThrows(IllegalArgumentException.class, () -> Collectors.merge(map, "n", "new", failing));

        assertEquals("old", map.get("x"));
        assertTrue(map.containsKey("n"));
        assertNull(map.get("n"));
        assertEquals(2, map.size());
    }

    @Test
    public void testMerge_treeMap_nullAndIncomparableKeysFailAsBefore() {
        final BinaryOperator<Integer> throwing = Fn.throwingMerger();

        // natural ordering: a null key is rejected by the TreeMap itself, empty or not, with either kind of merger
        assertThrows(NullPointerException.class, () -> Collectors.merge(new TreeMap<String, Integer>(), null, 3, throwing));
        assertThrows(NullPointerException.class, () -> Collectors.merge(new TreeMap<String, Integer>(), null, 3, Integer::sum));

        final TreeMap<Object, Integer> map = new TreeMap<>();
        map.put("a", 1);
        assertThrows(NullPointerException.class, () -> Collectors.merge(map, null, 3, Integer::sum));
        assertThrows(ClassCastException.class, () -> Collectors.merge(map, 5, 3, Integer::sum));
        assertEquals(N.asMap("a", 1), map);

        // a comparator that accepts null keys keeps working
        final TreeMap<String, Integer> nullsFirst = new TreeMap<>(Comparator.nullsFirst(Comparator.<String> naturalOrder()));
        Collectors.merge(nullsFirst, "a", 4, Integer::sum);
        Collectors.merge(nullsFirst, null, 3, Integer::sum);
        Collectors.merge(nullsFirst, null, 4, Integer::sum);
        assertEquals(Arrays.asList(null, "a"), new ArrayList<>(nullsFirst.keySet()));
        assertEquals(Arrays.asList(7, 4), new ArrayList<>(nullsFirst.values()));
    }

    @Test
    public void testMerge_treeMap_comparatorEqualKeysKeepFirstKey() {
        final TreeMap<String, Integer> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        Collectors.merge(map, "Key", 1, Integer::sum);
        Collectors.merge(map, "KEY", 2, Integer::sum);
        assertEquals("{Key=3}", map.toString());

        Collectors.merge(map, "kEy", 2, (a, b) -> null);
        assertTrue(map.isEmpty());

        Collectors.merge(map, "kEy", 7, Integer::sum);
        assertEquals("{kEy=7}", map.toString());
    }

    /** A TreeMap subclass may override put; the single-lookup path is only taken for the exact JDK class. */
    @Test
    public void testMerge_treeMapSubclass_stillUsesPut() {
        final AtomicInteger puts = new AtomicInteger();

        final Supplier<Map<String, Integer>> factory = () -> new TreeMap<String, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Integer put(final String key, final Integer value) {
                puts.incrementAndGet();
                return super.put(key, value);
            }
        };

        final Map<String, Integer> map = Stream.of("ccc", "a", "bb").collect(Collectors.toMap(Fn.identity(), String::length, factory));

        assertEquals("{a=1, bb=2, ccc=3}", map.toString());
        assertEquals(3, puts.get());
    }

    @Test
    public void testMerge_treeMap_collectorTerminalAndParallelCombine() {
        final TreeMap<Integer, Integer> expected = new TreeMap<>();

        for (int i = 0; i < 5000; i++) {
            expected.merge(i % 97, 1, Integer::sum);
        }

        final Supplier<TreeMap<Integer, Integer>> factory = TreeMap::new;

        assertEquals(expected, Stream.range(0, 5000).collect(Collectors.toMap(i -> i % 97, i -> 1, Integer::sum, factory)));
        assertEquals(expected, Stream.range(0, 5000).toMap(i -> i % 97, i -> 1, Integer::sum, factory));
        assertEquals(expected, Stream.range(0, 5000).parallel(4).collect(Collectors.toMap(i -> i % 97, i -> 1, Integer::sum, factory)));
        assertEquals(expected, Stream.range(0, 5000).parallel(4).toMap(i -> i % 97, i -> 1, Integer::sum, factory));
        assertEquals(expected, IntStream.range(0, 5000).toMap(i -> i % 97, i -> 1, Integer::sum, factory));

        final TreeMap<String, Integer> distinct = Stream.of("b", "a", "c").collect(Collectors.toMap(Fn.identity(), String::length, () -> new TreeMap<>()));
        assertEquals("{a=1, b=1, c=1}", distinct.toString());

        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Stream.of("b", "a", "c", "a").collect(Collectors.toMap(Fn.identity(), String::length, () -> new TreeMap<>())));
        assertEquals("Duplicate key a (attempted merging values 1 and 1)", e.getMessage());

        assertThrows(IllegalStateException.class,
                () -> Stream.range(0, 1000).parallel(4).collect(Collectors.toMap(i -> i % 999, i -> i, () -> new TreeMap<>())));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G09-2 / G09-3: documented null handling of the ConcurrentMap collectors (Javadoc only; pins the statements)
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testToConcurrentMap_nullKeyOrValue_throwsNullPointerException() {
        assertThrows(NullPointerException.class, () -> Stream.of("a", "b").collect(Collectors.toConcurrentMap(Fn.identity(), s -> (String) null)));
        assertThrows(NullPointerException.class, () -> Stream.of("a", "b").collect(Collectors.toConcurrentMap(s -> (String) null, Fn.identity())));
        assertThrows(NullPointerException.class, () -> Stream.of("a", "b").collect(Collectors.toConcurrentMap(Fn.identity(), s -> (String) null, (x, y) -> x)));
        assertThrows(NullPointerException.class, () -> Stream.of("a", "b").collect(Collectors.toConcurrentMap(s -> (String) null, Fn.identity(), (x, y) -> x)));
        assertThrows(NullPointerException.class,
                () -> Stream.of("a", "b").collect(Collectors.toConcurrentMap(Fn.identity(), s -> (String) null, () -> new ConcurrentSkipListMap<>())));

        // the same input is fine for toMap, which the Javadoc points to
        final Map<String, String> map = Stream.of("a", "b").collect(Collectors.toMap(Fn.identity(), s -> (String) null));
        assertEquals(2, map.size());
        assertTrue(map.containsKey("a"));
        assertNull(map.get("a"));
    }

    @Test
    public void testGroupingByConcurrent_nullGroupResult_throwsNullPointerException() {
        // not IDENTITY_FINISH: the finished value of a group is null and a ConcurrentHashMap cannot hold it
        assertThrows(NullPointerException.class, () -> Stream.of("a", "bb")
                .collect(
                        Collectors.groupingByConcurrent(String::length, Collectors.collectingAndThen(Collectors.toList(), l -> null), ConcurrentHashMap::new)));

        // IDENTITY_FINISH: the container itself would be the map value
        final Collector<String, List<String>, List<String>> nullContainer = Collector.of(() -> null, (a, b) -> {
            // nothing to accumulate
        }, (a, b) -> a, Collector.Characteristics.IDENTITY_FINISH);

        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> Stream.of("a", "bb").collect(Collectors.groupingByConcurrent(String::length, nullContainer, ConcurrentHashMap::new)));
        assertEquals("downstream supplier returned null", e.getMessage());

        // groupingBy keeps such a group
        final Map<Integer, Object> grouped = Stream.of("a", "bb")
                .collect(Collectors.groupingBy(String::length, Collectors.collectingAndThen(Collectors.toList(), l -> null)));
        assertEquals(2, grouped.size());
        assertTrue(grouped.containsKey(1));
        assertNull(grouped.get(1));
    }

    @Test
    public void testGroupingByConcurrent_bothPaths_sequentialAndParallel() {
        final int n = 20_000;
        final int keys = 37;

        for (final boolean parallel : new boolean[] { false, true }) {
            // IDENTITY_FINISH downstream (toList) into the default map and into a ConcurrentSkipListMap
            final ConcurrentMap<Integer, List<Integer>> lists = stream(n, parallel).collect(Collectors.groupingByConcurrent(i -> i % keys));
            final ConcurrentSkipListMap<Integer, List<Integer>> sortedLists = stream(n, parallel)
                    .collect(Collectors.groupingByConcurrent(i -> i % keys, Collectors.toList(), ConcurrentSkipListMap::new));

            assertEquals(keys, lists.size());
            assertEquals(keys, sortedLists.size());

            for (int k = 0; k < keys; k++) {
                final List<Integer> expected = new ArrayList<>();

                for (int i = k; i < n; i += keys) {
                    expected.add(i);
                }

                final List<Integer> actual = new ArrayList<>(lists.get(k));
                final List<Integer> sortedActual = new ArrayList<>(sortedLists.get(k));
                N.sort(actual);
                N.sort(sortedActual);
                assertEquals(expected, actual);
                assertEquals(expected, sortedActual);
            }

            // downstream with a finisher (counting) and a CONCURRENT downstream (toConcurrentMap)
            final ConcurrentMap<Integer, Long> counts = stream(n, parallel).collect(Collectors.groupingByConcurrent(i -> i % keys, Collectors.counting()));
            final ConcurrentMap<Integer, ConcurrentMap<Integer, Integer>> nested = stream(n, parallel)
                    .collect(Collectors.groupingByConcurrent(i -> i % keys, Collectors.toConcurrentMap(i -> i % 3, i -> 1, Integer::sum)));

            assertEquals(keys, counts.size());
            assertEquals(keys, nested.size());

            long total = 0;
            long nestedTotal = 0;

            for (int k = 0; k < keys; k++) {
                total += counts.get(k);

                for (final int c : nested.get(k).values()) {
                    nestedTotal += c;
                }
            }

            assertEquals(n, total);
            assertEquals(n, nestedTotal);
            assertEquals(Long.valueOf((n - 1) / keys + 1), counts.get(0));
        }

        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> Stream.of("a").collect(Collectors.groupingByConcurrent(s -> (String) null, Collectors.counting(), ConcurrentHashMap::new)));
        assertEquals("element cannot be mapped to a null key", e.getMessage());
    }

    private static Stream<Integer> stream(final int n, final boolean parallel) {
        return parallel ? Stream.range(0, n).parallel(4) : Stream.range(0, n);
    }
}
