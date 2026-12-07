package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorFloatStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final float[] TEST_ARRAY = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f, 17.0f,
            18.0f, 19.0f, 20.0f, 21.0f, 22.0f, 23.0f, 24.0f, 25.0f, 26.0f };
    private static final float[] DEFAULT_ARRAY = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f };

    private FloatStream parallelStream;

    protected FloatStream createFloatStream(float... elements) {
        return FloatStream.of(elements)
                .map(e -> (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final FloatStream testStream = createFloatStream(1, 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce(0, (left, right) -> {
            if (right == 2) {
                slowWorkerStarted.countDown();
                sleepForWorkerOverlap();
                slowWorkerFinished.set(true);
                return left + right;
            }

            awaitWorkerStart(slowWorkerStarted);
            throw new IllegalStateException("worker failure");
        }));

        assertEquals("worker failure", thrown.getMessage());
        assertTrue(slowWorkerFinished.get());
        assertTrue(closeObservedFinishedWorker.get());
    }

    private static void awaitWorkerStart(final CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for sibling worker");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void sleepForWorkerOverlap() {
        try {
            Thread.sleep(200);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @BeforeEach
    public void setUp() {
        parallelStream = createFloatStream(DEFAULT_ARRAY);
    }

    // Tests using thread count = 1 to exercise the canBeSequential sequential fallback branches
    protected FloatStream createSingleThreadFloatStream(float... elements) {
        return FloatStream.of(elements).map(e -> (e + 0)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
    }

    @Test
    public void testFilter() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        List<Float> result = stream.filter(f -> f > 20.0f).toList();
        assertEquals(6, result.size());
        for (Float f : result) {
            assertTrue(f > 20.0f);
        }

        FloatStream emptyStream = createFloatStream(new float[] {});
        List<Float> emptyResult = emptyStream.filter(f -> true).toList();
        assertEquals(0, emptyResult.size());
    }

    @Test
    @DisplayName("Test edge cases")
    public void testEdgeCases() {
        parallelStream = createFloatStream(new float[0]);
        assertEquals(0, parallelStream.count());

        parallelStream = createFloatStream(new float[] { 42.5f });
        assertEquals(42.5f, parallelStream.first().get());

        parallelStream = createFloatStream(new float[] { -5.0f, -3.0f, -1.0f, 0.0f, 1.0f, 3.0f, 5.0f });
        long positiveCount = parallelStream.filter(f -> f > 0).count();
        assertEquals(3, positiveCount);

        parallelStream = createFloatStream(new float[] { Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1.0f });
        long finiteCount = parallelStream.filter(Float::isFinite).count();
        assertEquals(1, finiteCount);
    }

    @Test
    public void testFilter_singleThread() {
        List<Float> result = createSingleThreadFloatStream(TEST_ARRAY).filter(f -> f > 20.0f).toList();
        assertEquals(6, result.size());
        for (Float f : result) {
            assertTrue(f > 20.0f);
        }
    }

    @Test
    @DisplayName("Test exception handling in parallel operations")
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            parallelStream.filter(f -> {
                if (f == 5.0f) {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        parallelStream = createFloatStream(TEST_ARRAY);
        assertThrows(RuntimeException.class, () -> {
            parallelStream.map(f -> {
                if (f == 7.0f) {
                    throw new RuntimeException("Test exception in map");
                }
                return f;
            }).toArray();
        });
    }

    @Test
    @DisplayName("Test parallel stream state after operations")
    public void testStreamStateAfterOperations() {
        parallelStream.count();

        assertThrows(IllegalStateException.class, () -> {
            parallelStream.filter(f -> f > 5).count();
        });
    }

    @Test
    public void testTakeWhile() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        FloatPredicate predicate = f -> f < 4.0f;
        List<Float> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(3.0f));
        assertFalse(result.contains(4.0f));
    }

    @Test
    public void testTakeWhile_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }).takeWhile(f -> f < 4.0f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(3.0f));
    }

    @Test
    public void testDropWhile() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f });
        List<Float> result = stream.dropWhile(f -> f < 4.0f).toList();
        assertHaveSameElements(Arrays.asList(4.0f, 5.0f), result);

        FloatStream stream2 = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        List<Float> result2 = stream2.dropWhile(f -> true).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testDropWhile_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }).dropWhile(f -> f < 4.0f).toList();
        assertHaveSameElements(Arrays.asList(4.0f, 5.0f), result);
    }

    @Test
    public void testMap() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        FloatUnaryOperator mapper = f -> f + 1.0f;
        List<Float> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(2.0f));
        assertFalse(result.contains(1.0f));
    }

    @Test
    public void testMap_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).map(f -> f * 2.0f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(4.0f));
        assertTrue(result.contains(6.0f));
    }

    @Test
    public void testMapToInt() {
        FloatStream stream = createFloatStream(new float[] { 1.5f, 2.5f, 3.5f });
        List<Integer> result = stream.mapToInt(f -> (int) f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testMapToInt_singleThread() {
        List<Integer> result = createSingleThreadFloatStream(new float[] { 1.5f, 2.5f, 3.5f }).mapToInt(f -> (int) f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testMapToLong() {
        FloatStream stream = createFloatStream(new float[] { 10.1f, 20.9f, 30.0f });
        FloatToLongFunction mapper = f -> (long) f;
        List<Long> result = stream.mapToLong(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10L));
        assertTrue(result.contains(20L));
        assertTrue(result.contains(30L));
    }

    @Test
    public void testMapToLong_singleThread() {
        List<Long> result = createSingleThreadFloatStream(new float[] { 10.1f, 20.9f, 30.0f }).mapToLong(f -> (long) f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10L));
        assertTrue(result.contains(20L));
        assertTrue(result.contains(30L));
    }

    @Test
    public void testMapToDouble() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        List<Double> result = stream.mapToDouble(f -> (double) f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
    }

    @Test
    public void testMapToDouble_singleThread() {
        List<Double> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).mapToDouble(f -> (double) f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
    }

    @Test
    public void testMapToObj() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        FloatFunction<String> mapper = f -> "Float_" + f;
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("Float_1.0"));
        assertTrue(result.contains("Float_26.0"));
    }

    @Test
    public void testMapToObj_singleThread() {
        List<String> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).mapToObj(f -> "val_" + f).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("val_1.0"));
        assertTrue(result.contains("val_2.0"));
    }

    @Test
    public void testFlatMapFloatArray() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatFunction<float[]> mapper = f -> new float[] { f, f + 0.5f };
        List<Float> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    @DisplayName("Test flatMap method")
    public void testFlatMap() {
        FloatStream flattened = parallelStream.flatMap(f -> FloatStream.of(f, f + 10));
        float[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        flattened = parallelStream.flatMap(f -> f % 2 == 0 ? FloatStream.of(f) : FloatStream.empty());
        assertArrayEquals(new float[] { 2.0f }, flattened.toArray());
    }

    @Test
    public void testFlatMap_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMap(f -> FloatStream.of(f, f + 10.0f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(11.0f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(12.0f));
    }

    @Test
    public void testFlatmap_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMapArray(f -> new float[] { f, f + 0.5f }).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testFlatmapCollection() {
        List<Float> r = createFloatStream(new float[] { 1f, 2f }).flatmap(f -> Arrays.asList(f, f * 10f)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1f, 10f, 2f, 20f), r);

        // empty
        assertEquals(0, createFloatStream(new float[] {}).flatmap(f -> Arrays.asList((Float) f)).count());
        assertEquals(0, createFloatStream(new float[] { 1f }).flatmap(f -> java.util.Collections.<Float> emptyList()).count());
        assertEquals(0, createFloatStream(new float[] { 1f }).flatmap(f -> (java.util.Collection<Float>) null).count());

        // null elements -> 0f
        float[] withNulls = createFloatStream(new float[] { 1f }).flatmap(f -> Arrays.asList((Float) null, 7.5f)).toArray();
        assertHaveSameElements(new float[] { 0f, 7.5f }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        List<Float> r = createSingleThreadFloatStream(new float[] { 1f, 2f }).flatmap(f -> Arrays.asList(f, f + 10f)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1f, 11f, 2f, 12f), r);

        float[] withNulls = createSingleThreadFloatStream(new float[] { 1f }).flatmap(f -> Arrays.asList((Float) null, f)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0f, withNulls[0], 0.0001f);
        assertEquals(1f, withNulls[1], 0.0001f);
    }

    @Test
    public void testFlatMapToInt() {
        FloatStream stream = createFloatStream(new float[] { 1.5f, 2.5f });
        List<Integer> result = stream.flatMapToInt(f -> IntStream.of((int) f, (int) (f * 2))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(3));
        assertTrue(result.contains(2));
        assertTrue(result.contains(5));
    }

    @Test
    public void testFlatMapToInt_singleThread() {
        List<Integer> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMapToInt(f -> IntStream.of((int) f, (int) (f * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(10));
    }

    @Test
    public void testFlatMapToLong() {
        FloatStream stream = createFloatStream(new float[] { 1.5f, 2.8f });
        FloatFunction<LongStream> mapper = f -> LongStream.of((long) f, (long) (f * 2));
        List<Long> result = stream.flatMapToLong(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(3L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(5L));
    }

    @Test
    public void testFlatMapToLong_singleThread() {
        List<Long> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMapToLong(f -> LongStream.of((long) f, (long) (f * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(10L));
    }

    @Test
    public void testFlatMapToDouble() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        List<Double> result = stream.flatMapToDouble(f -> DoubleStream.of(f, f + 0.5f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMapToDouble_singleThread() {
        List<Double> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMapToDouble(f -> DoubleStream.of(f, f + 0.5)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
    }

    @Test
    public void testFlatMapToObjStream() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatFunction<Stream<String>> mapper = f -> Stream.of("A" + f, "B" + f);
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B1.0"));
        assertTrue(result.contains("A2.0"));
        assertTrue(result.contains("B2.0"));
    }

    @Test
    public void testFlatmapToObj() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        List<String> result = stream.flatmapToObj(f -> Arrays.asList("X" + f, "Y" + f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1.0", "Y1.0", "X2.0", "Y2.0")));
    }

    @Test
    @DisplayName("Test flatMapToObj method")
    public void testFlatMapToObj() {
        Stream<String> flattened = parallelStream.flatMapToObj(f -> Stream.of("A" + f, "B" + f));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B10.0"));
    }

    @Test
    public void testFlatMapToObj_largeArray() {
        List<String> result = createFloatStream(TEST_ARRAY).flatMapToObj(f -> Stream.of(new String[] { "v" + f })).toList();
        assertEquals(26, result.size());
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createFloatStream(TEST_ARRAY).flatmapToObj(f -> Arrays.asList("a" + f, "b" + f)).toList();
        assertEquals(52, result.size());
    }

    @Test
    public void testFlatMapToObj_singleThread() {
        List<String> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatMapToObj(f -> Stream.of("A" + f, "B" + f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B2.0"));
    }

    @Test
    public void testFlatmapToObj_singleThread() {
        List<String> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).flatmapToObj(f -> Arrays.asList("X" + f, "Y" + f)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1.0", "Y1.0", "X2.0", "Y2.0")));
    }

    @Test
    public void testOnEach() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        List<Float> consumed = new ArrayList<>();
        FloatConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(f -> {
        });
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testOnEach_singleThread() {
        List<Float> consumed = new ArrayList<>();
        createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).onEach(f -> {
            synchronized (consumed) {
                consumed.add(f);
            }
        }).forEach(f -> {
        });
        assertEquals(3, consumed.size());
    }

    @Test
    public void testForEach_singleThread() {
        List<Float> collected = new ArrayList<>();
        createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).forEach(f -> collected.add(f));
        assertHaveSameElements(Arrays.asList(1.0f, 2.0f, 3.0f), collected);
    }

    @Test
    public void testForEachWithException() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(f -> {
                if (count.incrementAndGet() > 5) {
                    throw new RuntimeException("Test Exception");
                }
            });
        });
    }

    @Test
    public void testToMap() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 1.0f });
        Map<String, Float> result = stream.toMap(f -> "Key_" + f, f -> f, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(2.0f, result.get("Key_1.0"), 0.0001f);
        assertEquals(2.0f, result.get("Key_2.0"), 0.0001f);
        assertEquals(3.0f, result.get("Key_3.0"), 0.0001f);
    }

    @Test
    public void testToMap_singleThread() {
        Map<String, Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).toMap(f -> "Key_" + f, f -> f, (v1, v2) -> v1 + v2,
                java.util.HashMap::new);
        assertEquals(3, result.size());
        assertEquals(1.0f, result.get("Key_1.0"), 0.0001f);
    }

    @Test
    public void testGroupTo() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 1.0f, 3.0f, 2.0f });
        Map<String, List<Float>> result = stream.groupTo(f -> String.valueOf(f), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of(1.0f, 1.0f), result.get("1.0"));
        assertEquals(List.of(2.0f, 2.0f), result.get("2.0"));
        assertEquals(List.of(3.0f), result.get("3.0"));
    }

    @Test
    public void testGroupTo_singleThread() {
        Map<String, List<Float>> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 1.0f }).groupTo(f -> String.valueOf(f),
                java.util.stream.Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get("1.0").size());
    }

    @Test
    @DisplayName("Test with large arrays")
    public void testLargeArrays() {
        float[] largeArray = new float[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i + 1.0f;
        }

        parallelStream = createFloatStream(largeArray);

        float sum = parallelStream.reduce(0.0f, Float::sum);
        assertEquals(500500.0f, sum);

        parallelStream = createFloatStream(largeArray);
        long evenCount = parallelStream.filter(f -> f % 2 == 0).count();
        assertEquals(500, evenCount);
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        float sum = createFloatStream(TEST_ARRAY).reduce(0.0f, Float::sum);
        assertEquals(351.0f, sum, 0.01f); // sum of 1..26 = 351

        OptionalFloat opt = createFloatStream(TEST_ARRAY).reduce(Float::sum);
        assertTrue(opt.isPresent());
        assertEquals(351.0f, opt.get(), 0.01f);
    }

    @Test
    public void testConstructor_withDefaultValues() {
        FloatStream stream = FloatStream
                .of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f, 17.0f, 18.0f, 19.0f, 20.0f)
                .parallel();
        float sum = stream.reduce(0.0f, Float::sum);
        assertEquals(210.0f, sum, 0.01f);
    }

    @Test
    public void testReduceWithIdentity() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatBinaryOperator op = (f1, f2) -> f1 + f2;
        float result = stream.reduce(0.0f, op);
        assertEquals(6.0f, result, 0.0001f);

        FloatStream emptyStream = createFloatStream(new float[] {});
        float emptyResult = emptyStream.reduce(0f, op);
        assertEquals(0f, emptyResult, 0.0001f);
    }

    @Test
    public void testReduceWithoutIdentity() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f });
        OptionalFloat result = stream.reduce((f1, f2) -> f1 + f2);
        assertTrue(result.isPresent());
        assertEquals(15.0f, result.get(), 0.0001f);

        FloatStream emptyStream = createFloatStream(new float[] {});
        OptionalFloat emptyResult = emptyStream.reduce((f1, f2) -> f1 + f2);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        float result = createFloatStream(new float[0]).reduce(0.0f, Float::sum);
        assertEquals(0.0f, result, 0.001f);

        OptionalFloat opt = createFloatStream(new float[0]).reduce(Float::sum);
        assertFalse(opt.isPresent());
    }

    @Test
    public void testReduceWithIdentity_singleThread() {
        float result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).reduce(0.0f, (f1, f2) -> f1 + f2);
        assertEquals(6.0f, result, 0.0001f);
    }

    @Test
    public void testReduceWithoutIdentity_singleThread() {
        OptionalFloat result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).reduce((f1, f2) -> f1 + f2);
        assertTrue(result.isPresent());
        assertEquals(6.0f, result.get(), 0.0001f);
    }

    // Covers delayed-match ordering for iterator-backed terminal operations.
    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals(72.0f, createFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).reduce(0.0f, Float::sum), 0.0001f);

        OptionalFloat reduced = createFloatStream(21.0f, 2.0f, 4.0f).reduce(Float::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27.0f, reduced.get(), 0.0001f);

        OptionalFloat firstMatch = createFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).findFirst(f -> {
            if (f == 21.0f) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return f > 5.0f && ((int) f) % 2 == 1;
        });
        assertTrue(firstMatch.isPresent());
        assertEquals(21.0f, firstMatch.get(), 0.0001f);

        OptionalFloat anyMatch = createFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).findAny(f -> f > 5.0f && ((int) f) % 2 == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21.0f || anyMatch.get() == 7.0f || anyMatch.get() == 11.0f || anyMatch.get() == 13.0f);

        OptionalFloat lastMatch = createFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).findLast(f -> {
            if (f == 13.0f) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return f > 5.0f && ((int) f) % 2 == 1;
        });
        assertTrue(lastMatch.isPresent());
        assertEquals(13.0f, lastMatch.get(), 0.0001f);
    }

    @Test
    public void testCollect() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        List<Float> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1.0f, 2.0f, 3.0f), collectedList);
    }

    @Test
    public void testCollect_singleThread() {
        List<Float> result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(Arrays.asList(1.0f, 2.0f, 3.0f), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).anyMatch(f -> f == 26.0f));
        assertFalse(createFloatStream(TEST_ARRAY).anyMatch(f -> f == 100.0f));
        assertFalse(createFloatStream(new float[] {}).anyMatch(f -> true));
    }

    @Test
    public void testAnyMatch_singleThread() {
        assertTrue(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).anyMatch(f -> f == 2.0f));
        assertFalse(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).anyMatch(f -> f == 99.0f));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).allMatch(f -> f >= 1.0f && f <= 26.0f));
        assertFalse(createFloatStream(TEST_ARRAY).allMatch(f -> f < 26.0f));
        assertTrue(createFloatStream(new float[] {}).allMatch(f -> false));
    }

    @Test
    public void testAllMatch_singleThread() {
        assertTrue(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).allMatch(f -> f > 0.0f));
        assertFalse(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).allMatch(f -> f > 1.0f));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).noneMatch(f -> f > 100.0f));
        assertFalse(createFloatStream(TEST_ARRAY).noneMatch(f -> f == 1.0f));
        assertTrue(createFloatStream(new float[] {}).noneMatch(f -> true));
    }

    @Test
    public void testNoneMatch_singleThread() {
        assertTrue(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).noneMatch(f -> f > 100.0f));
        assertFalse(createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).noneMatch(f -> f == 1.0f));
    }

    @Test
    public void testFindFirst() {
        FloatStream stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat result = stream.findFirst(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.0001f);

        stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat notFound = stream.findFirst(f -> f == 10.0f);
        assertFalse(notFound.isPresent());

        OptionalFloat empty = createFloatStream(new float[] {}).findFirst(f -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindFirst_singleThread() {
        OptionalFloat result = createSingleThreadFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f }).findFirst(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.0001f);

        OptionalFloat notFound = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).findFirst(f -> f == 99.0f);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findFirst with predicate method")
    public void testFindFirstWithPredicate() throws Exception {
        OptionalFloat result = parallelStream.findFirst(f -> f > 5);

        assertTrue(result.isPresent());
        assertEquals(6.0f, result.get());

        parallelStream = createFloatStream(TEST_ARRAY);
        result = parallelStream.findFirst(f -> f > 30);
        assertFalse(result.isPresent());

        parallelStream = createFloatStream(TEST_ARRAY);
        result = parallelStream.findFirst(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get());
    }

    @Test
    public void testFindAny() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        OptionalFloat result = stream.findAny(f -> f == 13.0f);
        assertTrue(result.isPresent());
        assertEquals(13.0f, result.get(), 0.0001f);

        FloatStream stream2 = createFloatStream(TEST_ARRAY);
        OptionalFloat notFound = stream2.findAny(f -> f == 100.0f);
        assertFalse(notFound.isPresent());

        OptionalFloat empty = createFloatStream(new float[] {}).findAny(f -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_singleThread() {
        OptionalFloat result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f }).findAny(f -> f == 2.0f);
        assertTrue(result.isPresent());

        OptionalFloat notFound = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).findAny(f -> f == 99.0f);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindLast() {
        FloatStream stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat result = stream.findLast(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.0001f);

        stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat notFound = stream.findLast(f -> f == 10.0f);
        assertFalse(notFound.isPresent());

        OptionalFloat empty = createFloatStream(new float[] {}).findLast(f -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindLast_singleThread() {
        OptionalFloat result = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 1.0f }).findLast(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.0001f);

        OptionalFloat notFound = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f }).findLast(f -> f == 99.0f);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findLast with predicate method")
    public void testFindLastWithPredicate() throws Exception {
        OptionalFloat result = parallelStream.findLast(f -> f < 5);

        assertTrue(result.isPresent());
        assertEquals(4.0f, result.get());

        parallelStream = createFloatStream(TEST_ARRAY);
        result = parallelStream.findLast(f -> f > 30);
        assertFalse(result.isPresent());

        parallelStream = createFloatStream(TEST_ARRAY);
        result = parallelStream.findLast(f -> f == 10.0f);
        assertTrue(result.isPresent());
        assertEquals(10.0f, result.get());
    }

    @Test
    public void testZipWithTernaryOperator() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f);
        FloatStream streamC = FloatStream.of(100.0f, 101.0f);
        FloatTernaryOperator zipper = (f1, f2, f3) -> f1 + f2 + f3;
        List<Float> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(1.0f + 10.0f + 100.0f, result.get(0), 0.0001f);
        assertEquals(2.0f + 20.0f + 101.0f, result.get(1), 0.0001f);
    }

    @Test
    @DisplayName("Test zipWith three streams with default values")
    public void testZipWithTernaryDefaults() {
        FloatStream stream2 = createFloatStream(new float[] { 10.0f, 20.0f });
        FloatStream stream3 = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f });
        float[] result = parallelStream.zipWith(stream2, stream3, 0.0f, 0.0f, 1.0f, (a, b, c) -> a + b + c).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(6.0f, result[0]);
        assertEquals(24.0f, result[9]);
    }

    @Test
    public void testZipWithTwoStreams() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f, 30.0f);
        float[] result = streamA.zipWith(streamB, (a, b) -> a + b).toArray();
        assertHaveSameElements(new float[] { 11.0f, 22.0f, 33.0f }, result);
    }

    @Test
    public void testZipWithTwoStreamsWithDefaultValues() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatStream streamB = FloatStream.of(10.0f);
        float[] result = streamA.zipWith(streamB, 0.0f, -1.0f, (a, b) -> a + b).toArray();
        assertHaveSameElements(new float[] { 11.0f, 1.0f, 2.0f }, result);
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f);
        FloatStream streamC = FloatStream.of(100.0f, 101.0f, 102.0f);
        float valA = 0.0f;
        float valB = -1.0f;
        float valC = -2.0f;
        FloatTernaryOperator zipper = (f1, f2, f3) -> {
            return f1 + f2 + f3;
        };
        List<Float> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(1.0f + 10.0f + 100.0f, result.get(1), 0.0001f);
        assertEquals(0.0f + 20.0f + 101.0f, result.get(2), 0.0001f);
        assertEquals(0.0f + -1.0f + 102.0f, result.get(0), 0.0001f);
    }

    @Test
    @DisplayName("Test zipWith three streams with ternary operator")
    public void testZipWithTernary() {
        FloatStream stream2 = createFloatStream(new float[] { 10.0f, 20.0f, 30.0f, 40.0f, 50.0f });
        FloatStream stream3 = createFloatStream(new float[] { 100.0f, 100.0f, 100.0f, 100.0f, 100.0f });
        FloatStream zipped = parallelStream.zipWith(stream2, stream3, (a, b, c) -> (a + b) * c / 100);
        float[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new float[] { 11.0f, 22.0f, 33.0f, 44.0f, 55.0f }, result);
    }

    @Test
    public void testZipWith_singleThread() {
        FloatStream streamA = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f, 30.0f);
        List<Float> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11.0f, 22.0f, 33.0f), result);
    }

    @Test
    public void testZipWithTwoDefaultValues_singleThread() {
        FloatStream streamA = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f });
        FloatStream streamB = FloatStream.of(10.0f);
        List<Float> result = streamA.zipWith(streamB, 0.0f, -1.0f, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11.0f, 1.0f), result);
    }

    @Test
    public void testZipWithThreeStreams_singleThread() {
        FloatStream streamA = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f);
        FloatStream streamC = FloatStream.of(100.0f, 200.0f);
        List<Float> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertHaveSameElements(Arrays.asList(111.0f, 222.0f), result);
    }

    @Test
    public void testZipWithThreeDefaultValues_singleThread() {
        FloatStream streamA = createSingleThreadFloatStream(new float[] { 1.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f);
        FloatStream streamC = FloatStream.of(100.0f, 200.0f, 300.0f);
        List<Float> result = streamA.zipWith(streamB, streamC, 0.0f, 0.0f, 0.0f, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [111.0, 220.0, 300.0]
        assertEquals(3, result.size());
        assertEquals(111.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testIsParallel() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
    }

    @Test
    public void testSequential() {
        FloatStream parallelStream = createFloatStream(TEST_ARRAY);
        FloatStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Float> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        for (int i = 0; i < TEST_ARRAY.length; i++) {
            assertEquals(TEST_ARRAY[i], result.get(i), 0.0001f);
        }
        parallelStream.close();
        sequentialStream.close();
    }

    @Test
    public void testSequential_singleThread() {
        FloatStream stream = createSingleThreadFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatStream seq = stream.sequential();
        assertFalse(seq.isParallel());
        List<Float> result = seq.toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelIteratorFloatStream) createFloatStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorFloatStream) createFloatStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelIteratorFloatStream) createFloatStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        FloatStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final FloatStream source = FloatStream.of(com.landawn.abacus.util.FloatIterator.of(new float[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorFloatStream g103Parallel(final float... values) {
        return new ParallelIteratorFloatStream(com.landawn.abacus.util.FloatIterator.of(values), false, 4, null, null, false, null);
    }

    private static float[] g103Values(final int size) {
        final float[] values = new float[size];

        for (int i = 0; i < size; i++) {
            values[i] = i + 0.5f;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final float[] values = g103Values(3000);
        final float threshold = values[1000];
        int firstMod7 = -1;

        for (int i = values.length - 1; i >= 0; i--) {
            if (((int) values[i]) % 7 == 5) {
                firstMod7 = i;
            }
        }

        for (int round = 0; round < 20; round++) {
            assertEquals(values[1000], g103Parallel(values).findFirst(v -> v >= threshold).get());
            assertEquals(values[firstMod7], g103Parallel(values).findFirst(v -> ((int) v) % 7 == 5).get());
            assertEquals(values[0], g103Parallel(values).findFirst(v -> true).get());
        }

        assertFalse(g103Parallel(values).findFirst(v -> false).isPresent());
        assertFalse(g103Parallel().findFirst(v -> true).isPresent());
        assertEquals(values[7], g103Parallel(values[7]).findFirst(v -> true).get());
        assertFalse(g103Parallel(values[7]).findFirst(v -> false).isPresent());
    }

    // G103-01: findLast must keep the highest-index match and test every element exactly once
    @Test
    public void testFindLast_highestIndexMatchAmongRacingWorkers() {
        final float[] values = g103Values(3000);
        final float threshold = values[1000];
        final float upper = values[10];
        int lastMod7 = -1;

        for (int i = 0; i < values.length; i++) {
            if (((int) values[i]) % 7 == 5) {
                lastMod7 = i;
            }
        }

        for (int round = 0; round < 20; round++) {
            final AtomicInteger calls = new AtomicInteger();
            assertEquals(values[2999], g103Parallel(values).findLast(v -> {
                calls.incrementAndGet();
                return v >= threshold;
            }).get());
            assertEquals(values.length, calls.get());
            assertEquals(values[9], g103Parallel(values).findLast(v -> v < upper).get());
            assertEquals(values[lastMod7], g103Parallel(values).findLast(v -> ((int) v) % 7 == 5).get());
        }

        assertFalse(g103Parallel(values).findLast(v -> false).isPresent());
        assertFalse(g103Parallel().findLast(v -> true).isPresent());
        assertEquals(values[7], g103Parallel(values[7]).findLast(v -> true).get());
    }

    // G103-01: a predicate failure is still rethrown from the parallel findFirst/findLast
    @Test
    public void testFindFirstFindLast_predicateFailurePropagates() {
        final float[] values = g103Values(3000);
        final float failAt = values[1500];

        final IllegalStateException first = assertThrows(IllegalStateException.class, () -> g103Parallel(values).findFirst(v -> {
            if (v == failAt) {
                throw new IllegalStateException("G103 findFirst");
            }

            return false;
        }));
        assertEquals("G103 findFirst", first.getMessage());

        final IllegalStateException last = assertThrows(IllegalStateException.class, () -> g103Parallel(values).findLast(v -> {
            if (v == failAt) {
                throw new IllegalStateException("G103 findLast");
            }

            return false;
        }));
        assertEquals("G103 findLast", last.getMessage());
    }

    // G103-01: signed zero and NaN elements come back unchanged from findFirst/findLast
    @Test
    public void testFindFirstFindLast_signedZeroAndNaNElements() {
        final float[] values = { 1, -0.0f, Float.NaN, 0.0f, Float.NaN, 2 };

        for (int round = 0; round < 20; round++) {
            assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(g103Parallel(values).findFirst(v -> v == 0).get()));
            assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(g103Parallel(values).findLast(v -> v == 0).get()));
            assertTrue(Float.isNaN(g103Parallel(values).findFirst(v -> Float.isNaN(v)).get()));
            assertTrue(Float.isNaN(g103Parallel(values).findLast(v -> Float.isNaN(v)).get()));
        }
    }

    // ---- perf review 2026-09-26 G103 end ----
    // ---- deep review 2026-11-02 G120 begin ----
    // G120-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final float[] source = new float[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (i % 26 + 3) * 1.5f;
        }

        final com.landawn.abacus.util.function.FloatFunction<float[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new float[0];
                case 2:
                    return new float[] { v };
                default:
                    return new float[] { v, (v + 100), -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final float[] expected = FloatStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 37 : 29, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final float[] actual = new ParallelIteratorFloatStream(com.landawn.abacus.util.FloatIterator.of(source, from, to), false, threads, strategy,
                            null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final float[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorFloatStream(com.landawn.abacus.util.FloatIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new float[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new float[] { 7, 7, 7, 7 },
                new ParallelIteratorFloatStream(com.landawn.abacus.util.FloatIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new float[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorFloatStream(com.landawn.abacus.util.FloatIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new float[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static FloatStream par(final float... a) {
        return new ParallelIteratorFloatStream(FloatIterator.of(a), false, 4, null, null, false, null);
    }

    @Test
    public void testTakeWhileConsumesWholeSource() {
        assertArrayEquals(new float[] { 1f, 2f, 3f }, par(1f, 2f, 3f).takeWhile(x -> true).sorted().toArray());
    }

    @Test
    public void testTakeWhileStopsAtFirstFailure() {
        // parallel takeWhile may still emit matching elements after the first failure (documented), so the
        // trailing 1f can appear; the failing 5f never does
        final float[] r = par(1f, 2f, 5f, 1f).takeWhile(x -> x < 3).sorted().toArray();
        assertTrue(Arrays.equals(new float[] { 1f, 2f }, r) || Arrays.equals(new float[] { 1f, 1f, 2f }, r), Arrays.toString(r));
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final float[] source = new float[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1.0f;
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final FloatStream stream = new ParallelIteratorFloatStream(FloatIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final float[] arr = new float[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final FloatIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextFloat();
            stream.close();

            while (iter.hasNext()) {
                iter.nextFloat();
            }

            assertTrue(closed.get());
        }
    }

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.FloatFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 3.0f) {
                throw new IOException("key io failure");
            }
            return "k" + (int) v;
        };
        final IOException keyEx = assertThrows(IOException.class, () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnKeyEx.set(true))
                .toMap(failingKeyMapper, v -> v, Float::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.FloatFunction<Float, IOException> failingValueMapper = v -> {
            if (v == 2.0f) {
                throw new IOException("value io failure");
            }
            return v;
        };
        final IOException valueEx = assertThrows(IOException.class, () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnValueEx.set(true))
                .toMap(v -> "k" + (int) v, failingValueMapper, Float::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + (int) v, v -> v, Float::sum, () -> (HashMap<String, Float>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPathsAndNullableContainer() {
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Float, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Float> accumulator() {
                return (a, b) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (a, b) -> a;
            }

            @Override
            public Function<Object, Object> finisher() {
                return Function.identity();
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };

        final IllegalStateException accessorEx = assertThrows(IllegalStateException.class,
                () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnAccessor.set(true))
                        .groupTo(v -> "k" + (int) v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + (int) v, Collectors.toList(), () -> (HashMap<String, List<Float>>) null));
        assertTrue(closedOnNullMap.get());

        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Float>> nullKeyGroups = createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 2.0f ? null : "k" + (int) v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList(2.0f), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.FloatFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 3.0f) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + (int) v;
        };
        final IOException checkedEx = assertThrows(IOException.class, () -> createFloatStream(1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> closedOnCheckedEx.set(true))
                .groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());

        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accumulatedCount = new AtomicInteger();
        final Collector<Float, Object, String> nullableContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (acc, val) -> accumulatedCount.incrementAndGet(), (left, right) -> null, acc -> "count=" + accumulatedCount.get());

        final float[] many = new float[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = i + 1.0f;
        }
        final Map<String, String> grouped = createFloatStream(many).groupTo(v -> "all", nullableContainerCollector, HashMap::new);
        assertEquals("count=40", grouped.get("all"));
        // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
        assertEquals(many.length, supplierCalls.get(), "Supplier is invoked again for every element while it returns null");
    }

    @Test
    public void testZipWithPropagatesCancelUncompletedThreads() throws InterruptedException {
        assertZipWithCancelsBlockedWorker(0);
        assertZipWithCancelsBlockedWorker(1);
        assertZipWithCancelsBlockedWorker(2);
        assertZipWithCancelsBlockedWorker(3);
    }

    private static void assertZipWithCancelsBlockedWorker(final int overload) throws InterruptedException {
        final CountDownLatch workerBlocked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch workerInterrupted = new CountDownLatch(1);

        final FloatStream a = new ParallelIteratorFloatStream(FloatIterator.of(1.0f, 2.0f), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final FloatStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(FloatStream.of(10.0f, 20.0f), (x, y) -> blockOnSecondFloat(x, x + y, workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(FloatStream.of(10.0f, 20.0f), FloatStream.of(100.0f, 200.0f),
                    (x, y, z) -> blockOnSecondFloat(x, x + y + z, workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(FloatStream.of(10.0f), 0.0f, 99.0f, (x, y) -> blockOnSecondFloat(x, x + y, workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(FloatStream.of(10.0f), FloatStream.of(100.0f), 0.0f, 99.0f, 999.0f,
                    (x, y, z) -> blockOnSecondFloat(x, x + y + z, workerBlocked, release, workerInterrupted));
        }

        try {
            final FloatIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextFloat();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static float blockOnSecondFloat(final float x, final float result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == 2.0f) {
            workerBlocked.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                workerInterrupted.countDown();
                Thread.currentThread().interrupt();
            }
        }
        return result;
    }

    // mode 0: mapped.iteratorEx() throws; mode 1: the mapped iterator's hasNext() throws; mode 2: its nextXxx() throws.
    // In every case the worker must close the mapped stream at once instead of leaving it to the outer close().
    @Test
    public void testFlatMapAndFlatMapToIntObjCloseMappedStreamOnFailure() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMap boom mode=" + mode);
                final FloatStream outer = new ParallelIteratorFloatStream(FloatIterator.of(1f, 2f), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMap(v -> {
                            if (v != 1f) {
                                return FloatStream.empty();
                            }

                            final FloatStream child;
                            if (mode == 0) {
                                child = new IteratorFloatStream(FloatIterator.of(10f)) {
                                    @Override
                                    FloatIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = FloatStream.of(new FloatIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public float nextFloat() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final FloatIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextFloat();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorFloatStream(FloatIterator.of(1f, 2f), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToInt(v -> {
                            if (v != 1f) {
                                return IntStream.empty();
                            }

                            final IntStream child;
                            if (mode == 0) {
                                child = new IteratorIntStream(IntIterator.of(10)) {
                                    @Override
                                    IntIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = IntStream.of(new IntIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public int nextInt() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMapToInt mode=" + mode, primary, innerClosed, () -> {
                    final IntIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextInt();
                    }
                }, outer::close);
            }

            if (mode != 0) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorFloatStream(FloatIterator.of(1f, 2f), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToObj(v -> {
                            if (v != 1f) {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    if (mode == 1) {
                                        throw primary;
                                    }
                                    return true;
                                }

                                @Override
                                public String next() {
                                    throw primary;
                                }
                            }).onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMapToObj mode=" + mode, primary, innerClosed, () -> {
                    final Iterator<String> it = outer.iterator();
                    while (it.hasNext()) {
                        it.next();
                    }
                }, outer::close);
            }
        }
    }

    private static void assertMappedStreamClosedOnFailure(final String label, final RuntimeException primary, final AtomicBoolean innerClosed,
            final Runnable drain, final Runnable closeOuter) {
        try {
            final RuntimeException thrown = assertThrows(RuntimeException.class, drain::run);
            assertTrue(primary == thrown, label);
            // Checked before the outer stream is closed: the failing worker itself must have closed the mapped stream.
            assertTrue(innerClosed.get(), "Mapped stream must be closed immediately on failure: " + label);
        } finally {
            closeOuter.run();
        }
    }

    // closeResource() runs while both workers are still inside mapper.apply(...): the streams they then return can no longer
    // be adopted, so each worker must close its own one and stop - it must not go back to the source for another element.
    @Test
    public void testFlatMapRejectedAdoptClosesMappedStreamAndStopsPullingSource() throws InterruptedException {
        final AtomicInteger pulled = new AtomicInteger();
        final FloatIterator source = new FloatIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 1000;
            }

            @Override
            public float nextFloat() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch mappersBlocked = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch lateClosed = new CountDownLatch(2);
        final AtomicInteger lateOpened = new AtomicInteger();

        final FloatStream outer = new ParallelIteratorFloatStream(source, false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
            if (v == 1f) {
                return FloatStream.of(100f);
            }

            mappersBlocked.countDown();

            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            lateOpened.incrementAndGet();
            return FloatStream.of(v).onClose(lateClosed::countDown);
        });

        try {
            final FloatIterator iter = outer.iterator();
            assertTrue(iter.hasNext());
            assertEquals(100f, iter.nextFloat());
            assertTrue(mappersBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for both workers to block inside the mapper");
            assertEquals(3, pulled.get());

            outer.close();
            release.countDown();

            assertTrue(lateClosed.await(5, TimeUnit.SECONDS), "A mapped stream returned after close must be closed by the worker that created it");
            Thread.sleep(100); // only gives a wrongly continuing worker time to show itself; correct code never pulls again
            assertEquals(2, lateOpened.get());
            assertEquals(3, pulled.get(), "Workers must not pull further source elements after a rejected adoption");
        } finally {
            release.countDown();
            outer.close();
        }
    }

    /**
     * Closing the parallel stream also closes its cached {@code sequential()} view: a handler registered on that view runs
     * when a terminal operation closes the parallel stream, and the view rejects further use after an explicit
     * {@code close()} of the parallel stream.
     */
    @Test
    public void testCloseAlsoClosesCachedSequentialView() {
        final AtomicBoolean parallelHandler = new AtomicBoolean(false);
        final AtomicBoolean sequentialHandler = new AtomicBoolean(false);
        final FloatStream par = FloatStream.of(FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f)).parallel(2).onClose(() -> parallelHandler.set(true));
        final FloatStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final FloatStream par2 = FloatStream.of(FloatIterator.of(1.0f, 2.0f, 3.0f)).parallel(2);
        final FloatStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final AtomicBoolean closed = new AtomicBoolean();
        final java.util.List<String> res = FloatStream.of(FloatIterator.of(1f, 2f, 3f, 4f))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(v -> v == 2f ? null : (v == 3f ? new String[0] : new String[] { "a" + (int) v, "b" + (int) v }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("a1", "a4", "b1", "b4"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> FloatStream.generate(seq::incrementAndGet).limit(1_000_000).parallel(3).flatMapArrayToObj(v -> {
            if (failed.get()) {
                callsAfterFailure.incrementAndGet();
            } else if (seq.get() >= 10 && failed.compareAndSet(false, true)) {
                throw new IllegalStateException("boom");
            }
            return new String[0];
        }).toList());
        org.junit.jupiter.api.Assertions.assertTrue(failed.get());
        org.junit.jupiter.api.Assertions.assertTrue(callsAfterFailure.get() < 1000, "mapper calls after the failure: " + callsAfterFailure.get());
    }
}
