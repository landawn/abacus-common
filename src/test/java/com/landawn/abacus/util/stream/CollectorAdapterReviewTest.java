package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.BigDecimalSummaryStatistics;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Pair;

@Tag("unit")
class CollectorAdapterReviewTest {
    private static final class Downstream implements Collector<Integer, List<Integer>, List<Integer>> {
        int calls;
        boolean missing;

        @Override
        public Supplier<List<Integer>> supplier() {
            return ArrayList::new;
        }

        @Override
        public BiConsumer<List<Integer>, Integer> accumulator() {
            if (++calls != 1) {
                throw new AssertionError("Adapter fetched a second accumulator");
            }

            return missing ? null : List::add;
        }

        @Override
        public BinaryOperator<List<Integer>> combiner() {
            return (a, b) -> {
                a.addAll(b);
                return a;
            };
        }

        @Override
        public Function<List<Integer>, List<Integer>> finisher() {
            return Function.identity();
        }

        @Override
        public Set<Characteristics> characteristics() {
            return Set.of(Characteristics.IDENTITY_FINISH);
        }
    }

    @Test
    void adaptersValidateTheAccumulatorTheyActuallyUse() {
        for (final Function<Downstream, Collector<Integer, ?, List<Integer>>> adapt : List.<Function<Downstream, Collector<Integer, ?, List<Integer>>>> of(
                d -> Collectors.filtering(i -> true, d), d -> Collectors.mapping(i -> i, d), d -> Collectors.flatMapping(i -> Stream.of(i), d),
                d -> Collectors.flatmapping(i -> List.of(i), d))) {
            final Downstream downstream = new Downstream();
            assertEquals(List.of(1, 2), Stream.of(1, 2).collect(adapt.apply(downstream)));
            assertEquals(1, downstream.calls);

            final Downstream invalid = new Downstream();
            invalid.missing = true;
            assertThrows(IllegalArgumentException.class, () -> adapt.apply(invalid));
        }
    }

    @Test
    void decimalExtremaRetainTheFirstScaleOnTies() {
        final Collector<BigDecimal, ?, BigDecimalSummaryStatistics> collector = Collectors.summarizingBigDecimal(n -> n);
        assertEquals(Set.of(Collector.Characteristics.IDENTITY_FINISH), collector.characteristics());
        final List<BigDecimal> values = List.of(new BigDecimal("1.00"), new BigDecimal("3.0"), BigDecimal.ONE, new BigDecimal("3.00"));
        final BigDecimalSummaryStatistics stats = values.parallelStream().collect(collector);
        assertEquals(values.get(0), stats.getMin());
        assertEquals(values.get(1), stats.getMax());
    }

    @Test
    void maximumVariantsDistinguishNoRepresentativeFromAnEmptyReduction() {
        final Comparator<String> byLength = Comparator.comparingInt(String::length);
        assertEquals(0L, Stream.<String> empty().collect(Collectors.maxAll(byLength, Collectors.counting())).longValue());
        assertTrue(Stream.<String> empty().collect(Collectors.maxAllWith(byLength, Collectors.counting())).isEmpty());

        final var result = List.of("a", "bb", "cc", "d").parallelStream().collect(Collectors.maxAllWith(byLength, Collectors.counting())).get();
        assertEquals("bb", result.left());
        assertEquals(2L, result.right().longValue());
    }

