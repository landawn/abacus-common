package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.stream.Collectors.MoreCollectors;

/**
 * Tests for the deep review 2026-11-27 of {@code Collectors} (group G08: base lines 6633-13247).
 */
public class DeepReview20261127G08Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------
    // G08-1: Collectors.merge(Map, ...) single-lookup path for HashMap / LinkedHashMap
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testMerge_hashMap_newKeysAndThrowingMergerDuplicate() {
        final Map<String, Integer> map = Stream.of("a", "bb", "ccc").collect(Collectors.toMap(Fn.identity(), String::length));
        assertEquals(N.asMap("a", 1, "bb", 2, "ccc", 3), map);

        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Stream.of("a", "b", "a").collect(Collectors.toMap(Fn.identity(), x -> x.equals("a") ? 1 : 2)));
        assertEquals("Duplicate key a (attempted merging values 1 and 1)", e.getMessage());
    }

    @Test
    public void testMerge_linkedHashMap_keepsInsertionOrder() {
        final Map<String, Integer> map = Stream.of("c", "a", "b", "a", "c").collect(Collectors.toLinkedHashMap(Fn.identity(), x -> 1, Integer::sum));
        assertEquals(Arrays.asList("c", "a", "b"), new ArrayList<>(map.keySet()));
        assertEquals(Arrays.asList(2, 2, 1), new ArrayList<>(map.values()));
        assertSame(LinkedHashMap.class, map.getClass());
    }

    @Test
    public void testMerge_throwingMerger_keyMappedToNull() {
        // A key first mapped to null is a duplicate too; the message reports the null old value.
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Stream.of(Pair.of("k", (String) null), Pair.of("k", "v")).collect(Collectors.toMap(Pair::left, Pair::right)));
        assertEquals("Duplicate key k (attempted merging values null and v)", e.getMessage());

        // Called directly, the failed merge leaves the null mapping in place.
        for (final Map<String, String> map : Arrays.<Map<String, String>> asList(new HashMap<>(), new LinkedHashMap<>())) {
            map.put("k", null);
            assertThrows(IllegalStateException.class, () -> Collectors.merge(map, "k", "v", Fn.<String> throwingMerger()));
            assertTrue(map.containsKey("k"));
            assertNull(map.get("k"));
            assertEquals(1, map.size());
        }
    }

    @Test
    public void testMerge_mergeFunction_nullMappedKeyAndNullResult() {
        for (final Map<String, String> map : Arrays.<Map<String, String>> asList(new HashMap<>(), new LinkedHashMap<>())) {
            final List<String> calls = new ArrayList<>();
            final BinaryOperator<String> mergeFunction = (oldValue, newValue) -> {
                calls.add(oldValue + "+" + newValue);
                return "drop".equals(newValue) ? null : oldValue + newValue;
            };

            Collectors.merge(map, "a", null, mergeFunction); // new key with a null value
            Collectors.merge(map, "b", "1", mergeFunction); // new key
            Collectors.merge(map, "a", "2", mergeFunction); // key mapped to null: remapped with (null, "2")
            Collectors.merge(map, "b", "3", mergeFunction); // existing key
            Collectors.merge(map, "c", "4", mergeFunction);
            Collectors.merge(map, "c", "drop", mergeFunction); // null result removes the key

            assertEquals(Arrays.asList("null+2", "1+3", "4+drop"), calls);
            assertEquals(N.asMap("a", "null2", "b", "13"), map);
            assertFalse(map.containsKey("c"));
        }
    }

    @Test
    public void mergeDoesNotProbeForKnownNullMappingAgain() {
        final AtomicInteger lookups = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                lookups.incrementAndGet();
                return 1;
            }
        };
        final Map<Object, String> map = new HashMap<>();
        map.put(key, null);

        lookups.set(0);
        Collectors.merge(map, key, "new", (oldValue, newValue) -> {
            assertNull(oldValue);
            assertNull(map.values().iterator().next(), "the remapper must still see the old null mapping");
            return newValue;
        });
        assertTrue(lookups.get() <= 3, "insert probe, restore and update");
        assertEquals("new", map.get(key));

        map.put(key, null);
        lookups.set(0);
        Collectors.merge(map, key, null, (oldValue, newValue) -> null);
        assertTrue(lookups.get() <= 2, "insert probe and removal");
        assertTrue(map.isEmpty());
    }

    @Test
    public void testMerge_failingMergeFunction_leavesMapUnchanged() {
        final BinaryOperator<String> failing = (a, b) -> {
            throw new IllegalArgumentException("boom");
        };

        for (final Map<String, String> map : Arrays.<Map<String, String>> asList(new HashMap<>(), new LinkedHashMap<>())) {
            map.put("x", "old");
            map.put("n", null);

            assertThrows(IllegalArgumentException.class, () -> Collectors.merge(map, "x", "new", failing));
            assertThrows(IllegalArgumentException.class, () -> Collectors.merge(map, "n", "new", failing));

            assertEquals("old", map.get("x"));
            assertTrue(map.containsKey("n"));
            assertNull(map.get("n"));
            assertEquals(2, map.size());
        }
    }

    /** A HashMap subclass may override put; the single-lookup path is only taken for the exact JDK classes. */
    @Test
    public void testMerge_hashMapSubclass_stillUsesPut() {
        final AtomicInteger puts = new AtomicInteger();

        final Supplier<Map<String, Integer>> factory = () -> new HashMap<String, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Integer put(final String key, final Integer value) {
                puts.incrementAndGet();
                return super.put(key, value);
            }
        };

        final Map<String, Integer> map = Stream.of("a", "bb", "ccc").collect(Collectors.toMap(Fn.identity(), String::length, factory));

        assertEquals(N.asMap("a", 1, "bb", 2, "ccc", 3), map);
        assertEquals(3, puts.get());
    }

    @Test
    public void testMerge_terminalToMapAndParallelCombine() {
        final Map<Integer, Integer> sequential = Stream.range(0, 1000).toMap(i -> i % 37, i -> 1, Integer::sum);
        final Map<Integer, Integer> parallel = Stream.range(0, 1000).parallel(4).toMap(i -> i % 37, i -> 1, Integer::sum);
        final Map<Integer, Integer> collected = Stream.range(0, 1000).parallel(4).collect(Collectors.toMap(i -> i % 37, i -> 1, Integer::sum));

        assertEquals(sequential, parallel);
        assertEquals(sequential, collected);
        assertEquals(37, sequential.size());
        assertEquals(1000, sequential.values().stream().mapToInt(Integer::intValue).sum());

        assertThrows(IllegalStateException.class, () -> Stream.range(0, 1000).parallel(4).collect(Collectors.toMap(i -> i % 999, i -> i)));
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-2: groupingByConcurrent - one shared mapping function / box combiner
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testGroupingByConcurrent_identityFinish_sequentialAndParallel() {
        final List<String> input = new ArrayList<>();

        for (int i = 0; i < 500; i++) {
            input.add("v" + (i % 7) + "-" + i);
        }

        final ConcurrentMap<Integer, List<String>> sequential = Stream.of(input).collect(Collectors.groupingByConcurrent(s -> s.charAt(1) - '0'));
        final ConcurrentMap<Integer, List<String>> parallel = Stream.of(input).parallel(4).collect(Collectors.groupingByConcurrent(s -> s.charAt(1) - '0'));

        assertEquals(7, sequential.size());
        assertEquals(7, parallel.size());

        for (final Integer key : sequential.keySet()) {
            assertEquals(N.newHashSet(sequential.get(key)), N.newHashSet(parallel.get(key)));
        }

        final Collector<String, ?, ConcurrentMap<Integer, List<String>>> nullSupplier = Collectors.groupingByConcurrent(String::length,
                Collectors.create(() -> (List<String>) null, (a, t) -> {
                }, (a, b) -> a, Characteristics_ID()));
        final NullPointerException npe = assertThrows(NullPointerException.class, () -> Stream.of("a").collect(nullSupplier));
        assertEquals("downstream supplier returned null", npe.getMessage());
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testGroupingByConcurrent_combinerOfBothPaths() {
        // CONCURRENT collectors are normally not combined by a stream; drive the combiner directly.
        final Collector identity = Collectors.groupingByConcurrent(String::length, Collectors.toList(), ConcurrentHashMap::new);
        final Collector nonIdentity = Collectors.groupingByConcurrent(String::length, Collectors.counting(), ConcurrentHashMap::new);

        for (final Collector collector : Arrays.asList(identity, nonIdentity)) {
            final Supplier supplier = collector.supplier();
            final BiConsumer accumulator = collector.accumulator();
            final BinaryOperator combiner = collector.combiner();

            final Object left = supplier.get();
            final Object right = supplier.get();

            for (final String s : Arrays.asList("a", "bb", "cc")) {
                accumulator.accept(left, s);
            }

            for (final String s : Arrays.asList("dd", "eee", "f")) {
                accumulator.accept(right, s);
            }

            final Object combined = combiner.apply(left, right);
            final Map<Integer, Object> result = (Map<Integer, Object>) (collector.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH)
                    ? combined
                    : collector.finisher().apply(combined));

            if (collector == identity) {
                assertEquals(Arrays.asList("a", "f"), result.get(1));
                assertEquals(Arrays.asList("bb", "cc", "dd"), result.get(2));
                assertEquals(Arrays.asList("eee"), result.get(3));
            } else {
                assertEquals(N.asMap(1, 2L, 2, 3L, 3, 1L), new HashMap<>(result));
            }
        }
    }

    private static Collector.Characteristics[] Characteristics_ID() {
        return new Collector.Characteristics[] { Collector.Characteristics.IDENTITY_FINISH };
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-3: Collectors.replaceAll - typed progress holder
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testReplaceAll_manyGroups() {
        // More groups than the Integer cache holds: the finisher replaces every value exactly once.
        final Map<Integer, Long> counts = Stream.range(0, 5000).collect(Collectors.groupingBy(i -> i % 1000, Collectors.counting()));

        assertEquals(1000, counts.size());

        for (int i = 0; i < 1000; i++) {
            assertEquals(5L, counts.get(i));
        }
    }

    @Test
    public void testReplaceAll_fallbackForEntrySetWithoutSetValue() {
        final ReadOnlyEntryMap<String, Integer> map = new ReadOnlyEntryMap<>();
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);

        final AtomicInteger calls = new AtomicInteger();
        Collectors.replaceAll(map, (k, v) -> {
            calls.incrementAndGet();
            return v * 10;
        });

        assertEquals(N.asMap("a", 10, "b", 20, "c", 30), new HashMap<>(map));
        assertEquals(3, calls.get()); // the first computed value is reused by the fallback
    }

    @Test
    public void testReplaceAll_unsupportedOperationFromFunctionIsRethrown() {
        final ReadOnlyEntryMap<String, Integer> map = new ReadOnlyEntryMap<>();
        map.put("a", 1);
        map.put("b", 2);

        final UnsupportedOperationException e = new UnsupportedOperationException("from function");
        final UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class, () -> Collectors.replaceAll(map, (k, v) -> {
            throw e;
        }));

        assertSame(e, thrown);
        assertEquals(N.asMap("a", 1, "b", 2), new HashMap<>(map));
    }

    @Test
    public void testReplaceAll_groupingByIntoMapWithReadOnlyEntries() {
        final Map<Integer, Long> result = Stream.of("a", "bb", "cc", "ddd")
                .collect(Collectors.groupingBy(String::length, Collectors.counting(), () -> new ReadOnlyEntryMap<Integer, Long>()));

        assertEquals(N.asMap(1, 1L, 2, 2L, 3, 1L), new HashMap<>(result));
    }

    /** A mutable map whose entry set hands out entries without {@code setValue}. */
    private static final class ReadOnlyEntryMap<K, V> extends AbstractMap<K, V> {
        private final Map<K, V> delegate = new LinkedHashMap<>();

        @Override
        public V put(final K key, final V value) {
            return delegate.put(key, value);
        }

        @Override
        public V get(final Object key) {
            return delegate.get(key);
        }

        @Override
        public Set<Map.Entry<K, V>> entrySet() {
            return new AbstractSet<Map.Entry<K, V>>() {
                @Override
                public Iterator<Map.Entry<K, V>> iterator() {
                    final Iterator<Map.Entry<K, V>> iter = delegate.entrySet().iterator();

                    return new Iterator<Map.Entry<K, V>>() {
                        @Override
                        public boolean hasNext() {
                            return iter.hasNext();
                        }

                        @Override
                        public Map.Entry<K, V> next() {
                            final Map.Entry<K, V> e = iter.next();
                            return new AbstractMap.SimpleImmutableEntry<>(e.getKey(), e.getValue());
                        }
                    };
                }

                @Override
                public int size() {
                    return delegate.size();
                }
            };
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // G08-4: MoreCollectors.combine(Collection, ...) null-element message
    // ---------------------------------------------------------------------------------------------------------

    @Test
    public void testCombineCollection_nullElementMessageAndResult() {
        final List<Collector<? super Integer, ?, ?>> downstreams = new ArrayList<>();
        downstreams.add(Collectors.counting());
        downstreams.add(null);

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> MoreCollectors.combine(downstreams, a -> a.length));
        assertEquals("'downstreams[1]' cannot be null", e.getMessage());

        downstreams.set(1, Collectors.summingInt(i -> i));
        downstreams.add(Collectors.<Integer> toList());

        final Function<Object[], String> merger = a -> a[0] + "/" + a[1] + "/" + a[2];
        assertEquals("4/10/[1, 2, 3, 4]", Stream.of(1, 2, 3, 4).collect(MoreCollectors.combine(downstreams, merger)));
    }
}
