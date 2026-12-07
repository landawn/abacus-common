package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Round 22 of the deep review 2026-11-30 of com.landawn.abacus.util.stream: a parallel {@code groupTo} /
 * {@code flatGroupTo} whose {@code mapFactory} returns a map that already maps a key to {@code null} gives the result of
 * the sequential stream. Such a {@code null} is no container: it is replaced by a new container when the key occurs and
 * kept when it does not. Each worker of a parallel grouping fills its own map from {@code mapFactory}, where a listed key
 * that the worker did not meet still maps to {@code null}; the merge of the workers' maps passed that {@code null} to
 * the downstream combiner, which failed with {@code NullPointerException} (r174, for example {@code toList()}'s
 * {@code addAll}).
 */
public class DeepReview20261130GroupToNullValueTest extends TestBase {

    private static final int THREADS = 4;

    // 1..12: with 4 threads and SplitStrategy.ARRAY, slice i holds 3i+1..3i+3
    private static final Integer[] DATA = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };

    private static ParallelSettings settings(final SplitStrategy splitStrategy) {
        return ParallelSettings.builder().splitStrategy(splitStrategy).maxThreadNum(THREADS).build();
    }

    // "k" for the first two elements (first ARRAY slice) or the last two (last ARRAY slice), "x" for the others
    private static String key(final double value, final boolean kLast) {
        return (kLast ? value >= 11 : value <= 2) ? "k" : "x";
    }

    private static List<Integer> kValues(final boolean kLast) {
        return kLast ? Arrays.asList(11, 12) : Arrays.asList(1, 2);
    }

    private static List<Integer> xValues(final boolean kLast) {
        final List<Integer> result = new ArrayList<>();

        for (int i = kLast ? 1 : 3; i <= (kLast ? 10 : 12); i++) {
            result.add(i);
        }

        return result;
    }

    // A LinkedHashMap that lists the given keys, each mapped to null
    private static <V> Supplier<Map<String, V>> listed(final String... keys) {
        return () -> {
            final Map<String, V> map = new LinkedHashMap<>();

            for (final String k : keys) {
                map.put(k, null);
            }

            return map;
        };
    }

    // name -> a new stream over DATA on each backing
    private static Map<String, Supplier<Stream<Integer>>> sources() {
        final Map<String, Supplier<Stream<Integer>>> sources = new LinkedHashMap<>();
        sources.put("array", () -> Stream.of(DATA));
        sources.put("iterator", () -> Stream.of(Arrays.asList(DATA).iterator()));
        sources.put("parallel array/ARRAY", () -> Stream.of(DATA).parallel(settings(SplitStrategy.ARRAY)));
        sources.put("parallel array/ITERATOR", () -> Stream.of(DATA).parallel(settings(SplitStrategy.ITERATOR)));
        sources.put("parallel iterator", () -> Stream.of(Arrays.asList(DATA).iterator()).parallel(THREADS));
        return sources;
    }

    // The values of every list converted to int and sorted (a parallel stream does not keep the encounter order inside a
    // group); null values and other values unchanged. Keeps the key order of the map.
    private static Map<String, Object> norm(final Map<String, ?> map) {
        final Map<String, Object> result = new LinkedHashMap<>();

        for (final Map.Entry<String, ?> e : map.entrySet()) {
            Object v = e.getValue();

            if (v instanceof Collection) {
                final List<Integer> ints = new ArrayList<>();

                for (final Object o : (Collection<?>) v) {
                    ints.add(o instanceof Character ? (int) (Character) o : ((Number) o).intValue());
                }

                ints.sort(null);
                v = ints;
            }

            result.put(e.getKey(), v);
        }

        return result;
    }

    // {k=kValues, z=null, x=xValues} in this key order: the listed keys first, as in the map from mapFactory
    private static Map<String, Object> expectedKZX(final boolean kLast) {
        final Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("k", kValues(kLast));
        expected.put("z", null);
        expected.put("x", xValues(kLast));
        return expected;
    }

    private static void assertSameEntriesInOrder(final Map<String, Object> expected, final Map<String, ?> actual, final String label) {
        final Map<String, Object> normalized = norm(actual);
        assertEquals(expected, normalized, label);
        assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(normalized.keySet()), label + " key order");
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Object streams

    // "k" listed with null and met by the first (or the last) slice only, "z" listed with null and never met.
    // r174: every parallel backing threw NullPointerException from the combiner of toList().
    @Test
    public void testListedKeysWithNullToListOnEveryBacking() {
        for (final boolean kLast : new boolean[] { false, true }) {
            final Map<String, Object> expected = expectedKZX(kLast);

            for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
                final String label = source.getKey() + (kLast ? " kLast" : " kFirst");
                final Map<String, List<Integer>> result = source.getValue()
                        .get()
                        .groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z"));
                assertSameEntriesInOrder(expected, result, label);

                // groupTo(keyMapper, mapFactory) and groupTo(keyMapper, valueMapper, mapFactory)
                assertSameEntriesInOrder(expected,
                        source.getValue().get().groupTo(v -> key(v, kLast), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z")),
                        label + " groupTo(k, f)");
                final Map<String, Object> expectedTimes10 = new LinkedHashMap<>();
                expectedTimes10.put("k", times10(kValues(kLast)));
                expectedTimes10.put("z", null);
                expectedTimes10.put("x", times10(xValues(kLast)));
                assertSameEntriesInOrder(expectedTimes10,
                        source.getValue()
                                .get()
                                .groupTo(v -> key(v, kLast), v -> v * 10, DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z")),
                        label + " groupTo(k, v, f)");
            }
        }
    }

    private static List<Integer> times10(final List<Integer> values) {
        final List<Integer> result = new ArrayList<>();

        for (final Integer v : values) {
            result.add(v * 10);
        }

        return result;
    }

    // A listed null key: the null key is an ordinary key since round 12 (D1), and a null value for it is no container either.
    @Test
    public void testListedNullKeyWithNull() {
        final Map<String, Object> expected = new LinkedHashMap<>();
        expected.put(null, Arrays.asList(1, 2));
        expected.put("z", null);
        expected.put("x", xValues(false));

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final Map<String, List<Integer>> result = source.getValue()
                    .get()
                    .groupTo(v -> v <= 2 ? null : "x", Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed(null, "z"));
            assertSameEntriesInOrder(expected, result, source.getKey());
        }
    }

    // A downstream with a finisher: the listed "k" is met by one slice only. r174: NullPointerException in the combiner of
    // counting() on every parallel backing.
    @Test
    public void testListedKeyWithNullCountingOnEveryBacking() {
        for (final boolean kLast : new boolean[] { false, true }) {
            final Map<String, Object> expected = new LinkedHashMap<>();
            expected.put("k", 2L);
            expected.put("x", 10L);

            for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
                final String label = source.getKey() + (kLast ? " kLast" : " kFirst");
                assertSameEntriesInOrder(expected,
                        source.getValue().get().groupTo(v -> key(v, kLast), Collectors.counting(), DeepReview20261130GroupToNullValueTest.<Long> listed("k")),
                        label);
            }
        }
    }

    // Unchanged, and now the same on every backing: a listed key that no element meets keeps its null, so a downstream
    // finisher is applied to null - counting()'s fails with NullPointerException, sequential and parallel alike.
    @Test
    public void testListedKeyNeverMetWithFinisherFailsOnEveryBacking() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            assertThrows(NullPointerException.class,
                    () -> source.getValue().get().groupTo(v -> key(v, false), Collectors.counting(), DeepReview20261130GroupToNullValueTest.<Long> listed("z")),
                    source.getKey());
        }
    }

    // Group on the original backing, then traverse the resulting entries sequentially to observe the map's key order.
    @Test
    public void testGroupByAndCountByWithListedKeys() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final Map<String, List<Integer>> grouped = new LinkedHashMap<>();
            source.getValue()
                    .get()
                    .groupBy(v -> key(v, false), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z"))
                    .sequential()
                    .forEach(e -> grouped.put(e.getKey(), e.getValue()));
            assertSameEntriesInOrder(expectedKZX(false), grouped, source.getKey() + " groupBy");

            final Map<String, Integer> counted = new LinkedHashMap<>();
            source.getValue()
                    .get()
                    .countBy(v -> key(v, true), DeepReview20261130GroupToNullValueTest.<Integer> listed("k"))
                    .sequential()
                    .forEach(e -> counted.put(e.getKey(), e.getValue()));
            final Map<String, Object> expectedCounts = new LinkedHashMap<>();
            expectedCounts.put("k", 2);
            expectedCounts.put("x", 10);
            assertSameEntriesInOrder(expectedCounts, counted, source.getKey() + " countBy");
        }
    }

    // flatGroupTo: elements 1 and 2 (or 11 and 12) go to "k" and "x", the others to "x"; "z" is never met.
    @Test
    public void testFlatGroupToWithListedKeys() {
        for (final boolean kLast : new boolean[] { false, true }) {
            final Map<String, Object> expected = new LinkedHashMap<>();
            expected.put("k", kValues(kLast));
            expected.put("z", null);
            expected.put("x", Arrays.asList(DATA));

            final Function<Integer, List<String>> keys = v -> "k".equals(key(v, kLast)) ? Arrays.asList("k", "x") : Arrays.asList("x");

            for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
                final String label = source.getKey() + (kLast ? " kLast" : " kFirst");
                assertSameEntriesInOrder(expected,
                        source.getValue()
                                .get()
                                .flatGroupTo(keys::apply, Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z")),
                        label);
            }
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Primitive streams: groupTo(keyMapper, downstream, mapFactory) on every backing

    private static <S> void checkPrimitive(final String type, final List<Supplier<S>> sources,
            final java.util.function.BiFunction<S, Boolean, Map<String, ? extends List<?>>> groupTo) {
        final String[] backings = { "array", "iterator", "parallel array/ARRAY", "parallel array/ITERATOR", "parallel iterator" };

        for (final boolean kLast : new boolean[] { false, true }) {
            for (int i = 0; i < sources.size(); i++) {
                assertSameEntriesInOrder(expectedKZX(kLast), groupTo.apply(sources.get(i).get(), kLast),
                        type + " " + backings[i] + (kLast ? " kLast" : " kFirst"));
            }
        }
    }

    @Test
    public void testPrimitiveStreams() {
        final byte[] bytes = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<ByteStream> checkPrimitive("byte",
                Arrays.asList(() -> ByteStream.of(bytes), () -> ByteStream.of(ByteIterator.of(bytes)),
                        () -> ByteStream.of(bytes).parallel(settings(SplitStrategy.ARRAY)),
                        () -> ByteStream.of(bytes).parallel(settings(SplitStrategy.ITERATOR)), () -> ByteStream.of(ByteIterator.of(bytes)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Byte>> listed("k", "z")));

        final char[] chars = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<CharStream> checkPrimitive("char",
                Arrays.asList(() -> CharStream.of(chars), () -> CharStream.of(CharIterator.of(chars)),
                        () -> CharStream.of(chars).parallel(settings(SplitStrategy.ARRAY)),
                        () -> CharStream.of(chars).parallel(settings(SplitStrategy.ITERATOR)), () -> CharStream.of(CharIterator.of(chars)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Character>> listed("k", "z")));

        final short[] shorts = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<ShortStream> checkPrimitive("short", Arrays.asList(() -> ShortStream.of(shorts),
                () -> ShortStream.of(ShortIterator.of(shorts)), () -> ShortStream.of(shorts).parallel(settings(SplitStrategy.ARRAY)),
                () -> ShortStream.of(shorts).parallel(settings(SplitStrategy.ITERATOR)), () -> ShortStream.of(ShortIterator.of(shorts)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Short>> listed("k", "z")));

        final int[] ints = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<IntStream> checkPrimitive("int",
                Arrays.asList(() -> IntStream.of(ints), () -> IntStream.of(IntIterator.of(ints)),
                        () -> IntStream.of(ints).parallel(settings(SplitStrategy.ARRAY)), () -> IntStream.of(ints).parallel(settings(SplitStrategy.ITERATOR)),
                        () -> IntStream.of(IntIterator.of(ints)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Integer>> listed("k", "z")));

        final long[] longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<LongStream> checkPrimitive("long",
                Arrays.asList(() -> LongStream.of(longs), () -> LongStream.of(LongIterator.of(longs)),
                        () -> LongStream.of(longs).parallel(settings(SplitStrategy.ARRAY)),
                        () -> LongStream.of(longs).parallel(settings(SplitStrategy.ITERATOR)), () -> LongStream.of(LongIterator.of(longs)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Long>> listed("k", "z")));

        final float[] floats = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<FloatStream> checkPrimitive("float", Arrays.asList(() -> FloatStream.of(floats),
                () -> FloatStream.of(FloatIterator.of(floats)), () -> FloatStream.of(floats).parallel(settings(SplitStrategy.ARRAY)),
                () -> FloatStream.of(floats).parallel(settings(SplitStrategy.ITERATOR)), () -> FloatStream.of(FloatIterator.of(floats)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Float>> listed("k", "z")));

        final double[] doubles = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        DeepReview20261130GroupToNullValueTest.<DoubleStream> checkPrimitive("double", Arrays.asList(() -> DoubleStream.of(doubles),
                () -> DoubleStream.of(DoubleIterator.of(doubles)), () -> DoubleStream.of(doubles).parallel(settings(SplitStrategy.ARRAY)),
                () -> DoubleStream.of(doubles).parallel(settings(SplitStrategy.ITERATOR)), () -> DoubleStream.of(DoubleIterator.of(doubles)).parallel(THREADS)),
                (s, kLast) -> s.groupTo(v -> key(v, kLast), Collectors.toList(), DeepReview20261130GroupToNullValueTest.<List<Double>> listed("k", "z")));
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Unchanged: maps from mapFactory without listed keys. Many keys and elements, so that the merge combines containers
    // of the same key from several workers; every backing gives the sequential result.

    @Test
    public void testEmptyFactoryMapsUnchanged() {
        final Integer[] data = new Integer[20_000];

        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }

        final Map<String, Supplier<Stream<Integer>>> sources = new LinkedHashMap<>();
        sources.put("array", () -> Stream.of(data));
        sources.put("parallel array/ARRAY", () -> Stream.of(data).parallel(settings(SplitStrategy.ARRAY)));
        sources.put("parallel array/ITERATOR", () -> Stream.of(data).parallel(settings(SplitStrategy.ITERATOR)));
        sources.put("parallel iterator", () -> Stream.of(Arrays.asList(data).iterator()).parallel(THREADS));

        final Map<String, Object> expectedLists = norm(Stream.of(data).groupTo(v -> "k" + v % 7, Collectors.toList(), HashMap::new));
        final Map<String, Long> expectedCounts = Stream.of(data).groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new);
        final Map<String, Object> expectedFlat = norm(
                Stream.of(data).flatGroupTo(v -> Arrays.asList("a" + v % 3, "b" + v % 5), Collectors.toList(), HashMap::new));

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources.entrySet()) {
            assertEquals(new HashMap<>(expectedLists),
                    new HashMap<>(norm(source.getValue().get().groupTo(v -> "k" + v % 7, Collectors.toList(), HashMap::new))), source.getKey());
            assertEquals(expectedCounts, source.getValue().get().groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new), source.getKey());
            assertEquals(new HashMap<>(expectedFlat),
                    new HashMap<>(norm(source.getValue().get().flatGroupTo(v -> Arrays.asList("a" + v % 3, "b" + v % 5), Collectors.toList(), HashMap::new))),
                    source.getKey() + " flatGroupTo");
        }

        final int[] ints = new int[20_000];

        for (int i = 0; i < ints.length; i++) {
            ints[i] = i;
        }

        final Map<String, Long> expectedIntCounts = IntStream.of(ints).groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new);
        assertEquals(expectedIntCounts,
                IntStream.of(ints).parallel(settings(SplitStrategy.ARRAY)).groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new));
        assertEquals(expectedIntCounts,
                IntStream.of(ints).parallel(settings(SplitStrategy.ITERATOR)).groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new));
        assertEquals(expectedIntCounts, IntStream.of(IntIterator.of(ints)).parallel(THREADS).groupTo(v -> "k" + v % 7, Collectors.counting(), HashMap::new));
    }
}
