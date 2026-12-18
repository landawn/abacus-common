package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.u.Optional;

/** Deep review 2026-11-27, group G07: Collectors lines 1-6632. */
public class DeepReview20261127G07Test extends TestBase {

    /** An element with a nullable key and an identity, so that ties between equal keys are observable. */
    private static final class Item {
        final Integer key;
        final int id;

        Item(final Integer key, final int id) {
            this.key = key;
            this.id = id;
        }

        @Override
        public String toString() {
            return key + "#" + id;
        }
    }

    private static List<Item> randomItems(final Random random, final int size) {
        final List<Item> items = new ArrayList<>(size);

        for (int i = 0; i < size; i++) {
            // few distinct keys (many ties) and some null keys
            final int k = random.nextInt(7);
            items.add(new Item(k == 0 ? null : k, i));
        }

        return items;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // minBy / maxBy / minMaxBy: one key extraction per element (perf), same results as the comparator forms

    @Test
    public void testMinByMaxByFamilyExtractEachKeyOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final Function<Integer, Integer> key = i -> {
            calls.incrementAndGet();
            return i % 10;
        };

        final List<Collector<Integer, ?, ?>> collectors = Arrays.asList(Collectors.minBy(key), Collectors.maxBy(key), Collectors.minByOrElseGet(key, () -> -1),
                Collectors.maxByOrElseGet(key, () -> -1), Collectors.minByOrElseThrow(key), Collectors.maxByOrElseThrow(key),
                Collectors.minByOrElseThrow(key, IllegalStateException::new), Collectors.maxByOrElseThrow(key, IllegalStateException::new),
                Collectors.minMaxBy(key), Collectors.minMaxBy(key, Pair::of));

        for (final Collector<Integer, ?, ?> collector : collectors) {
            calls.set(0);
            Stream.of(15, 3, 27, 41, 3, 99, 8).collect(collector);
            // r157 extracted both keys in every comparison: 2 * (n - 1) calls for minBy/maxBy, up to 4 * (n - 1) for minMaxBy.
            assertEquals(7, calls.get(), "one key extraction per element");

            calls.set(0);
            Stream.of(15).collect(collector);
            assertEquals(0, calls.get(), "a single-element stream does not invoke keyMapper");

            calls.set(0);
            Stream.of(15, 3).collect(collector);
            assertEquals(2, calls.get());
        }
    }

    @Test
    public void minMaxByCachesNullKeysWhenCombiningSingletons() {
        final List<String> mapped = new ArrayList<>();
        final Collector<String, ?, Optional<Pair<String, String>>> collector = Collectors.minMaxBy(value -> {
            mapped.add(value);
            return value.isEmpty() ? null : value.length();
        });

        assertEquals(Pair.of("a", "long"), combineSingletons(collector, mapped).get());
        assertEquals(List.of("", "", "long", "a"), mapped);
    }

    private static <A> Optional<Pair<String, String>> combineSingletons(final Collector<String, A, Optional<Pair<String, String>>> collector,
            final List<String> mapped) {
        final A left = collector.supplier().get();
        final A right = collector.supplier().get();
        collector.accumulator().accept(left, "");
        collector.accumulator().accept(right, "");
        assertTrue(mapped.isEmpty());
        final A merged = collector.combiner().apply(left, right);
        assertEquals(2, mapped.size());
        collector.accumulator().accept(merged, "long");
        collector.accumulator().accept(merged, "a");
        return collector.finisher().apply(merged);
    }

    @Test
    public void testKeyedMinMaxCombinerExtractsEachKeyOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final Function<Integer, Integer> key = i -> {
            calls.incrementAndGet();
            return i;
        };

