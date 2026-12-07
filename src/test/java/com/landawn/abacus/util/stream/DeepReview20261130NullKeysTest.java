package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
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
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Tests for the owner decision D1 of round 12 of the deep review 2026-11-30 of com.landawn.abacus.util.stream: the
 * {@code groupTo} / {@code groupBy} / {@code countBy} (and {@code groupByToEntry} / {@code countByToEntry}) operations of
 * {@link Stream}, {@link EntryStream} and the primitive streams accept a {@code null} key, as {@link Seq} does, on every
 * backing (array, iterator, parallel array with either split strategy, parallel iterator). They threw
 * {@code NullPointerException("element cannot be mapped to a null key")} before. A map from {@code mapFactory} that
 * cannot hold a {@code null} key fails with its own exception, as in {@code Seq}; the public grouping collectors and
 * {@code flatGroupTo} keep rejecting a {@code null} key (round 13, F6: {@code flatGroupTo} accepts it now too).
 */
public class DeepReview20261130NullKeysTest extends TestBase {

    private static final String REJECTED = "element cannot be mapped to a null key";

    // 2 is mapped to the null key, 1 and 3 to "k"
    private static String key(final Integer x) {
        return x == 2 ? null : "k";
    }

    private static ParallelSettings settings(final SplitStrategy splitStrategy) {
        return ParallelSettings.builder().splitStrategy(splitStrategy).maxThreadNum(2).build();
    }

    // name -> a new stream over 1, 2, 3 on each backing
    private static Map<String, Supplier<Stream<Integer>>> sources() {
        final Map<String, Supplier<Stream<Integer>>> sources = new LinkedHashMap<>();
        sources.put("array", () -> Stream.of(1, 2, 3));
        sources.put("iterator", () -> Stream.of(Arrays.asList(1, 2, 3).iterator()));
        sources.put("parallel array/ARRAY", () -> Stream.of(1, 2, 3).parallel(settings(SplitStrategy.ARRAY)));
        sources.put("parallel array/ITERATOR", () -> Stream.of(1, 2, 3).parallel(settings(SplitStrategy.ITERATOR)));
        sources.put("parallel iterator", () -> Stream.of(Arrays.asList(1, 2, 3).iterator()).parallel(2));
        return sources;
    }

    // A HashMap copy whose list values are sorted: a parallel stream does not keep the encounter order inside a group.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Map<Object, Object> norm(final Map<?, ?> map) {
        final Map<Object, Object> result = new HashMap<>();

        for (final Map.Entry<?, ?> e : map.entrySet()) {
            Object v = e.getValue();

            if (v instanceof Collection) {
                final List sorted = new ArrayList((Collection) v);
                sorted.sort(null);
                v = sorted;
            }

            result.put(e.getKey(), v);
        }

