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
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.DoubleBinaryOperator;
import com.landawn.abacus.util.function.DoubleConsumer;
import com.landawn.abacus.util.function.DoubleFunction;
import com.landawn.abacus.util.function.DoublePredicate;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.DoubleToLongFunction;
import com.landawn.abacus.util.function.DoubleUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorDoubleStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final double[] TEST_ARRAY = { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 16.0, 17.0, 18.0, 19.0, 20.0,
            21.0, 22.0, 23.0, 24.0, 25.0, 26.0 };
    private static final double[] DEFAULT_ARRAY = { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0 };

    private DoubleStream parallelStream;

    protected DoubleStream createDoubleStream(double... elements) {
        return DoubleStream.of(elements)
                .map(e -> (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final DoubleStream testStream = createDoubleStream(1, 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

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
        parallelStream = createDoubleStream(DEFAULT_ARRAY);
    }

    // Single-thread parallel (sequential fallback) tests to cover the canBeSequential branches.
    protected DoubleStream createSingleThreadDoubleStream(double... elements) {
        return DoubleStream.of(elements).map(e -> (e + 0)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
    }

    @Test
    public void testFilter() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        List<Double> result = stream.filter(d -> d > 20.0).toList();
        assertEquals(6, result.size());
        for (Double d : result) {
            assertTrue(d > 20.0);
        }

        DoubleStream emptyStream = createDoubleStream(new double[] {});
        List<Double> emptyResult = emptyStream.filter(d -> true).toList();
        assertEquals(0, emptyResult.size());
    }

    @Test
    @DisplayName("Test edge cases")
    public void testEdgeCases() {
        parallelStream = createDoubleStream(new double[0]);
        assertEquals(0, parallelStream.count());

        parallelStream = createDoubleStream(new double[] { 42.5 });
        assertEquals(42.5, parallelStream.first().getAsDouble());

        parallelStream = createDoubleStream(new double[] { -5.0, -3.0, -1.0, 0.0, 1.0, 3.0, 5.0 });
        long positiveCount = parallelStream.filter(d -> d > 0).count();
        assertEquals(3, positiveCount);

        parallelStream = createDoubleStream(new double[] { Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.0 });
        long finiteCount = parallelStream.filter(Double::isFinite).count();
        assertEquals(1, finiteCount);
    }

    @Test
    public void testFilter_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(TEST_ARRAY).filter(d -> d > 20.0).toList();
        assertEquals(6, result.size());
        for (Double d : result) {
            assertTrue(d > 20.0);
        }
    }

    @Test
    @DisplayName("Test exception handling in parallel operations")
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            parallelStream.filter(d -> {
                if (d == 5.0) {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        parallelStream = createDoubleStream(TEST_ARRAY);
        assertThrows(RuntimeException.class, () -> {
            parallelStream.map(d -> {
                if (d == 7.0) {
                    throw new RuntimeException("Test exception in map");
                }
                return d;
            }).toArray();
        });
    }

    @Test
    @DisplayName("Test parallel stream state after operations")
    public void testStreamStateAfterOperations() {
        parallelStream.count();

        assertThrows(IllegalStateException.class, () -> {
            parallelStream.filter(d -> d > 5).count();
        });
    }

    @Test
    public void testTakeWhile() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        DoublePredicate predicate = d -> d < 4.0;
        List<Double> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
        assertFalse(result.contains(4.0));
    }

    @Test
    public void testTakeWhile_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }).takeWhile(d -> d < 4.0).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
    }

    @Test
    public void testDropWhile() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 });
        List<Double> result = stream.dropWhile(d -> d < 4.0).toList();
        assertHaveSameElements(Arrays.asList(4.0, 5.0), result);

        DoubleStream stream2 = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        List<Double> result2 = stream2.dropWhile(d -> true).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testDropWhile_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }).dropWhile(d -> d < 4.0).toList();
        assertHaveSameElements(Arrays.asList(4.0, 5.0), result);
    }

    @Test
    public void testMap() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        DoubleUnaryOperator mapper = d -> d + 1.0;
        List<Double> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(2.0));
        assertFalse(result.contains(1.0));
    }

    @Test
    public void testMap_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).map(d -> d * 2.0).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(4.0));
        assertTrue(result.contains(6.0));
    }

    @Test
    public void testMapToInt() {
        DoubleStream stream = createDoubleStream(new double[] { 1.5, 2.5, 3.5 });
        List<Integer> result = stream.mapToInt(d -> (int) d).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testMapToInt_singleThread() {
        List<Integer> result = createSingleThreadDoubleStream(new double[] { 1.5, 2.5, 3.5 }).mapToInt(d -> (int) d).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testMapToLong() {
        DoubleStream stream = createDoubleStream(new double[] { 10.1, 20.9, 30.0 });
        DoubleToLongFunction mapper = d -> (long) d;
        List<Long> result = stream.mapToLong(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10L));
        assertTrue(result.contains(20L));
        assertTrue(result.contains(30L));
    }

    @Test
    public void testMapToLong_singleThread() {
        List<Long> result = createSingleThreadDoubleStream(new double[] { 10.1, 20.9, 30.0 }).mapToLong(d -> (long) d).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10L));
        assertTrue(result.contains(20L));
        assertTrue(result.contains(30L));
    }

    @Test
    public void testMapToFloat() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        List<Float> result = stream.mapToFloat(d -> (float) d).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(3.0f));
    }

    @Test
    public void testMapToFloat_singleThread() {
        List<Float> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).mapToFloat(d -> (float) d).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(3.0f));
    }

    @Test
    public void testMapToObj() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        DoubleFunction<String> mapper = d -> "Double_" + d;
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("Double_1.0"));
        assertTrue(result.contains("Double_26.0"));
    }

    @Test
    public void testMapToObj_singleThread() {
        List<String> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).mapToObj(d -> "val_" + d).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("val_1.0"));
        assertTrue(result.contains("val_2.0"));
    }

    @Test
    public void testFlatMapDoubleArray() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleFunction<double[]> mapper = d -> new double[] { d, d + 0.5 };
        List<Double> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMap_largeArray() {
        List<Double> result = createDoubleStream(TEST_ARRAY).flatMap(d -> DoubleStream.of(d, d * 2)).sorted().boxed().toList();
        assertEquals(52, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(52.0));
    }

    @Test
    @DisplayName("Test flatMap method")
    public void testFlatMap() {
        DoubleStream flattened = parallelStream.flatMap(d -> DoubleStream.of(d, d + 10));
        double[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        flattened = parallelStream.flatMap(d -> d % 2 == 0 ? DoubleStream.of(d) : DoubleStream.empty());
        assertArrayEquals(new double[] { 2.0 }, flattened.toArray());
    }

    @Test
    public void testFlatMap_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMap(d -> DoubleStream.of(d, d + 10.0)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(11.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(12.0));
    }

    @Test
    public void testFlatmap_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMapArray(d -> new double[] { d, d + 0.5 }).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
    }

    @Test
    public void testFlatmapCollection() {
        List<Double> r = createDoubleStream(new double[] { 1.0, 2.0 }).flatmap(d -> Arrays.asList(d, d * 10)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1.0, 10.0, 2.0, 20.0), r);

        // empty stream
        assertEquals(0, createDoubleStream(new double[] {}).flatmap(d -> Arrays.asList((Double) d)).count());

        // empty / null collection
        assertEquals(0, createDoubleStream(new double[] { 1.0 }).flatmap(d -> java.util.Collections.<Double> emptyList()).count());
        assertEquals(0, createDoubleStream(new double[] { 1.0 }).flatmap(d -> (java.util.Collection<Double>) null).count());

        // null elements -> 0d
        double[] withNulls = createDoubleStream(new double[] { 1.0 }).flatmap(d -> Arrays.asList((Double) null, 7.5)).toArray();
        assertHaveSameElements(new double[] { 0.0, 7.5 }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        List<Double> r = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatmap(d -> Arrays.asList(d, d + 10.0)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1.0, 11.0, 2.0, 12.0), r);

        double[] withNulls = createSingleThreadDoubleStream(new double[] { 1.0 }).flatmap(d -> Arrays.asList((Double) null, d)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0.0, withNulls[0], 0.0001);
        assertEquals(1.0, withNulls[1], 0.0001);
    }

    @Test
    public void testFlatMapToInt() {
        DoubleStream stream = createDoubleStream(new double[] { 1.5, 2.5 });
        List<Integer> result = stream.flatMapToInt(d -> IntStream.of((int) d, (int) (d * 2))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(3));
        assertTrue(result.contains(2));
        assertTrue(result.contains(5));
    }

    @Test
    public void testFlatMapToInt_singleThread() {
        List<Integer> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMapToInt(d -> IntStream.of((int) d, (int) (d * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(10));
    }

    @Test
    public void testFlatMapToLong() {
        DoubleStream stream = createDoubleStream(new double[] { 1.5, 2.8 });
        DoubleFunction<LongStream> mapper = d -> LongStream.of((long) d, (long) (d * 2));
        List<Long> result = stream.flatMapToLong(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(3L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(5L));
    }

    @Test
    public void testFlatMapToLong_singleThread() {
        List<Long> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMapToLong(d -> LongStream.of((long) d, (long) (d * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(10L));
    }

    @Test
    public void testFlatMapToFloat() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        List<Float> result = stream.flatMapToFloat(d -> FloatStream.of((float) d, (float) (d + 0.5))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    public void testFlatMapToFloat_singleThread() {
        List<Float> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMapToFloat(d -> FloatStream.of((float) d, (float) (d + 0.5)))
                .toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testFlatMapToObjStream() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleFunction<Stream<String>> mapper = d -> Stream.of("A" + d, "B" + d);
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B1.0"));
        assertTrue(result.contains("A2.0"));
        assertTrue(result.contains("B2.0"));
    }

    @Test
    public void testFlatmapToObj() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        List<String> result = stream.flatmapToObj(d -> Arrays.asList("X" + d, "Y" + d)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1.0", "Y1.0", "X2.0", "Y2.0")));
    }

    @Test
    @DisplayName("Test flatMapToObj method")
    public void testFlatMapToObj() {
        Stream<String> flattened = parallelStream.flatMapToObj(d -> Stream.of("A" + d, "B" + d));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B10.0"));
    }

    @Test
    public void testFlatMapToObj_largeArray() {
        List<String> result = createDoubleStream(TEST_ARRAY).flatMapToObj(d -> Stream.of(new String[] { "v" + d })).toList();
        assertEquals(26, result.size());
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createDoubleStream(TEST_ARRAY).flatmapToObj(d -> Arrays.asList("a" + d, "b" + d)).toList();
        assertEquals(52, result.size());
    }

    @Test
    public void testFlatMapToObj_singleThread() {
        List<String> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatMapToObj(d -> Stream.of("A" + d, "B" + d)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B2.0"));
    }

    @Test
    public void testFlatmapToObj_singleThread() {
        List<String> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).flatmapToObj(d -> Arrays.asList("X" + d, "Y" + d)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1.0", "Y1.0", "X2.0", "Y2.0")));
    }

    @Test
    public void testOnEach() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        List<Double> consumed = new ArrayList<>();
        DoubleConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(d -> {
        });
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testOnEach_singleThread() {
        List<Double> consumed = new ArrayList<>();
        createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).onEach(d -> {
            synchronized (consumed) {
                consumed.add(d);
            }
        }).forEach(d -> {
        });
        assertEquals(3, consumed.size());
    }

    @Test
    public void testForEach_singleThread() {
        List<Double> collected = new ArrayList<>();
        createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).forEach(d -> collected.add(d));
        assertHaveSameElements(Arrays.asList(1.0, 2.0, 3.0), collected);
    }

    @Test
    public void testForEachWithException() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(d -> {
                if (count.incrementAndGet() > 5) {
                    throw new RuntimeException("Test Exception");
                }
            });
        });
    }

    @Test
    public void testToMap() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0, 1.0 });
        Map<String, Double> result = stream.toMap(d -> "Key_" + d, d -> d, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(2.0, result.get("Key_1.0"), 0.0001);
        assertEquals(2.0, result.get("Key_2.0"), 0.0001);
        assertEquals(3.0, result.get("Key_3.0"), 0.0001);
    }

    @Test
    public void testToMap_singleThread() {
        Map<String, Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).toMap(d -> "Key_" + d, d -> d, (v1, v2) -> v1 + v2,
                java.util.HashMap::new);
        assertEquals(3, result.size());
        assertEquals(1.0, result.get("Key_1.0"), 0.0001);
    }

    @Test
    public void testGroupTo() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 1.0, 3.0, 2.0 });
        Map<String, List<Double>> result = stream.groupTo(d -> String.valueOf(d), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of(1.0, 1.0), result.get("1.0"));
        assertEquals(List.of(2.0, 2.0), result.get("2.0"));
        assertEquals(List.of(3.0), result.get("3.0"));
    }

    @Test
    public void testGroupTo_singleThread() {
        Map<String, List<Double>> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 1.0 }).groupTo(d -> String.valueOf(d),
                java.util.stream.Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get("1.0").size());
    }

    @Test
    @DisplayName("Test with large arrays")
    public void testLargeArrays() {
        double[] largeArray = new double[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i + 1.0;
        }

        parallelStream = createDoubleStream(largeArray);

        double sum = parallelStream.reduce(0.0, Double::sum);
        assertEquals(500500.0, sum);

        parallelStream = createDoubleStream(largeArray);
        long evenCount = parallelStream.filter(d -> d % 2 == 0).count();
        assertEquals(500, evenCount);
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        double sum = createDoubleStream(TEST_ARRAY).reduce(0.0, Double::sum);
        assertEquals(351.0, sum, 0.01);

        OptionalDouble opt = createDoubleStream(TEST_ARRAY).reduce(Double::sum);
        assertTrue(opt.isPresent());
        assertEquals(351.0, opt.get(), 0.01);
    }

    @Test
    public void testConstructor_withDefaultValues() {
        DoubleStream stream = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 16.0, 17.0, 18.0, 19.0, 20.0)
                .parallel();
        double sum = stream.reduce(0.0, Double::sum);
        assertEquals(210.0, sum, 0.01);
    }

    @Test
    public void testReduceWithIdentity() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleBinaryOperator op = (d1, d2) -> d1 + d2;
        double result = stream.reduce(0.0, op);
        assertEquals(6.0, result, 0.0001);

        DoubleStream emptyStream = createDoubleStream(new double[] {});
        double emptyResult = emptyStream.reduce(0, op);
        assertEquals(0, emptyResult, 0.0001);
    }

    @Test
    public void testReduceWithoutIdentity() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 });
        OptionalDouble result = stream.reduce((d1, d2) -> d1 + d2);
        assertTrue(result.isPresent());
        assertEquals(15.0, result.getAsDouble(), 0.0001);

        DoubleStream emptyStream = createDoubleStream(new double[] {});
        OptionalDouble emptyResult = emptyStream.reduce((d1, d2) -> d1 + d2);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        double result = createDoubleStream(new double[0]).reduce(0.0, Double::sum);
        assertEquals(0.0, result, 0.001);

        OptionalDouble opt = createDoubleStream(new double[0]).reduce(Double::sum);
        assertFalse(opt.isPresent());
    }

    @Test
    public void testReduceWithIdentity_singleThread() {
        double result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).reduce(0.0, (d1, d2) -> d1 + d2);
        assertEquals(6.0, result, 0.0001);
    }

    @Test
    public void testReduceWithoutIdentity_singleThread() {
        OptionalDouble result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).reduce((d1, d2) -> d1 + d2);
        assertTrue(result.isPresent());
        assertEquals(6.0, result.getAsDouble(), 0.0001);
    }

    // Covers delayed-match ordering for iterator-backed terminal operations.
    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals(72.0, createDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).reduce(0.0, Double::sum));

        OptionalDouble reduced = createDoubleStream(21.0, 2.0, 4.0).reduce(Double::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27.0, reduced.get(), 0.0001);

        OptionalDouble firstMatch = createDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).findFirst(d -> {
            if (d == 21.0) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return d > 5.0 && ((int) d) % 2 == 1;
        });
        assertTrue(firstMatch.isPresent());
        assertEquals(21.0, firstMatch.get(), 0.0001);

        OptionalDouble anyMatch = createDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).findAny(d -> d > 5.0 && ((int) d) % 2 == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21.0 || anyMatch.get() == 7.0 || anyMatch.get() == 11.0 || anyMatch.get() == 13.0);

        OptionalDouble lastMatch = createDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).findLast(d -> {
            if (d == 13.0) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return d > 5.0 && ((int) d) % 2 == 1;
        });
        assertTrue(lastMatch.isPresent());
        assertEquals(13.0, lastMatch.get(), 0.0001);
    }

    @Test
    public void testCollect() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        List<Double> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1.0, 2.0, 3.0), collectedList);
    }

    @Test
    public void testCollect_singleThread() {
        List<Double> result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(Arrays.asList(1.0, 2.0, 3.0), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).anyMatch(d -> d == 26.0));
        assertFalse(createDoubleStream(TEST_ARRAY).anyMatch(d -> d == 100.0));
        assertFalse(createDoubleStream(new double[] {}).anyMatch(d -> true));
    }

    @Test
    public void testAnyMatch_singleThread() {
        assertTrue(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).anyMatch(d -> d == 2.0));
        assertFalse(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).anyMatch(d -> d == 99.0));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).allMatch(d -> d >= 1.0 && d <= 26.0));
        assertFalse(createDoubleStream(TEST_ARRAY).allMatch(d -> d < 26.0));
        assertTrue(createDoubleStream(new double[] {}).allMatch(d -> false));
    }

    @Test
    public void testAllMatch_singleThread() {
        assertTrue(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).allMatch(d -> d > 0.0));
        assertFalse(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).allMatch(d -> d > 1.0));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).noneMatch(d -> d > 100.0));
        assertFalse(createDoubleStream(TEST_ARRAY).noneMatch(d -> d == 1.0));
        assertTrue(createDoubleStream(new double[] {}).noneMatch(d -> true));
    }

    @Test
    public void testNoneMatch_singleThread() {
        assertTrue(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).noneMatch(d -> d > 100.0));
        assertFalse(createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).noneMatch(d -> d == 1.0));
    }

    @Test
    public void testFindFirst() {
        DoubleStream stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble result = stream.findFirst(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.get(), 0.0001);

        stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble notFound = stream.findFirst(d -> d == 10.0);
        assertFalse(notFound.isPresent());

        OptionalDouble empty = createDoubleStream(new double[] {}).findFirst(d -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindFirst_singleThread() {
        OptionalDouble result = createSingleThreadDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0 }).findFirst(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.getAsDouble(), 0.0001);

        OptionalDouble notFound = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).findFirst(d -> d == 99.0);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findFirst with predicate method")
    public void testFindFirstWithPredicate() throws Exception {
        OptionalDouble result = parallelStream.findFirst(d -> d > 5);

        assertTrue(result.isPresent());
        assertEquals(6.0, result.getAsDouble());

        parallelStream = createDoubleStream(TEST_ARRAY);
        result = parallelStream.findFirst(d -> d > 30);
        assertFalse(result.isPresent());

        parallelStream = createDoubleStream(TEST_ARRAY);
        result = parallelStream.findFirst(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.getAsDouble());
    }

    @Test
    public void testFindAny_singleThread() {
        OptionalDouble result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 }).findAny(d -> d == 2.0);
        assertTrue(result.isPresent());

        OptionalDouble notFound = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).findAny(d -> d == 99.0);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findAny with predicate method")
    public void testFindAnyWithPredicate() throws Exception {
        OptionalDouble result = parallelStream.findAny(d -> d > 5);

        assertTrue(result.isPresent());
        assertTrue(result.getAsDouble() > 5);

        parallelStream = createDoubleStream(TEST_ARRAY);
        result = parallelStream.findAny(d -> d > 30);
        assertFalse(result.isPresent());

        parallelStream = createDoubleStream(new double[] { 5.0 });
        result = parallelStream.findAny(d -> d == 5.0);
        assertTrue(result.isPresent());
        assertEquals(5.0, result.getAsDouble());
    }

    @Test
    public void testFindLast() {
        DoubleStream stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble result = stream.findLast(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.get(), 0.0001);

        stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble notFound = stream.findLast(d -> d == 10.0);
        assertFalse(notFound.isPresent());

        OptionalDouble empty = createDoubleStream(new double[] {}).findLast(d -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindLast_singleThread() {
        OptionalDouble result = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 1.0 }).findLast(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.getAsDouble(), 0.0001);

        OptionalDouble notFound = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 }).findLast(d -> d == 99.0);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findLast with predicate method")
    public void testFindLastWithPredicate() throws Exception {
        OptionalDouble result = parallelStream.findLast(d -> d < 5);

        assertTrue(result.isPresent());
        assertEquals(4.0, result.getAsDouble());

        parallelStream = createDoubleStream(TEST_ARRAY);
        result = parallelStream.findLast(d -> d > 30);
        assertFalse(result.isPresent());

        parallelStream = createDoubleStream(TEST_ARRAY);
        result = parallelStream.findLast(d -> d == 10.0);
        assertTrue(result.isPresent());
        assertEquals(10.0, result.getAsDouble());
    }

    @Test
    public void testZipWithTernaryOperator() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0);
        DoubleStream streamC = DoubleStream.of(100.0, 101.0);
        DoubleTernaryOperator zipper = (d1, d2, d3) -> d1 + d2 + d3;
        List<Double> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(1.0 + 10.0 + 100.0, result.get(0), 0.0001);
        assertEquals(2.0 + 20.0 + 101.0, result.get(1), 0.0001);
    }

    @Test
    @DisplayName("Test zipWith three streams with default values")
    public void testZipWithTernaryDefaults() {
        DoubleStream stream2 = createDoubleStream(new double[] { 10.0, 20.0 });
        DoubleStream stream3 = createDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0 });
        double[] result = parallelStream.zipWith(stream2, stream3, 0.0, 0.0, 1.0, (a, b, c) -> a + b + c).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(6.0, result[0]);
        assertEquals(24.0, result[9]);
    }

    @Test
    public void testZipWithTwoStreams() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0, 30.0);
        double[] result = streamA.zipWith(streamB, (a, b) -> a + b).toArray();
        assertHaveSameElements(new double[] { 11.0, 22.0, 33.0 }, result);
    }

    @Test
    public void testZipWithTwoStreamsWithDefaultValues() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleStream streamB = DoubleStream.of(10.0);
        double[] result = streamA.zipWith(streamB, 0.0, -1.0, (a, b) -> a + b).toArray();
        assertHaveSameElements(new double[] { 11.0, 1.0, 2.0 }, result);
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0);
        DoubleStream streamC = DoubleStream.of(100.0, 101.0, 102.0);
        double valA = 0.0;
        double valB = -1.0;
        double valC = -2.0;
        DoubleTernaryOperator zipper = (d1, d2, d3) -> {
            return d1 + d2 + d3;
        };
        List<Double> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(1.0 + 10.0 + 100.0, result.get(1), 0.0001);
        assertEquals(0.0 + 20.0 + 101.0, result.get(2), 0.0001);
        assertEquals(0.0 + -1.0 + 102.0, result.get(0), 0.0001);
    }

    @Test
    @DisplayName("Test zipWith three streams with ternary operator")
    public void testZipWithTernary() {
        DoubleStream stream2 = createDoubleStream(new double[] { 10.0, 20.0, 30.0, 40.0, 50.0 });
        DoubleStream stream3 = createDoubleStream(new double[] { 100.0, 100.0, 100.0, 100.0, 100.0 });
        DoubleStream zipped = parallelStream.zipWith(stream2, stream3, (a, b, c) -> (a + b) * c / 100);
        double[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new double[] { 11.0, 22.0, 33.0, 44.0, 55.0 }, result);
    }

    @Test
    public void testZipWith_singleThread() {
        DoubleStream streamA = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0, 30.0);
        List<Double> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11.0, 22.0, 33.0), result);
    }

    @Test
    public void testZipWithTwoDefaultValues_singleThread() {
        DoubleStream streamA = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 });
        DoubleStream streamB = DoubleStream.of(10.0);
        List<Double> result = streamA.zipWith(streamB, 0.0, -1.0, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11.0, 1.0), result);
    }

    @Test
    public void testZipWithThreeStreams_singleThread() {
        DoubleStream streamA = createSingleThreadDoubleStream(new double[] { 1.0, 2.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0);
        DoubleStream streamC = DoubleStream.of(100.0, 200.0);
        List<Double> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertHaveSameElements(Arrays.asList(111.0, 222.0), result);
    }

    @Test
    public void testZipWithThreeDefaultValues_singleThread() {
        DoubleStream streamA = createSingleThreadDoubleStream(new double[] { 1.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0);
        DoubleStream streamC = DoubleStream.of(100.0, 200.0, 300.0);
        List<Double> result = streamA.zipWith(streamB, streamC, 0.0, 0.0, 0.0, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [111.0, 220.0, 300.0]
        assertEquals(3, result.size());
        assertEquals(111.0, result.get(0), 0.0001);
    }

    @Test
    public void testZipWithBinaryDefaults_singleThread_UnevenLengths() {
        List<Double> result = DoubleStream.of(1D, 2D, 3D)
                .map(e -> e + 0D)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(DoubleStream.of(10D), 0D, -1D, Double::sum)
                .toList();

        assertEquals(3, result.size());
        assertEquals(11D, result.get(0), 0.0001D);
        assertEquals(1D, result.get(1), 0.0001D);
        assertEquals(2D, result.get(2), 0.0001D);
    }

    @Test
    public void testIsParallel() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
    }

    @Test
    public void testSequential() {
        DoubleStream parallelStream = createDoubleStream(TEST_ARRAY);
        DoubleStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Double> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        for (int i = 0; i < TEST_ARRAY.length; i++) {
            assertEquals(TEST_ARRAY[i], result.get(i), 0.0001);
        }
        parallelStream.close();
        sequentialStream.close();
    }

    @Test
    public void testSequential_singleThread() {
        DoubleStream stream = createSingleThreadDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleStream seq = stream.sequential();
        assertFalse(seq.isParallel());
        List<Double> result = seq.toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelIteratorDoubleStream) createDoubleStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorDoubleStream) createDoubleStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelIteratorDoubleStream) createDoubleStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        DoubleStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final DoubleStream source = DoubleStream.of(com.landawn.abacus.util.DoubleIterator.of(new double[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorDoubleStream g103Parallel(final double... values) {
        return new ParallelIteratorDoubleStream(com.landawn.abacus.util.DoubleIterator.of(values), false, 4, null, null, false, null);
    }

    private static double[] g103Values(final int size) {
        final double[] values = new double[size];

        for (int i = 0; i < size; i++) {
            values[i] = i + 0.5d;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final double[] values = g103Values(3000);
        final double threshold = values[1000];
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
        final double[] values = g103Values(3000);
        final double threshold = values[1000];
        final double upper = values[10];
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
        final double[] values = g103Values(3000);
        final double failAt = values[1500];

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
        final double[] values = { 1, -0.0d, Double.NaN, 0.0d, Double.NaN, 2 };

        for (int round = 0; round < 20; round++) {
            assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(g103Parallel(values).findFirst(v -> v == 0).get()));
            assertEquals(Double.doubleToRawLongBits(0.0d), Double.doubleToRawLongBits(g103Parallel(values).findLast(v -> v == 0).get()));
            assertTrue(Double.isNaN(g103Parallel(values).findFirst(v -> Double.isNaN(v)).get()));
            assertTrue(Double.isNaN(g103Parallel(values).findLast(v -> Double.isNaN(v)).get()));
        }
    }

    // ---- perf review 2026-09-26 G103 end ----
    // ---- deep review 2026-11-02 G120 begin ----
    // G120-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final double[] source = new double[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (i % 26 + 3) * 1.5d;
        }

        final java.util.function.DoubleFunction<double[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new double[0];
                case 2:
                    return new double[] { v };
                default:
                    return new double[] { v, (v + 100), -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final double[] expected = DoubleStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 37 : 29, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final double[] actual = new ParallelIteratorDoubleStream(com.landawn.abacus.util.DoubleIterator.of(source, from, to), false, threads,
                            strategy, null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final double[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorDoubleStream(com.landawn.abacus.util.DoubleIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new double[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] { 7, 7, 7, 7 },
                new ParallelIteratorDoubleStream(com.landawn.abacus.util.DoubleIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new double[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorDoubleStream(com.landawn.abacus.util.DoubleIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new double[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    @Test
    public void testTakeWhileAllPassExhaustsSource() {
        final DoubleStream s = DoubleStream.of(DoubleStream.of(1.0, 2.0, 3.0).iterator()).parallel(2);
        assertEquals(ParallelIteratorDoubleStream.class, s.getClass());
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0 }, s.takeWhile(x -> true).sorted().toArray());
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final double[] source = new double[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1.0;
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final DoubleStream stream = new ParallelIteratorDoubleStream(DoubleIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final double[] arr = new double[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final DoubleIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextDouble();
            stream.close();

            while (iter.hasNext()) {
                iter.nextDouble();
            }

            assertTrue(closed.get());
        }
    }

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.DoubleFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 3.0) {
                throw new IOException("key io failure");
            }
            return "k" + (int) v;
        };
        final IOException keyEx = assertThrows(IOException.class,
                () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnKeyEx.set(true)).toMap(failingKeyMapper, v -> v, Double::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.DoubleFunction<Double, IOException> failingValueMapper = v -> {
            if (v == 2.0) {
                throw new IOException("value io failure");
            }
            return v;
        };
        final IOException valueEx = assertThrows(IOException.class, () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnValueEx.set(true))
                .toMap(v -> "k" + (int) v, failingValueMapper, Double::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + (int) v, v -> v, Double::sum, () -> (HashMap<String, Double>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPathsAndNullableContainer() {
        // Downstream collector accessor throwing closes source stream before workers start.
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Double, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Double> accumulator() {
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
                () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnAccessor.set(true))
                        .groupTo(v -> "k" + (int) v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        // Null mapFactory result closes source stream.
        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + (int) v, Collectors.toList(), () -> (HashMap<String, List<Double>>) null));
        assertTrue(closedOnNullMap.get());

        // Null keyMapper result in parallel mode groups under the null key and closes source stream.
        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Double>> nullKeyGroups = createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 2.0 ? null : "k" + (int) v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList(2.0), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        // Checked exception from keyMapper propagates and closes source stream.
        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.DoubleFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 3.0) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + (int) v;
        };
        final IOException checkedEx = assertThrows(IOException.class, () -> createDoubleStream(1.0, 2.0, 3.0, 4.0).onClose(() -> closedOnCheckedEx.set(true))
                .groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());

        // Nullable downstream container with non-IDENTITY_FINISH finisher works across parallel workers.
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accumulatedCount = new AtomicInteger();
        final Collector<Double, Object, String> nullableContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (acc, val) -> accumulatedCount.incrementAndGet(), (left, right) -> null, acc -> "count=" + accumulatedCount.get());

        final double[] many = new double[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = i + 1.0;
        }
        final Map<String, String> grouped = createDoubleStream(many).groupTo(v -> "all", nullableContainerCollector, HashMap::new);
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

        final DoubleStream a = new ParallelIteratorDoubleStream(DoubleIterator.of(1.0, 2.0), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final DoubleStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(DoubleStream.of(10.0, 20.0), (x, y) -> blockOnSecondDouble(x, x + y, workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(DoubleStream.of(10.0, 20.0), DoubleStream.of(100.0, 200.0),
                    (x, y, z) -> blockOnSecondDouble(x, x + y + z, workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(DoubleStream.of(10.0), 0.0, 99.0, (x, y) -> blockOnSecondDouble(x, x + y, workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(DoubleStream.of(10.0), DoubleStream.of(100.0), 0.0, 99.0, 999.0,
                    (x, y, z) -> blockOnSecondDouble(x, x + y + z, workerBlocked, release, workerInterrupted));
        }

        try {
            final DoubleIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextDouble();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static double blockOnSecondDouble(final double x, final double result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == 2.0) {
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
                final IllegalStateException primary = new IllegalStateException("double flatMap boom mode=" + mode);
                final DoubleStream outer = new ParallelIteratorDoubleStream(DoubleIterator.of(1d, 2d), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMap(v -> {
                            if (v != 1d) {
                                return DoubleStream.empty();
                            }

                            final DoubleStream child;
                            if (mode == 0) {
                                child = new IteratorDoubleStream(DoubleIterator.of(10d)) {
                                    @Override
                                    DoubleIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = DoubleStream.of(new DoubleIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public double nextDouble() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final DoubleIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextDouble();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorDoubleStream(DoubleIterator.of(1d, 2d), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToInt(v -> {
                            if (v != 1d) {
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
                final IllegalStateException primary = new IllegalStateException("double flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorDoubleStream(DoubleIterator.of(1d, 2d), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToObj(v -> {
                            if (v != 1d) {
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
        final DoubleIterator source = new DoubleIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 1000;
            }

            @Override
            public double nextDouble() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch mappersBlocked = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch lateClosed = new CountDownLatch(2);
        final AtomicInteger lateOpened = new AtomicInteger();

        final DoubleStream outer = new ParallelIteratorDoubleStream(source, false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
            if (v == 1d) {
                return DoubleStream.of(100d);
            }

            mappersBlocked.countDown();

            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            lateOpened.incrementAndGet();
            return DoubleStream.of(v).onClose(lateClosed::countDown);
        });

        try {
            final DoubleIterator iter = outer.iterator();
            assertTrue(iter.hasNext());
            assertEquals(100d, iter.nextDouble());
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
        final DoubleStream par = DoubleStream.of(DoubleIterator.of(1.0, 2.0, 3.0, 4.0)).parallel(2).onClose(() -> parallelHandler.set(true));
        final DoubleStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final DoubleStream par2 = DoubleStream.of(DoubleIterator.of(1.0, 2.0, 3.0)).parallel(2);
        final DoubleStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final AtomicBoolean closed = new AtomicBoolean();
        final java.util.List<String> res = DoubleStream.of(DoubleIterator.of(1d, 2d, 3d, 4d))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(v -> v == 2d ? null : (v == 3d ? new String[0] : new String[] { "a" + (int) v, "b" + (int) v }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("a1", "a4", "b1", "b4"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> DoubleStream.generate(seq::incrementAndGet).limit(1_000_000).parallel(3).flatMapArrayToObj(v -> {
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