        // JDK parallel streams split and combine in encounter order.
        final List<Integer> source = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            source.add((i * 7919) % 2003);
        }

        calls.set(0);
        final Optional<Pair<Integer, Integer>> minMax = source.parallelStream().collect(Collectors.minMaxBy(key));
        assertEquals(Pair.of(Collections.min(source), Collections.max(source)), minMax.get());
        assertTrue(calls.get() <= source.size(), "at most one extraction per element: " + calls.get());

        calls.set(0);
        assertEquals(Collections.min(source), source.parallelStream().collect(Collectors.minBy(key)).get());
        assertTrue(calls.get() <= source.size(), "at most one extraction per element: " + calls.get());
    }

    @Test
    public void testKeyedCollectorsMatchComparatorFormsIncludingTies() {
        final Random random = new Random(20261127);
        final Function<Item, Integer> key = it -> it.key;

        for (int round = 0; round < 200; round++) {
            final List<Item> items = randomItems(random, random.nextInt(40));

            final Item expectedMin = items.stream().collect(Collectors.min(Comparators.nullsLastBy(key))).orElse(null);
            final Item expectedMax = items.stream().collect(Collectors.max(Comparators.nullsFirstBy(key))).orElse(null);
            // owner decision 2026-11-27: minMaxBy selects what minBy and maxBy select (null keys last/first)
            final Pair<Item, Item> expectedMinMax = items.isEmpty() ? null : Pair.of(expectedMin, expectedMax);

            for (final boolean parallel : new boolean[] { false, true }) {
                // JDK streams: a parallel ordered stream combines in encounter order, so ties must resolve identically.
                final java.util.stream.Stream<Item> s1 = parallel ? items.parallelStream() : items.stream();
                assertSame(expectedMin, s1.collect(Collectors.minBy(key)).orElse(null));

                final java.util.stream.Stream<Item> s2 = parallel ? items.parallelStream() : items.stream();
                assertSame(expectedMax, s2.collect(Collectors.maxBy(key)).orElse(null));

                final java.util.stream.Stream<Item> s3 = parallel ? items.parallelStream() : items.stream();
                final Pair<Item, Item> minMax = s3.collect(Collectors.minMaxBy(key)).orElse(null);

                if (expectedMinMax == null) {
                    assertNull(minMax);
                } else {
                    assertSame(expectedMinMax.left(), minMax.left());
                    assertSame(expectedMinMax.right(), minMax.right());
                }

                final java.util.stream.Stream<Item> s4 = parallel ? items.parallelStream() : items.stream();
                assertSame(expectedMin, s4.collect(Collectors.minByOrElseGet(key, () -> null)));

                final java.util.stream.Stream<Item> s5 = parallel ? items.parallelStream() : items.stream();
                assertSame(expectedMax, s5.collect(Collectors.maxByOrElseGet(key, () -> null)));
            }

            if (!items.isEmpty()) {
                // abacus parallel streams combine in completion order: only the selected key is deterministic.
                final Item parallelMin = Stream.of(items).parallel(3).collect(Collectors.minBy(key)).get();
                assertEquals(expectedMin.key, parallelMin.key);

                final Item parallelMax = Stream.of(items).parallel(3).collect(Collectors.maxByOrElseThrow(key));
                assertEquals(expectedMax.key, parallelMax.key);

                final Pair<Item, Item> parallelMinMax = Stream.of(items).parallel(3).collect(Collectors.minMaxBy(key)).get();
                assertEquals(expectedMinMax.left().key, parallelMinMax.left().key);
                assertEquals(expectedMinMax.right().key, parallelMinMax.right().key);
            }
        }
    }

    @Test
    public void testKeyedCollectorsNullKeysAndNullElements() {
        final Function<String, Integer> nullTolerant = s -> s == null ? null : s.length();

        // minBy orders null keys last, maxBy orders them first, and minMaxBy does both (owner decision 2026-11-27).
        assertEquals("a", Stream.of("bb", null, "a", "ccc").collect(Collectors.minBy(nullTolerant)).get());
        assertEquals("ccc", Stream.of("bb", null, "a", "ccc").collect(Collectors.maxBy(nullTolerant)).get());

        final Pair<String, String> minMax = Stream.of("bb", null, "a", "ccc").collect(Collectors.minMaxBy(nullTolerant)).get();
        assertEquals("a", minMax.left());
        assertEquals("ccc", minMax.right());

        // all keys null: the first element is kept
        final Item first = new Item(null, 1);
        final Item second = new Item(null, 2);
        assertSame(first, Stream.of(first, second).collect(Collectors.minBy(it -> it.key)).get());
        assertSame(first, Stream.of(first, second).collect(Collectors.maxBy(it -> it.key)).get());
        assertSame(first, Stream.of(first, second).collect(Collectors.minMaxBy(it -> it.key)).get().left());
        assertSame(first, Stream.of(first, second).collect(Collectors.minMaxBy(it -> it.key)).get().right());

        // a selected null element: strict Optional.of
        assertThrows(NullPointerException.class, () -> Stream.of((String) null, null).collect(Collectors.minBy(nullTolerant)));
        assertNull(Stream.of((String) null, null).collect(Collectors.minByOrElseGet(nullTolerant, () -> "x")));

        // an extractor that does not tolerate null fails on a multi-element stream holding a null element
        assertThrows(NullPointerException.class, () -> Stream.of("a", null, "bb").collect(Collectors.minBy(String::length)));
        assertThrows(NullPointerException.class, () -> Stream.of("a", null, "bb").collect(Collectors.minMaxBy(String::length)));

        // minMaxBy with a finisher
        assertEquals(Integer.valueOf(2), Stream.of("bb", "a", "ccc").collect(Collectors.minMaxBy(String::length, (a, b) -> b.length() - a.length())).get());
        assertThrows(NullPointerException.class, () -> Stream.of("bb", "a").collect(Collectors.minMaxBy(String::length, (a, b) -> null)));
        assertFalse(Stream.<String> empty().collect(Collectors.minMaxBy(String::length, (a, b) -> 1)).isPresent());
    }

    @Test
    public void testKeyedCollectorsEmptyAndExceptions() {
        final Function<String, Integer> length = String::length;

        assertFalse(Stream.<String> empty().collect(Collectors.minBy(length)).isPresent());
        assertFalse(Stream.<String> empty().collect(Collectors.maxBy(length)).isPresent());
        assertFalse(Stream.<String> empty().collect(Collectors.minMaxBy(length)).isPresent());
        assertEquals("none", Stream.<String> empty().collect(Collectors.minByOrElseGet(length, () -> "none")));
        assertEquals("none", Stream.<String> empty().collect(Collectors.maxByOrElseGet(length, () -> "none")));

        final NoSuchElementException e1 = assertThrows(NoSuchElementException.class,
                () -> Stream.<String> empty().collect(Collectors.minByOrElseThrow(length)));
        assertEquals(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX, e1.getMessage());
        final NoSuchElementException e2 = assertThrows(NoSuchElementException.class,
                () -> Stream.<String> empty().collect(Collectors.maxByOrElseThrow(length)));
        assertEquals(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX, e2.getMessage());
        assertThrows(IllegalStateException.class, () -> Stream.<String> empty().collect(Collectors.minByOrElseThrow(length, IllegalStateException::new)));
        assertThrows(IllegalStateException.class, () -> Stream.<String> empty().collect(Collectors.maxByOrElseThrow(length, IllegalStateException::new)));

        assertEquals("a", Stream.of("bb", "a", "ccc", "d").collect(Collectors.minByOrElseThrow(length)));
        assertEquals("ccc", Stream.of("bb", "a", "ccc", "ddd").collect(Collectors.maxByOrElseThrow(length, IllegalStateException::new)));

        assertThrows(IllegalArgumentException.class, () -> Collectors.minBy(null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxByOrElseThrow(length, null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minMaxBy(null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.minMaxBy(length, null));

        // the first element's key is extracted when the second element arrives, as with the comparator form
        final Function<String, Integer> failing = s -> {
            throw new IllegalStateException("key " + s);
        };
        assertEquals("x", Stream.of("x").collect(Collectors.minBy(failing)).get());
        assertEquals("key x", assertThrows(IllegalStateException.class, () -> Stream.of("x", "y").collect(Collectors.minBy(failing))).getMessage());
        // minMaxBy compares the new element with the minimum: the new key first, as comparingBy(..).compare(value, min) did
        assertEquals("key y", assertThrows(IllegalStateException.class, () -> Stream.of("x", "y").collect(Collectors.minMaxBy(failing))).getMessage());

        // keyed collectors keep the comparator form's characteristics (ordered: first-encountered ties)
        assertTrue(Collectors.minBy(length).characteristics().isEmpty());
        assertTrue(Collectors.maxByOrElseGet(length, () -> "").characteristics().isEmpty());
        assertTrue(Collectors.minMaxBy(length).characteristics().isEmpty());
    }

    @Test
    public void testKeyedCollectorReusableAcrossGroups() {
        final Map<Boolean, Optional<String>> grouped = Stream.of("aaa", "b", "cc", "dddd", "e", "ffffff")
                .collect(Collectors.groupingBy(s -> s.length() % 2 == 0, Collectors.maxBy(String::length)));

        assertEquals("ffffff", grouped.get(true).get());
        assertEquals("aaa", grouped.get(false).get());

        final Map<Boolean, Optional<Pair<String, String>>> minMaxGrouped = Stream.of("aaa", "b", "cc", "dddd", "e", "ffffff")
                .collect(Collectors.groupingBy(s -> s.length() % 2 == 0, Collectors.minMaxBy(String::length)));

        assertEquals(Pair.of("cc", "ffffff"), minMaxGrouped.get(true).get());
        assertEquals(Pair.of("b", "aaa"), minMaxGrouped.get(false).get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // filtering / mapping / flatMapping / flatmapping share withAccumulator (design refactor: same contract)

    private static final class SizeCollector implements Collector<Integer, List<Integer>, Integer> {
        private final Set<Characteristics> characteristics;

        SizeCollector(final Set<Characteristics> characteristics) {
            this.characteristics = characteristics;
        }

        @Override
        public Supplier<List<Integer>> supplier() {
            return ArrayList::new;
        }

        @Override
        public BiConsumer<List<Integer>, Integer> accumulator() {
            return List::add;
        }

        @Override
        public BinaryOperator<List<Integer>> combiner() {
            return (a, b) -> {
                a.addAll(b);
                return a;
            };
        }

        @Override
        public Function<List<Integer>, Integer> finisher() {
            return List::size;
        }

        @Override
        public Set<Characteristics> characteristics() {
            return characteristics;
        }
    }

    @Test
    public void testComposingCollectorsKeepDownstreamContract() {
        final Collector<Integer, ?, List<Integer>> toList = Collectors.toList();

        final List<Collector<Integer, ?, List<Integer>>> identity = Arrays.asList(Collectors.filtering(i -> i > 1, toList),
                Collectors.mapping(i -> i * 10, toList), Collectors.flatMapping(i -> Stream.of(i, i), toList),
                Collectors.flatmapping(i -> Arrays.asList(i, -i), toList));

        for (final Collector<Integer, ?, List<Integer>> c : identity) {
            assertEquals(EnumSet.of(Characteristics.IDENTITY_FINISH), c.characteristics());
        }

        assertEquals(Arrays.asList(2, 3), Stream.of(1, 2, 3).collect(identity.get(0)));
        assertEquals(Arrays.asList(10, 20, 30), Stream.of(1, 2, 3).collect(identity.get(1)));
        assertEquals(Arrays.asList(1, 1, 2, 2), Stream.of(1, 2).collect(identity.get(2)));
        assertEquals(Arrays.asList(1, -1, 2, -2), Stream.of(1, 2).collect(identity.get(3)));

        // a non-identity downstream keeps its finisher and its other characteristics
        final SizeCollector size = new SizeCollector(EnumSet.of(Characteristics.UNORDERED));
        final List<Collector<Integer, ?, Integer>> finishing = Arrays.asList(Collectors.filtering(i -> i > 1, size), Collectors.mapping(i -> i * 10, size),
                Collectors.flatMapping(i -> Stream.of(i, i), size), Collectors.flatmapping(i -> Arrays.asList(i, -i), size));

        for (final Collector<Integer, ?, Integer> c : finishing) {
            assertEquals(EnumSet.of(Characteristics.UNORDERED), c.characteristics());
        }

        assertEquals(2, Stream.of(1, 2, 3).collect(finishing.get(0)));
        assertEquals(3, Stream.of(1, 2, 3).collect(finishing.get(1)));
        assertEquals(6, Stream.of(1, 2, 3).collect(finishing.get(2)));
        assertEquals(6, java.util.stream.Stream.of(1, 2, 3).parallel().collect(finishing.get(3)));

        // a null characteristics() is treated as empty
        final Collector<Integer, ?, Integer> nullCharacteristics = Collectors.mapping(i -> i, new SizeCollector(null));
        assertTrue(nullCharacteristics.characteristics().isEmpty());
        assertEquals(2, Stream.of(1, 2).collect(nullCharacteristics));

        // a CONCURRENT downstream stays CONCURRENT
        final Collector<Integer, ?, ConcurrentMap<Integer, Integer>> concurrent = Collectors.filtering(i -> i % 2 == 0,
                Collectors.toConcurrentMap(i -> i, i -> i, (a, b) -> a, ConcurrentHashMap::new));
        assertTrue(concurrent.characteristics().contains(Characteristics.CONCURRENT));
        assertEquals(500, java.util.stream.IntStream.range(0, 1000).boxed().parallel().collect(concurrent).size());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // collectingOrEmpty / collectingOrElseGetIfEmpty share collectingWithPresence (design refactor: same contract)

    @Test
    public void testCollectingOrEmptyAndOrElseGetIfEmptyContract() {
        // IDENTITY_FINISH and CONCURRENT are removed, other characteristics kept
        final Collector<Integer, ?, ConcurrentMap<Integer, Integer>> concurrent = Collectors.toConcurrentMap(i -> i, i -> i, (a, b) -> a,
                ConcurrentHashMap::new);
        assertTrue(concurrent.characteristics().contains(Characteristics.CONCURRENT));
        assertEquals(EnumSet.of(Characteristics.UNORDERED), Collectors.collectingOrEmpty(concurrent).characteristics());
        assertEquals(EnumSet.of(Characteristics.UNORDERED), Collectors.collectingOrElseGetIfEmpty(concurrent, ConcurrentHashMap::new).characteristics());
        assertTrue(Collectors.collectingOrEmpty(Collectors.toList()).characteristics().isEmpty());
        assertTrue(Collectors.collectingOrDefaultIfEmpty(Collectors.toList(), null).characteristics().isEmpty());

        assertEquals(Optional.of(Arrays.asList(1, 2)), Stream.of(1, 2).collect(Collectors.collectingOrEmpty(Collectors.toList())));
        assertFalse(Stream.<Integer> empty().collect(Collectors.collectingOrEmpty(Collectors.toList())).isPresent());
        assertSame(Optional.empty(), Stream.<Integer> empty().collect(Collectors.collectingOrEmpty(Collectors.counting())));
        assertEquals(Optional.of(3L), Stream.of(1, 2, 3).collect(Collectors.collectingOrEmpty(Collectors.counting())));

        // presence is per accumulation container: a reused collector and one container per group
        final Collector<Integer, ?, Long> countOrMinusOne = Collectors.collectingOrElseGetIfEmpty(Collectors.filtering(i -> i > 2, Collectors.counting()),
                () -> -1L);
        assertEquals(-1L, Stream.<Integer> empty().collect(countOrMinusOne));
        assertEquals(0L, Stream.of(1, 2).collect(countOrMinusOne), "presence is based on received elements, not on the downstream");
        assertEquals(2L, Stream.of(1, 3, 4).collect(countOrMinusOne));

        final Map<Boolean, Optional<List<Integer>>> grouped = Stream.of(1, 2, 3, 4)
                .collect(Collectors.groupingBy(i -> i % 2 == 0, Collectors.collectingOrEmpty(Collectors.toList())));
        assertEquals(Optional.of(Arrays.asList(2, 4)), grouped.get(true));
        assertEquals(Optional.of(Arrays.asList(1, 3)), grouped.get(false));

        // parallel combining keeps presence of either side
        assertEquals(Optional.of(1000L),
                java.util.stream.IntStream.range(0, 1000).boxed().parallel().collect(Collectors.collectingOrEmpty(Collectors.counting())));
        assertEquals(1000L,
                java.util.stream.IntStream.range(0, 1000).boxed().parallel().collect(Collectors.collectingOrElseGetIfEmpty(Collectors.counting(), () -> -1L)));

        // the default supplier runs only when nothing was accumulated
        final AtomicInteger defaultCalls = new AtomicInteger();
        assertEquals(Arrays.asList(7), Stream.of(7).collect(Collectors.collectingOrElseGetIfEmpty(Collectors.toList(), () -> {
            defaultCalls.incrementAndGet();
            return null;
        })));
        assertEquals(0, defaultCalls.get());
        assertNull(Stream.<Integer> empty().collect(Collectors.collectingOrDefaultIfEmpty(Collectors.toList(), null)));

        // a null downstream result is rejected by collectingOrEmpty (strict Optional.of), allowed by the others
        final Collector<Integer, ?, Integer> nullResult = Collectors.collectingAndThen(Collectors.toList(), l -> null);
        assertThrows(NullPointerException.class, () -> Stream.of(1).collect(Collectors.collectingOrEmpty(nullResult)));
        assertNull(Stream.of(1).collect(Collectors.collectingOrElseGetIfEmpty(nullResult, () -> 5)));

        final NoSuchElementException e = assertThrows(NoSuchElementException.class,
                () -> Stream.<Integer> empty().collect(Collectors.collectingOrElseThrowIfEmpty(Collectors.toList())));
        assertEquals(StreamBase.ERROR_MSG_FOR_NO_SUCH_EX, e.getMessage());
        assertThrows(UnsupportedOperationException.class,
                () -> Stream.<Integer> empty().collect(Collectors.collectingOrElseThrowIfEmpty(Collectors.toList(), UnsupportedOperationException::new)));

        assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrEmpty(null));
        assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseGetIfEmpty(Collectors.toList(), null));
    }

    @Test
    public void testFilteringKeepsRejectedGroups() {
        // as documented: a group whose elements are all rejected still appears, with the downstream's empty result
        final Map<Integer, List<Integer>> grouped = Stream.of(1, 2, 3, 4, 5)
                .collect(Collectors.groupingBy(i -> i % 2, Collectors.filtering(i -> i > 4, Collectors.toList())));

        assertEquals(2, grouped.size());
        assertEquals(Arrays.asList(5), grouped.get(1));
        assertEquals(Collections.emptyList(), grouped.get(0));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // AveragingDouble_Finisher_2/_3 (simplified to average().orElseZero())

    @Test
    public void testMoreCollectorsAveragingDoubleTuples() {
        assertEquals(0.0d, Stream.<double[]> empty().collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1]))._1);
        assertEquals(0.0d, Stream.<double[]> empty().collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1]))._2);
        assertEquals(0.0d, Stream.<double[]> empty().collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1], a -> a[2]))._3);

        final List<double[]> rows = Arrays.asList(new double[] { 1, 10, 100 }, new double[] { 2, 20, 200 }, new double[] { 4, 40, 400 });
        final com.landawn.abacus.util.Tuple.Tuple2<Double, Double> two = Stream.of(rows)
                .collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1]));
        assertEquals(7.0 / 3, two._1);
        assertEquals(70.0 / 3, two._2);

        final com.landawn.abacus.util.Tuple.Tuple3<Double, Double, Double> three = Stream.of(rows)
                .collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1], a -> a[2]));
        assertEquals(7.0 / 3, three._1);
        assertEquals(70.0 / 3, three._2);
        assertEquals(700.0 / 3, three._3);

        // overflow-safe and non-finite results are KahanSummation.average()'s
        final com.landawn.abacus.util.Tuple.Tuple2<Double, Double> extreme = Stream
                .of(new double[] { Double.MAX_VALUE, Double.NaN }, new double[] { Double.MAX_VALUE, 1 }, new double[] { -Double.MAX_VALUE, 2 })
                .collect(Collectors.MoreCollectors.averagingDouble(a -> a[0], a -> a[1]));
        assertEquals(Double.MAX_VALUE / 3, extreme._1);
        assertTrue(Double.isNaN(extreme._2));
    }
}