        return result;
    }

    private static Map<Object, Object> entriesToMap(final List<? extends Map.Entry<?, ?>> entries) {
        final Map<Object, Object> result = new HashMap<>();

        for (final Map.Entry<?, ?> e : entries) {
            assertTrue(!result.containsKey(e.getKey()), "duplicate key " + e.getKey());
            result.put(e.getKey(), e.getValue());
        }

        return norm(result);
    }

    private static Map<Object, Object> expected(final Object nullKeyValue, final Object kValue) {
        final Map<Object, Object> expected = new HashMap<>();
        expected.put(null, nullKeyValue);
        expected.put("k", kValue);
        return expected;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Stream.groupTo: every overload, every backing

    @Test
    public void testGroupToEveryOverloadAndBacking() {
        final Map<Object, Object> lists = expected(Arrays.asList(2), Arrays.asList(1, 3));
        final Map<Object, Object> mappedLists = expected(Arrays.asList(20), Arrays.asList(10, 30));
        final Map<Object, Object> counts = expected(1L, 2L);
        final Map<Object, Object> sums = expected(20, 40);

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();
            final Supplier<Stream<Integer>> s = source.getValue();

            assertEquals(lists, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key)), label);
            assertEquals(lists, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, () -> new LinkedHashMap<>())), label);
            assertEquals(mappedLists, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, x -> x * 10)), label);
            assertEquals(mappedLists, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, x -> x * 10, LinkedHashMap::new)), label);
            assertEquals(counts, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, Collectors.counting())), label);
            assertEquals(counts, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, Collectors.counting(), LinkedHashMap::new)), label);
            assertEquals(sums, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, x -> x * 10, Collectors.summingInt(x -> x))), label);
            assertEquals(sums, norm(s.get().groupTo(DeepReview20261130NullKeysTest::key, x -> x * 10, Collectors.summingInt(x -> x), LinkedHashMap::new)),
                    label);
        }
    }

    // Stream.groupBy / groupByToEntry / countBy / countByToEntry: every overload (lazy, built on traversal), every backing
    @Test
    public void testGroupByCountByEveryOverloadAndBacking() {
        final Map<Object, Object> lists = expected(Arrays.asList(2), Arrays.asList(1, 3));
        final Map<Object, Object> mappedLists = expected(Arrays.asList(20), Arrays.asList(10, 30));
        final Map<Object, Object> counts = expected(1L, 2L);
        final Map<Object, Object> intCounts = expected(1, 2);
        final Map<Object, Object> sums = expected(20, 40);
        final Function<Integer, String> k = DeepReview20261130NullKeysTest::key;

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();
            final Supplier<Stream<Integer>> s = source.getValue();

            assertEquals(lists, entriesToMap(s.get().groupBy(k).toList()), label);
            assertEquals(lists, entriesToMap(s.get().groupBy(k, () -> new LinkedHashMap<String, List<Integer>>()).toList()), label);
            assertEquals(mappedLists, entriesToMap(s.get().groupBy(k, x -> x * 10).toList()), label);
            assertEquals(mappedLists, entriesToMap(s.get().groupBy(k, x -> x * 10, () -> new LinkedHashMap<String, List<Integer>>()).toList()), label);
            assertEquals(counts, entriesToMap(s.get().groupBy(k, Collectors.counting()).toList()), label);
            assertEquals(counts, entriesToMap(s.get().groupBy(k, Collectors.counting(), LinkedHashMap::new).toList()), label);
            assertEquals(sums, entriesToMap(s.get().groupBy(k, x -> x * 10, Collectors.summingInt(x -> x)).toList()), label);
            assertEquals(sums, entriesToMap(s.get().groupBy(k, x -> x * 10, Collectors.summingInt(x -> x), LinkedHashMap::new).toList()), label);

            assertEquals(lists, norm(s.get().groupByToEntry(k).toMap()), label);
            assertEquals(lists, norm(s.get().groupByToEntry(k, () -> new LinkedHashMap<String, List<Integer>>()).toMap()), label);
            assertEquals(mappedLists, norm(s.get().groupByToEntry(k, x -> x * 10).toMap()), label);
            assertEquals(mappedLists, norm(s.get().groupByToEntry(k, x -> x * 10, () -> new LinkedHashMap<String, List<Integer>>()).toMap()), label);
            assertEquals(counts, norm(s.get().groupByToEntry(k, Collectors.counting()).toMap()), label);
            assertEquals(counts, norm(s.get().groupByToEntry(k, Collectors.counting(), LinkedHashMap::new).toMap()), label);
            assertEquals(sums, norm(s.get().groupByToEntry(k, x -> x * 10, Collectors.summingInt(x -> x)).toMap()), label);
            assertEquals(sums, norm(s.get().groupByToEntry(k, x -> x * 10, Collectors.summingInt(x -> x), LinkedHashMap::new).toMap()), label);

            assertEquals(intCounts, entriesToMap(s.get().countBy(k).toList()), label);
            assertEquals(intCounts, entriesToMap(s.get().countBy(k, LinkedHashMap::new).toList()), label);
            assertEquals(intCounts, norm(s.get().countByToEntry(k).toMap()), label);
            assertEquals(intCounts, norm(s.get().countByToEntry(k, LinkedHashMap::new).toMap()), label);
        }
    }

    // Sequentially the result is exactly Seq's: same entries, same iteration order (first occurrence for a LinkedHashMap).
    @Test
    public void testSequentialResultsEqualSeq() throws Exception {
        for (final String backing : new String[] { "array", "iterator" }) {
            final Supplier<Stream<Integer>> s = sources().get(backing);

            assertEquals(Seq.of(1, 2, 3).groupTo(DeepReview20261130NullKeysTest::key).toString(),
                    s.get().groupTo(DeepReview20261130NullKeysTest::key).toString(), backing);
            assertEquals("{k=[1, 3], null=[2]}", s.get().groupTo(DeepReview20261130NullKeysTest::key, () -> new LinkedHashMap<>()).toString(), backing);
            assertEquals(Seq.of(1, 2, 3).groupTo(DeepReview20261130NullKeysTest::key, () -> new LinkedHashMap<>()).toString(),
                    s.get().groupTo(DeepReview20261130NullKeysTest::key, () -> new LinkedHashMap<>()).toString(), backing);
            assertEquals(Seq.of(1, 2, 3).groupTo(DeepReview20261130NullKeysTest::key, Collectors.counting(), LinkedHashMap::new).toString(),
                    s.get().groupTo(DeepReview20261130NullKeysTest::key, Collectors.counting(), LinkedHashMap::new).toString(), backing);
            assertEquals(Seq.of(1, 2, 3).groupBy(DeepReview20261130NullKeysTest::key).toList().toString(),
                    s.get().groupBy(DeepReview20261130NullKeysTest::key).toList().toString(), backing);
            assertEquals(Seq.of(1, 2, 3).countBy(DeepReview20261130NullKeysTest::key, LinkedHashMap::new).toList().toString(),
                    s.get().countBy(DeepReview20261130NullKeysTest::key, LinkedHashMap::new).toList().toString(), backing);
            assertEquals("[k=2, null=1]", s.get().countBy(DeepReview20261130NullKeysTest::key, LinkedHashMap::new).toList().toString(), backing);
        }
    }

    // The terminal operation still closes the stream; the null-key group is built like any other (finisher included).
    @Test
    public void testNullKeyGroupClosesAndFinishes() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final AtomicInteger closed = new AtomicInteger();
            final Map<String, String> joined = source.getValue()
                    .get()
                    .onClose(closed::incrementAndGet)
                    .groupTo(x -> (String) null, x -> String.valueOf(x), Collectors.joining(), HashMap::new);

            assertEquals(1, joined.size(), source.getKey());
            assertEquals(3, joined.get(null).length(), source.getKey());
            assertEquals(1, closed.get(), source.getKey());
        }
    }

    // Many elements: the null key lands in the partial map of several workers, which are merged as for any other key.
    @Test
    public void testParallelNullKeyAcrossWorkers() {
        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 10_000; i++) {
            data.add(i);
        }

        final Map<Object, Object> expectedCounts = new HashMap<>();
        expectedCounts.put(null, 3334);
        expectedCounts.put(1, 3333);
        expectedCounts.put(2, 3333);

        final List<Supplier<Stream<Integer>>> parallel = Arrays.asList(() -> Stream.of(data).parallel(4), //
                () -> Stream.of(data).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build()),
                () -> Stream.of(data.iterator()).parallel(4));

        for (final Supplier<Stream<Integer>> s : parallel) {
            assertEquals(expectedCounts, entriesToMap(s.get().countBy(i -> i % 3 == 0 ? null : i % 3, LinkedHashMap::new).toList()));

            final Map<Integer, List<Integer>> groups = s.get().groupTo(i -> i % 3 == 0 ? null : i % 3);
            assertEquals(3, groups.size());
            assertEquals(3334, groups.get(null).size());
            assertTrue(groups.get(null).stream().allMatch(i -> i % 3 == 0));
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // A map from mapFactory that cannot hold a null key fails with its own exception, as in Seq; the stream is closed.

    @Test
    public void testMapFactoryThatRejectsNullKeyFailsWithItsOwnException() throws Exception {
        final Class<? extends Throwable> seqTreeMap = assertThrows(Throwable.class,
                () -> Seq.of(1, 2, 3).groupTo(DeepReview20261130NullKeysTest::key, () -> new TreeMap<String, List<Integer>>())).getClass();
        final Class<? extends Throwable> seqConcurrent = assertThrows(Throwable.class,
                () -> Seq.of(1, 2, 3).groupTo(DeepReview20261130NullKeysTest::key, () -> new ConcurrentHashMap<String, List<Integer>>())).getClass();
        assertEquals(NullPointerException.class, seqTreeMap);
        assertEquals(NullPointerException.class, seqConcurrent);

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();
            final Supplier<Stream<Integer>> s = source.getValue();
            final AtomicInteger closed = new AtomicInteger();

            NullPointerException e = assertThrows(NullPointerException.class,
                    () -> s.get().onClose(closed::incrementAndGet).groupTo(DeepReview20261130NullKeysTest::key, () -> new TreeMap<String, List<Integer>>()),
                    label);
            // The map's own exception, not the library's former null-key check. Not asserted through the stack trace: in
            // a long-running JVM a hot implicit NullPointerException may be thrown without one (OmitStackTraceInFastThrow).
            assertNotEquals("element cannot be mapped to a null key", e.getMessage(), label);
            assertEquals(1, closed.get(), label);

            e = assertThrows(NullPointerException.class,
                    () -> s.get()
                            .onClose(closed::incrementAndGet)
                            .groupTo(DeepReview20261130NullKeysTest::key, Collectors.counting(), () -> new ConcurrentHashMap<String, Long>()),
                    label);
            assertNotEquals("element cannot be mapped to a null key", e.getMessage(), label);
            assertEquals(2, closed.get(), label);

            // lazy: fails when the grouping runs, on the first traversal call
            final Stream<Map.Entry<String, Integer>> lazy = s.get().countBy(DeepReview20261130NullKeysTest::key, () -> new TreeMap<String, Integer>());
            assertThrows(NullPointerException.class, lazy::toList, label);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Unchanged: a caller's map pre-populated with key -> null keeps Stream's behaviour (the null container is replaced),
    // the same for a null key as for a non-null key; Seq fails on it (NullPointerException) for both, as before.

    @Test
    public void testPrePopulatedKeyToNullKeepsStreamBehaviour() throws Exception {
        for (final String key : new String[] { "k", null }) {
            final Supplier<Map<String, List<Integer>>> prePopulated = () -> {
                final Map<String, List<Integer>> m = new HashMap<>();
                m.put(key, null);
                return m;
            };

            for (final String backing : new String[] { "array", "iterator" }) {
                assertEquals(Arrays.asList(1, 2, 3), sources().get(backing).get().groupTo(x -> key, prePopulated).get(key), backing + " key=" + key);
            }

            assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).groupTo(x -> key, prePopulated), "Seq key=" + key);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Unchanged: the public grouping collectors (as java.util.stream.Collectors) and flatGroupTo reject a null key.
    // (round 13, F6): flatGroupTo accepts it now.

    @Test
    public void testCollectorsAndFlatGroupToStillRejectNullKey() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();
            final Supplier<Stream<Integer>> s = source.getValue();

            assertEquals(REJECTED,
                    assertThrows(NullPointerException.class, () -> s.get().collect(Collectors.groupingBy(DeepReview20261130NullKeysTest::key))).getMessage(),
                    label);
            assertEquals(REJECTED,
                    assertThrows(NullPointerException.class, () -> s.get().collect(Collectors.groupingByConcurrent(DeepReview20261130NullKeysTest::key)))
                            .getMessage(),
                    label);
            assertEquals(REJECTED,
                    assertThrows(NullPointerException.class, () -> s.get().collect(Collectors.countingBy(DeepReview20261130NullKeysTest::key))).getMessage(),
                    label);
            // (round 13, F6): flatGroupTo accepts a null key now, as groupTo (it threw NullPointerException(REJECTED)).
            final Map<Object, Object> expected = new HashMap<>();
            expected.put(null, Arrays.asList(2));
            expected.put("k", Arrays.asList(1, 3));
            assertEquals(expected, norm(s.get().flatGroupTo(x -> Arrays.asList(DeepReview20261130NullKeysTest.key(x)))), label);
        }
    }

    // ----------------------------------------------------------------------------------------------------------------
    // EntryStream

    @Test
    public void testEntryStreamGroupByAndGroupTo() {
        final Map<String, Integer> source = new LinkedHashMap<>();
        source.put("a", 1);
        source.put(null, 2);
        source.put("b", 3);

        final Map<Object, Object> lists = new HashMap<>();
        lists.put(null, Arrays.asList(2));
        lists.put("a", Arrays.asList(1));
        lists.put("b", Arrays.asList(3));

        final Map<Object, Object> counts = new HashMap<>();
        counts.put(null, 1L);
        counts.put("a", 1L);
        counts.put("b", 1L);

        final Map<Object, Object> mapped = new HashMap<>();
        mapped.put(null, Arrays.asList(2));
        mapped.put("k", Arrays.asList(1, 3));

        final Map<Object, Object> mappedCounts = new HashMap<>();
        mappedCounts.put(null, 1L);
        mappedCounts.put("k", 2L);

        final Function<Map.Entry<String, Integer>, String> k = e -> e.getKey() == null ? null : "k";

        for (final boolean parallel : new boolean[] { false, true }) {
            final Supplier<EntryStream<String, Integer>> s = () -> parallel ? EntryStream.of(source).parallel(2) : EntryStream.of(source);
            final String label = "parallel=" + parallel;

            assertEquals(lists, norm(s.get().groupBy().toMap()), label);
            assertEquals(lists, norm(s.get().groupBy(() -> new LinkedHashMap<String, List<Integer>>()).toMap()), label);
            assertEquals(counts, norm(s.get().groupBy(Collectors.counting()).toMap()), label);
            assertEquals(counts, norm(s.get().groupBy(Collectors.counting(), LinkedHashMap::new).toMap()), label);
            assertEquals(mapped, norm(s.get().groupBy(k, Map.Entry::getValue).toMap()), label);
            assertEquals(mapped, norm(s.get().groupBy(k, Map.Entry::getValue, () -> new LinkedHashMap<String, List<Integer>>()).toMap()), label);
            assertEquals(mappedCounts, norm(s.get().groupBy(k, Collectors.counting()).toMap()), label);
            assertEquals(mappedCounts, norm(s.get().groupBy(k, Collectors.counting(), LinkedHashMap::new).toMap()), label);

            assertEquals(lists, norm(s.get().groupTo()), label);
            assertEquals(lists, norm(s.get().groupTo(LinkedHashMap::new)), label);
            assertEquals(Integer.valueOf(3), s.get().groupToThenApply(Map::size), label);

            final List<Map<String, List<Integer>>> accepted = new ArrayList<>();
            s.get().groupToThenAccept(accepted::add);
            assertEquals(lists, norm(accepted.get(0)), label);
        }

        // sequentially in first-occurrence order
        assertEquals("{a=[1], null=[2], b=[3]}", EntryStream.of(source).groupTo(LinkedHashMap::new).toString());
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Primitive streams: groupTo(keyMapper, downstream [, mapFactory]) on every backing

    private static <S> void checkPrimitive(final String type, final List<Supplier<S>> sources,
            final java.util.function.BiFunction<S, Boolean, Map<String, Long>> groupTo) {
        final Map<String, Long> expectedCounts = new HashMap<>();
        expectedCounts.put(null, 1L);
        expectedCounts.put("k", 2L);

        for (int i = 0; i < sources.size(); i++) {
            final String label = type + " source " + i;
            assertEquals(expectedCounts, groupTo.apply(sources.get(i).get(), false), label);

            final Map<String, Long> withFactory = groupTo.apply(sources.get(i).get(), true);
            assertTrue(withFactory instanceof LinkedHashMap, label);
            assertEquals(expectedCounts, withFactory, label);

            if (i < 2) { // sequential: first-occurrence order
                assertEquals("{k=2, null=1}", withFactory.toString(), label);
            }
        }
    }

    @Test
    public void testPrimitiveStreamsGroupTo() {
        final byte[] bytes = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<ByteStream> checkPrimitive("byte",
                Arrays.asList(() -> ByteStream.of(bytes), () -> ByteStream.of(ByteIterator.of(bytes)),
                        () -> ByteStream.of(bytes).parallel(settings(SplitStrategy.ARRAY)),
                        () -> ByteStream.of(bytes).parallel(settings(SplitStrategy.ITERATOR)), () -> ByteStream.of(ByteIterator.of(bytes)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));

        final char[] chars = { 'a', 'b', 'c' };
        DeepReview20261130NullKeysTest.<CharStream> checkPrimitive("char",
                Arrays.asList(() -> CharStream.of(chars), () -> CharStream.of(CharIterator.of(chars)),
                        () -> CharStream.of(chars).parallel(settings(SplitStrategy.ARRAY)),
                        () -> CharStream.of(chars).parallel(settings(SplitStrategy.ITERATOR)), () -> CharStream.of(CharIterator.of(chars)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 'b' ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 'b' ? null : "k", Collectors.counting()));

        final short[] shorts = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<ShortStream> checkPrimitive("short",
                Arrays.asList(() -> ShortStream.of(shorts), () -> ShortStream.of(ShortIterator.of(shorts)),
                        () -> ShortStream.of(shorts).parallel(settings(SplitStrategy.ARRAY)),
                        () -> ShortStream.of(shorts).parallel(settings(SplitStrategy.ITERATOR)), () -> ShortStream.of(ShortIterator.of(shorts)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));

        final int[] ints = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<IntStream> checkPrimitive("int",
                Arrays.asList(() -> IntStream.of(ints), () -> IntStream.of(IntIterator.of(ints)),
                        () -> IntStream.of(ints).parallel(settings(SplitStrategy.ARRAY)), () -> IntStream.of(ints).parallel(settings(SplitStrategy.ITERATOR)),
                        () -> IntStream.of(IntIterator.of(ints)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));

        final long[] longs = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<LongStream> checkPrimitive("long",
                Arrays.asList(() -> LongStream.of(longs), () -> LongStream.of(LongIterator.of(longs)),
                        () -> LongStream.of(longs).parallel(settings(SplitStrategy.ARRAY)),
                        () -> LongStream.of(longs).parallel(settings(SplitStrategy.ITERATOR)), () -> LongStream.of(LongIterator.of(longs)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));

        final float[] floats = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<FloatStream> checkPrimitive("float",
                Arrays.asList(() -> FloatStream.of(floats), () -> FloatStream.of(FloatIterator.of(floats)),
                        () -> FloatStream.of(floats).parallel(settings(SplitStrategy.ARRAY)),
                        () -> FloatStream.of(floats).parallel(settings(SplitStrategy.ITERATOR)), () -> FloatStream.of(FloatIterator.of(floats)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));

        final double[] doubles = { 1, 2, 3 };
        DeepReview20261130NullKeysTest.<DoubleStream> checkPrimitive("double", Arrays.asList(() -> DoubleStream.of(doubles),
                () -> DoubleStream.of(DoubleIterator.of(doubles)), () -> DoubleStream.of(doubles).parallel(settings(SplitStrategy.ARRAY)),
                () -> DoubleStream.of(doubles).parallel(settings(SplitStrategy.ITERATOR)), () -> DoubleStream.of(DoubleIterator.of(doubles)).parallel(2)),
                (s, f) -> f ? s.groupTo(v -> v == 2 ? null : "k", Collectors.counting(), LinkedHashMap::new)
                        : s.groupTo(v -> v == 2 ? null : "k", Collectors.counting()));
    }

    // A primitive stream's mapFactory that cannot hold a null key fails with its own exception and closes the stream.
    @Test
    public void testPrimitiveMapFactoryThatRejectsNullKey() {
        final int[] ints = { 1, 2, 3 };
        final List<Supplier<IntStream>> sources = Arrays.asList(() -> IntStream.of(ints), () -> IntStream.of(IntIterator.of(ints)),
                () -> IntStream.of(ints).parallel(settings(SplitStrategy.ARRAY)), () -> IntStream.of(IntIterator.of(ints)).parallel(2));

        for (final Supplier<IntStream> s : sources) {
            final AtomicInteger closed = new AtomicInteger();
            assertThrows(NullPointerException.class,
                    () -> s.get().onClose(closed::incrementAndGet).groupTo(v -> v == 2 ? null : "k", Collectors.counting(), () -> new TreeMap<String, Long>()));
            assertEquals(1, closed.get());
        }

        // a TreeMap whose comparator accepts null is fine
        final TreeMap<String, Long> nullsFirst = IntStream.of(ints)
                .groupTo(v -> v == 2 ? null : "k", Collectors.counting(), () -> new TreeMap<String, Long>(java.util.Comparator.nullsFirst(String::compareTo)));
        assertEquals("{null=1, k=2}", nullsFirst.toString());
        assertSame(TreeMap.class, nullsFirst.getClass());
    }
}
