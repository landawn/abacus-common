package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Seq;

@Tag("unit")
class TypedCountReductionTest {
    private static Map<String, Integer> checkedCounts() {
        return Collections.checkedMap(new LinkedHashMap<>(), String.class, Integer.class);
    }

    @Test
    void checkedMapSupportsNullKeysAndParallelCounts() {
        final List<String> values = Arrays.asList("a", null, "b", null, "b", "a");
        final Map<String, Integer> expected = checkedCounts();
        expected.put("a", 2);
        expected.put(null, 2);
        expected.put("b", 2);

        for (final Supplier<Stream<String>> source : List.<Supplier<Stream<String>>> of(() -> Stream.of(values.toArray(String[]::new)),
                () -> Stream.of(values.iterator()), () -> Stream.of(values.toArray(String[]::new)).parallel(3),
                () -> Stream.of(values.iterator()).parallel(3))) {
            assertEquals(expected.entrySet(), source.get().countBy(Function.identity(), TypedCountReductionTest::checkedCounts).toSet());
            assertEquals(expected.entrySet(), source.get().countByToEntry(Function.identity(), TypedCountReductionTest::checkedCounts).entries().toSet());
        }
    }

    @Test
    void checkedSequenceCountsRemainLazyAndPreserveTheSuppliedKeyOrder() {
        final AtomicInteger factories = new AtomicInteger();
        final var entries = Seq.<String, RuntimeException> of("b", "A", "a").countBy(value -> value, () -> {
            factories.incrementAndGet();
            return Collections.checkedMap(new TreeMap<>(String.CASE_INSENSITIVE_ORDER), String.class, Integer.class);
        });
        assertEquals(0, factories.get());
        assertEquals(List.of(Map.entry("A", 2), Map.entry("b", 1)), entries.toList());
        assertEquals(1, factories.get());
    }

    @Test
    void failedExtractionLeavesOnlyIntegerCountsInTheSuppliedMap() {
        for (final boolean checked : new boolean[] { false, true }) {
            final Map<String, Integer> map = new LinkedHashMap<>();
            final IllegalStateException failure = new IllegalStateException();
            final Function<String, String> mapper = value -> {
                if (value == null) {
                    throw failure;
                }
                return value;
            };
            if (checked) {
                assertSame(failure, assertThrows(IllegalStateException.class,
                        () -> Seq.<String, RuntimeException> of("a", "a", null).countBy(mapper::apply, () -> map).toList()));
            } else {
                assertSame(failure, assertThrows(IllegalStateException.class, () -> Stream.of("a", "a", null).countBy(mapper, () -> map).toList()));
            }
            assertEquals(Map.of("a", 2), map);
        }
    }

    @Test
    void countingCollectorsRespectTheResultMapValueTypeAndStillRejectNullKeys() {
        final List<String> values = List.of("a", "b", "a");
        final var ints = Collectors.countingToIntBy(Function.<String> identity(), TypedCountReductionTest::checkedCounts);
        final var longs = Collectors.countingBy(Function.<String> identity(), () -> Collections.checkedMap(new LinkedHashMap<>(), String.class, Long.class));
        assertEquals(Map.of("a", 2, "b", 1), values.parallelStream().collect(ints));
        assertEquals(Map.of("a", 2L, "b", 1L), Stream.of(values.iterator()).parallel(2).collect(longs));
        assertThrows(NullPointerException.class, () -> Stream.of((String) null).collect(ints));
        assertThrows(NullPointerException.class, () -> Stream.of((String) null).collect(longs));
    }

    @Test
    void countsFailOnOverflowDuringAccumulationAndCombination() {
        // Seed a partial count directly to exercise both reduction paths without walking billions of elements.
        assertOverflow(Collectors.countingToInt(), state -> ((int[]) state)[0] = Integer.MAX_VALUE);
        assertOverflow(Collectors.counting(), state -> ((long[]) state)[0] = Long.MAX_VALUE);
        assertOverflow(Collectors.countingToIntBy(Function.identity(), TypedCountReductionTest::checkedCounts), state -> {
            assertTrue(state instanceof Map);
            @SuppressWarnings("unchecked")
            final Map<String, Integer> counts = (Map<String, Integer>) state;
            counts.put("a", Integer.MAX_VALUE);
        });
        assertOverflow(Collectors.countingBy(Function.identity(), () -> Collections.checkedMap(new LinkedHashMap<>(), String.class, Long.class)), state -> {
            assertTrue(state instanceof Map);
            @SuppressWarnings("unchecked")
            final Map<String, Long> counts = (Map<String, Long>) state;
            counts.put("a", Long.MAX_VALUE);
        });
    }

    @Test
    void prelistedKeysKeepTheirOrderAndUnmetKeysCountAsZero() {
        final Supplier<Map<String, Integer>> factory = () -> {
            final Map<String, Integer> map = checkedCounts();
            map.put("b", null);
            map.put("unused", null);
            return map;
        };
        final List<Map.Entry<String, Integer>> expected = List.of(Map.entry("b", 1), Map.entry("unused", 0), Map.entry("a", 2));
        assertEquals(expected, Seq.<String, RuntimeException> of("a", "a", "b").countBy(value -> value, factory).toList());
        assertEquals(expected, Stream.of("a", "a", "b").parallel(3).countBy(Function.identity(), factory).sequential().toList());
        final var counts = List.of("a", "a", "b").parallelStream().collect(Collectors.countingToIntBy(Function.identity(), factory));
        assertEquals(expected, List.copyOf(counts.entrySet()));
    }