    @Test
    void throwingToStringDoesNotMaskCardinalityAndKeyErrors() {
        final Object bad = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("cannot format");
            }
        };
        assertThrows(TooManyElementsException.class, () -> Stream.of(bad, bad).onlyOne());
        assertThrows(TooManyElementsException.class, () -> Stream.of(List.of(bad, bad).iterator()).onlyOne());
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).collect(Collectors.toMap(i -> bad, i -> i)));
        assertTrue(failure.getMessage().startsWith("Duplicate key "));
    }

    private record Sample(String value, AtomicInteger slices) implements CharSequence {
        @Override
        public int length() {
            return value.length();
        }

        @Override
        public char charAt(final int index) {
            return value.charAt(index);
        }

        @Override
        public CharSequence subSequence(final int start, final int end) {
            slices.incrementAndGet();
            return value.subSequence(start, end);
        }
    }

    @Test
    void parallelCommonPrefixAndSuffixSliceOnlyAtTheEnd() {
        final AtomicInteger slices = new AtomicInteger();
        final List<Sample> text = List.of(new Sample("abcxy", slices), new Sample("abczy", slices), new Sample("abczy", slices), new Sample("az", slices));
        assertEquals("a", text.parallelStream().collect(Collectors.commonPrefix()));
        assertEquals(1, slices.get());
        assertEquals("", text.parallelStream().collect(Collectors.commonSuffix()));
        assertEquals(1, slices.get());
    }

    @Test
    void arrayComponentCompatibilityIsCheckedAtFinishing() {
        final List<Number> values = List.of(1, 2);
        assertArrayEquals(new Integer[] { 1, 2 }, values.parallelStream().collect(Collectors.toArray(Integer[]::new)));
        assertArrayEquals(new Integer[] { 1, 2 }, values.parallelStream().collect(Collectors.toArray(() -> new Integer[0])));
        assertThrows(ArrayStoreException.class, () -> Stream.<Number> of(1, 2.5).collect(Collectors.toArray(Integer[]::new)));
    }

    @Test
    void publicAccumulatorValuesAreOrdinaryInputToOtherCollectors() {
        final Comparator<Object> ties = (a, b) -> 0;
        for (final Collector<Object, ?, ?> source : List.<Collector<Object, ?, ?>> of(Collectors.onlyOne(), Collectors.first(), Collectors.last(),
                Collectors.maxAll(ties), Collectors.maxAllWith(ties, Collectors.counting()))) {
            final Object state = source.supplier().get();
            // A public Holder or Pair exposes its contents to callers, even with a wildcard accumulator type.
            final Object value = state instanceof Holder<?> holder ? holder.value() : state instanceof Pair<?, ?> pair ? pair.left() : state;
            assertSame(value, Stream.of(value).collect(Collectors.onlyOne()).get());
            assertSame(value, Stream.of(value).collect(Collectors.first()).get());
            assertSame(value, Stream.of(value).collect(Collectors.last()).get());
            assertThrows(TooManyElementsException.class, () -> Stream.of(value, 1).collect(Collectors.onlyOne()));
            assertSame(value, Stream.of(value).collect(Collectors.maxAllWith(ties, Collectors.counting())).get().left());
            assertEquals(List.of(value), Stream.of(value).collect(Collectors.maxAll(ties)));
            assertEquals(List.of(value), Stream.of(value).collect(Collectors.distinctByToList(Function.identity())));
        }
    }

    @Test
    void unmodifiableMapsRejectNullKeysBeforeCollisionHandling() {
        final AtomicInteger merges = new AtomicInteger();
        final Collector<Integer, ?, Map<String, Integer>> collector = Collectors.toUnmodifiableMap(i -> null, Function.identity(), (left, right) -> {
            merges.incrementAndGet();
            return null;
        });
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2).collect(collector));
        assertThrows(NullPointerException.class, () -> List.of(1, 2).parallelStream().collect(collector));
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2).collect(Collectors.toUnmodifiableMap(i -> null, Function.identity())));
        assertEquals(0, merges.get());

        final Map<Integer, Integer> result = Stream.of(1, 2).collect(Collectors.toUnmodifiableMap(i -> 0, Function.identity(), (left, right) -> null));
        assertTrue(result.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> result.put(1, 1));
    }

    private static <K> void checkSortedFinisher(final K stored, final K equivalent, final Comparator<? super K> comparator) {
        final Map<K, Integer> map = new TreeMap<>(comparator) {
            @Override
            public void replaceAll(final BiFunction<? super K, ? super Integer, ? extends Integer> fn) {
                // An immutable entry view can materialize a different representative of the same sorted key.
                fn.apply(equivalent, get(equivalent));
                throw new UnsupportedOperationException();
            }
        };
        map.put(stored, 1);
        final AtomicInteger calls = new AtomicInteger();
        Collectors.replaceAll(map, (key, value) -> value + calls.incrementAndGet());
        assertEquals(1, calls.get());
        assertEquals(2, map.get(stored));
    }

    @Test
    void mapFinishingFallbackRecognizesEquivalentSortedKeys() {
        checkSortedFinisher("ABC", "abc", String.CASE_INSENSITIVE_ORDER);
        checkSortedFinisher(BigDecimal.ONE, new BigDecimal("1.00"), null);
    }

    @Test
    void mapFinishingFallbackKeepsTheOriginalFailureIfSnapshottingAlsoFails() {
        final UnsupportedOperationException unsupported = new UnsupportedOperationException();
        final IllegalStateException failure = new IllegalStateException();
        final Map<Integer, Integer> map = new LinkedHashMap<>() {
            @Override
            public void replaceAll(final BiFunction<? super Integer, ? super Integer, ? extends Integer> fn) {
                fn.apply(1, get(1));
                throw unsupported;
            }

            @Override
            public Set<Map.Entry<Integer, Integer>> entrySet() {
                throw failure;
            }
        };
        map.put(1, 2);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> Collectors.replaceAll(map, Integer::sum)));
        assertArrayEquals(new Throwable[] { unsupported }, failure.getSuppressed());
    }

    @Test
    void mapFinishingFallbackReadsEntriesBeforeWriting() {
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
        Collectors.replaceAll(map, (key, value) -> value + 1);
        assertEquals(Map.of(1, 11, 2, 21), map);
    }
}