    @Test
    void sequenceAppliesInitialCountsOnceAndChecksOverflow() {
        final Map<String, Integer> counts = checkedCounts();
        counts.put("placeholder", null);
        counts.put("one", 1);
        counts.put("almost", Integer.MAX_VALUE - 1);

        final List<Map.Entry<String, Integer>> expected = List.of(Map.entry("placeholder", 0), Map.entry("one", 2), Map.entry("almost", Integer.MAX_VALUE));
        assertEquals(expected, Seq.<String, RuntimeException> of("one", "almost").countBy(x -> x, () -> counts).toList());
        assertThrows(ArithmeticException.class, () -> Seq.<String, RuntimeException> just("almost").countBy(x -> x, () -> counts).toList());
        assertEquals(expected, List.copyOf(counts.entrySet()));
    }

    @Test
    void parallelCapableCountsRejectSeedsBeforeModifyingTheSuppliedMap() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Map<String, Integer> bad = checkedCounts();
        bad.put("placeholder", null);
        bad.put("seed", 7);
        final Map<String, Integer> original = new LinkedHashMap<>(bad);
        final IllegalStateException close = new IllegalStateException("close");
        final var result = Stream.of("seed").peek(x -> reads.incrementAndGet()).onClose(() -> {
            closes.incrementAndGet();
            throw close;
        }).countBy(Function.identity(), () -> bad);
        assertEquals(0, closes.get());
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, result::toList);
        assertEquals(List.of(close), List.of(failure.getSuppressed()));
        assertEquals(1, closes.get());
        assertThrows(IllegalArgumentException.class, () -> Stream.<String> empty().countByToEntry(Function.identity(), () -> bad).toList());
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of("seed").peek(x -> reads.incrementAndGet()).collect(Collectors.countingToIntBy(Function.identity(), () -> bad)));
        assertEquals(0, reads.get());
        assertEquals(original, bad);

        final List<String> input = List.of("seed", "seed", "seed", "seed");
        final Supplier<Map<String, Integer>> ints = () -> new LinkedHashMap<>(Map.of("seed", 7));
        final Supplier<Map<String, Long>> longs = () -> new LinkedHashMap<>(Map.of("seed", -1L));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(input).parallel(2).countBy(Function.identity(), ints).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(input.iterator()).parallel(2).countByToEntry(Function.identity(), ints).toList());
        assertThrows(IllegalArgumentException.class, () -> input.parallelStream().collect(Collectors.countingToIntBy(Function.identity(), ints)));
        assertThrows(IllegalArgumentException.class, () -> input.parallelStream().collect(Collectors.countingBy(Function.identity(), longs)));
        assertThrows(IllegalArgumentException.class, () -> java.util.stream.Stream.<String> empty().collect(Collectors.countingBy(Function.identity(), longs)));
    }

    @Test
    void zeroAndNullPlaceholdersPreserveMapOrderAndKeySemantics() {
        final Supplier<Map<String, Integer>> factory = () -> {
            final Map<String, Integer> map = checkedCounts();
            map.put(null, 0);
            map.put("unused", null);
            map.put("last", 0);
            return map;
        };
        final var expected = factory.get();
        expected.put(null, 2);
        expected.put("unused", 0);
        expected.put("last", 1);
        final String[] input = { null, "last", null };
        assertEquals(List.copyOf(expected.entrySet()), Stream.of(input).parallel(2).countBy(Function.identity(), factory).sequential().toList());
        final Supplier<TreeMap<String, Long>> sorted = () -> {
            final var map = new TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER);
            map.put("A", 0L);
            map.put("B", null);
            return map;
        };
        final var result = List.of("a", "a", "C").parallelStream().collect(Collectors.countingBy(Function.identity(), sorted));
        assertEquals(List.of(Map.entry("A", 2L), Map.entry("B", 0L), Map.entry("C", 1L)), List.copyOf(result.entrySet()));
    }

    @Test
    void parallelCountsHonorTheCustomMapComparatorDuringCombination() {
        final String[] words = new String[2_048];
        Arrays.setAll(words, n -> n % 2 == 0 ? "Z" : "z");
        final Supplier<Map<String, Integer>> factory = () -> Collections.checkedMap(new TreeMap<>(String.CASE_INSENSITIVE_ORDER), String.class, Integer.class);
        final Map<String, Integer> reduced = Arrays.stream(words).parallel().collect(Collectors.countingToIntBy(Function.identity(), factory));
        assertEquals(1, reduced.size());
        assertEquals(words.length, reduced.get("z"));
        final List<Map.Entry<String, Integer>> grouped = Stream.of(words).parallel(4).countBy(Function.identity(), factory).toList();
        assertEquals(1, grouped.size());
        assertEquals(words.length, grouped.get(0).getValue());
    }

    private static <A> void assertOverflow(final Collector<String, A, ?> collector, final Consumer<Object> seed) {
        final A full = collector.supplier().get();
        seed.accept(full);
        assertThrows(ArithmeticException.class, () -> collector.accumulator().accept(full, "a"));
        final A one = collector.supplier().get();
        collector.accumulator().accept(one, "a");
        assertThrows(ArithmeticException.class, () -> collector.combiner().apply(full, one));
    }
}
