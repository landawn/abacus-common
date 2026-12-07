package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.DoubleBinaryOperator;
import com.landawn.abacus.util.function.DoubleConsumer;
import com.landawn.abacus.util.function.DoubleFunction;
import com.landawn.abacus.util.function.DoublePredicate;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.DoubleToFloatFunction;
import com.landawn.abacus.util.function.DoubleToIntFunction;
import com.landawn.abacus.util.function.DoubleToLongFunction;
import com.landawn.abacus.util.function.DoubleUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayDoubleStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final double[] TEST_ARRAY = { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 16.0, 17.0, 18.0, 19.0, 20.0,
            21.0, 22.0, 23.0, 24.0, 25.0, 26.0 };
    private static final double[] DEFAULT_ARRAY = { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0 };

    private DoubleStream parallelStream;

    protected DoubleStream createDoubleStream(double... elements) {
        return DoubleStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected DoubleStream createIteratorSplitStrategyDoubleStream(double... elements) {
        return new ParallelArrayDoubleStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        parallelStream = createDoubleStream(DEFAULT_ARRAY);
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final DoubleStream testStream = createDoubleStream(1.0, 2.0).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce(0.0, (left, right) -> {
            if (right == 2.0) {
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

    // Helper: creates a ParallelArrayDoubleStream with a single element so canBeSequential() returns true.
    protected DoubleStream createSingleElementDoubleStream(double value) {
        return new ParallelArrayDoubleStream(new double[] { value }, 0, 1, false, testMaxThreadNum, SplitStrategy.ARRAY, null, false, new ArrayList<>());
    }

    // Covers the iterator-based terminal-operation branch in ParallelArrayDoubleStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals(15.0, createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).reduce(0.0, Double::sum), 0.0001);

        OptionalDouble reduced = createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).reduce(Double::sum);
        assertTrue(reduced.isPresent());
        assertEquals(15.0, reduced.get(), 0.0001);

        OptionalDouble firstOdd = createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).findFirst(d -> d == 1.0 || d == 3.0 || d == 5.0);
        assertTrue(firstOdd.isPresent());
        assertEquals(1.0, firstOdd.get(), 0.0001);

        OptionalDouble anyOdd = createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).findAny(d -> d == 1.0 || d == 3.0 || d == 5.0);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == 1.0 || anyOdd.get() == 3.0 || anyOdd.get() == 5.0);

        OptionalDouble lastOdd = createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).findLast(d -> d == 1.0 || d == 3.0 || d == 5.0);
        assertTrue(lastOdd.isPresent());
        assertEquals(5.0, lastOdd.get(), 0.0001);

        OptionalDouble notFound = createIteratorSplitStrategyDoubleStream(4.0, 2.0, 1.0, 3.0, 5.0).findAny(d -> d > 10.0);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        DoublePredicate predicate = d -> d > 13.0;
        List<Double> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains(14.0));
        assertFalse(result.contains(1.0));
    }

    @Test
    @DisplayName("Test complex parallel operations")
    public void testComplexParallelOperations() {
        double[] result = parallelStream.filter(d -> d % 2 == 0).map(d -> d * 2).sorted().toArray();

        assertArrayEquals(new double[] { 4.0, 8.0, 12.0, 16.0, 20.0 }, result);

        parallelStream = createDoubleStream(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0 });
        double sum = parallelStream.map(d -> d * 2).reduce(0.0, Double::sum);

        assertEquals(110.0, sum);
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
    @DisplayName("Test special double values")
    public void testSpecialDoubleValues() {
        parallelStream = createDoubleStream(new double[] { Double.MIN_VALUE, Double.MAX_VALUE, Double.MIN_NORMAL, Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, 0.0, -0.0 });

        long finiteCount = parallelStream.filter(Double::isFinite).count();
        assertEquals(5, finiteCount);

        parallelStream = createDoubleStream(new double[] { Double.NaN, 1.0, 2.0 });
        OptionalDouble max = parallelStream.reduce(Double::max);
        assertTrue(max.isPresent());
        assertTrue(Double.isNaN(max.getAsDouble()));
    }

    // Sequential-fallback branch tests (maxThreadNum > 1 but array has <= 1 element)

    @Test
    public void testFilter_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(5.0).filter(d -> d > 3.0).toList();
        assertEquals(1, result.size());
        assertEquals(5.0, result.get(0), 0.0001);

        List<Double> empty = createSingleElementDoubleStream(1.0).filter(d -> d > 3.0).toList();
        assertEquals(0, empty.size());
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
    public void testTakeWhile_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(2.0).takeWhile(d -> d < 5.0).toList();
        assertEquals(1, result.size());
        assertEquals(2.0, result.get(0), 0.0001);
    }

    @Test
    public void testDropWhile() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        DoublePredicate predicate = d -> d < 4.0;
        List<Double> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains(4.0));
        assertFalse(result.contains(3.0));
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(2.0).dropWhile(d -> d < 5.0).toList();
        assertEquals(0, result.size());

        List<Double> kept = createSingleElementDoubleStream(10.0).dropWhile(d -> d < 5.0).toList();
        assertEquals(1, kept.size());
        assertEquals(10.0, kept.get(0), 0.0001);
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
    public void testMap_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(3.0).map(d -> d * 2.0).toList();
        assertEquals(1, result.size());
        assertEquals(6.0, result.get(0), 0.0001);
    }

    @Test
    public void testMapToInt() {
        DoubleStream stream = createDoubleStream(new double[] { 10.1, 20.9, 30.0 });
        DoubleToIntFunction mapper = d -> (int) d;
        List<Integer> result = stream.mapToInt(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10));
        assertTrue(result.contains(20));
        assertTrue(result.contains(30));
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementDoubleStream(7.9).mapToInt(d -> (int) d).toList();
        assertEquals(1, result.size());
        assertEquals(7, result.get(0));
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
    public void testMapToLong_empty() {
        parallelStream = createDoubleStream(new double[] {});
        long[] result = parallelStream.mapToLong(d -> (long) d).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToLong_SequentialFallback() {
        List<Long> result = createSingleElementDoubleStream(4.0).mapToLong(d -> (long) d).toList();
        assertEquals(1, result.size());
        assertEquals(4L, result.get(0));
    }

    @Test
    public void testMapToFloat() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleToFloatFunction mapper = d -> (float) d * 2.0f;
        List<Float> result = stream.mapToFloat(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(4.0f));
        assertTrue(result.contains(6.0f));
    }

    @Test
    public void testMapToFloat_empty() {
        parallelStream = createDoubleStream(new double[] {});
        float[] result = parallelStream.mapToFloat(d -> (float) d).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToFloat_SequentialFallback() {
        List<Float> result = createSingleElementDoubleStream(3.0).mapToFloat(d -> (float) (d * 2.0)).toList();
        assertEquals(1, result.size());
        assertEquals(6.0f, result.get(0), 0.0001f);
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
    public void testMapToObj_SequentialFallback() {
        List<String> result = createSingleElementDoubleStream(9.0).mapToObj(d -> "v" + d).toList();
        assertEquals(1, result.size());
        assertEquals("v9.0", result.get(0));
    }

    @Test
    public void testFlatMapDoubleStream() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleFunction<DoubleStream> mapper = d -> DoubleStream.of(d, d + 0.5);
        List<Double> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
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
    @DisplayName("Test flatmap with array method")
    public void testFlatmapArray() {
        DoubleStream flattened = parallelStream.flatMapArray(d -> new double[] { d, d * 2 });
        double[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        flattened = parallelStream.flatMapArray(d -> d % 2 == 0 ? new double[] { d } : new double[0]);
        assertArrayEquals(new double[] { 2.0 }, flattened.toArray());
    }

    // Tests covering parallel code paths with large array

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMap(d -> DoubleStream.of(d, d * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMapArray(d -> new double[] { d, d * 10 }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatmap(d -> java.util.Arrays.asList(d, d * 10)).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback (small)
        double[] r = createDoubleStream(new double[] { 1.0, 2.0 }).flatmap(d -> java.util.Arrays.asList(d, d * 10)).toArray();
        java.util.Arrays.sort(r);
        assertArrayEquals(new double[] { 1.0, 2.0, 10.0, 20.0 }, r, 0.0001);

        // empty
        assertEquals(0, createDoubleStream(new double[] {}).flatmap(d -> java.util.Arrays.asList((Double) d)).count());
        assertEquals(0, createDoubleStream(TEST_ARRAY).flatmap(d -> java.util.Collections.<Double> emptyList()).count());
        assertEquals(0, createDoubleStream(TEST_ARRAY).flatmap(d -> (java.util.Collection<Double>) null).count());

        // null elements -> 0d
        double[] withNulls = createDoubleStream(new double[] { 1.0, 2.0 }).flatmap(d -> java.util.Arrays.asList((Double) null, d)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new double[] { 0.0, 0.0, 1.0, 2.0 }, withNulls, 0.0001);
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
    public void testFlatMap_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(2.0).flatMap(d -> DoubleStream.of(d, d + 1.0)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
    }

    @Test
    public void testFlatmapArray_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(2.0).flatMapArray(d -> new double[] { d, d * 2.0 }).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(4.0));
    }

    @Test
    public void testFlatMapToInt() {
        DoubleStream stream = createDoubleStream(new double[] { 1.5, 2.8 });
        DoubleFunction<IntStream> mapper = d -> IntStream.of((int) d, (int) (d * 2));
        List<Integer> result = stream.flatMapToInt(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(3));
        assertTrue(result.contains(2));
        assertTrue(result.contains(5));
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMapToInt(d -> IntStream.of((int) d)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementDoubleStream(3.0).flatMapToInt(d -> IntStream.of((int) d, (int) d + 1)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(3));
        assertTrue(result.contains(4));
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
    public void testFlatMapToLong_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMapToLong(d -> LongStream.of((long) d)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToLong_SequentialFallback() {
        List<Long> result = createSingleElementDoubleStream(5.0).flatMapToLong(d -> LongStream.of((long) d, (long) d * 2)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(5L));
        assertTrue(result.contains(10L));
    }

    @Test
    public void testFlatMapToFloat() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleFunction<FloatStream> mapper = d -> FloatStream.of((float) d, (float) (d + 0.5));
        List<Float> result = stream.flatMapToFloat(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    public void testFlatMapToFloat_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMapToFloat(d -> FloatStream.of((float) d)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToFloat_SequentialFallback() {
        List<Float> result = createSingleElementDoubleStream(4.0).flatMapToFloat(d -> FloatStream.of((float) d, (float) (d * 1.5))).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(4.0f));
        assertTrue(result.contains(6.0f));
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
    public void testFlatMapToObjCollection() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleFunction<Collection<String>> mapper = d -> {
            List<String> list = new ArrayList<>();
            list.add("X" + d);
            list.add("Y" + d);
            return list;
        };
        List<String> result = stream.flatmapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("X1.0"));
        assertTrue(result.contains("Y1.0"));
        assertTrue(result.contains("X2.0"));
        assertTrue(result.contains("Y2.0"));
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
    @DisplayName("Test flatmapToObj with collection method")
    public void testFlatmapToObjCollection() {
        Stream<Double> flattened = parallelStream.flatmapToObj(d -> Arrays.asList(Double.valueOf(d), Double.valueOf(d * 10)));
        List<Double> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertEquals(Double.valueOf(1.0), result.get(0));
        assertEquals(Double.valueOf(100.0), result.get(19));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatMapToObj(d -> Stream.of(d, d * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).flatmapToObj(d -> Arrays.asList(d, d * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleElementDoubleStream(1.0).flatMapToObj(d -> Stream.of("A" + d, "B" + d)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B1.0"));
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleElementDoubleStream(2.0).flatmapToObj(d -> java.util.Arrays.asList("X" + d, "Y" + d)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("X2.0"));
        assertTrue(result.contains("Y2.0"));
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
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleElementDoubleStream(7.0).peek(d -> count.incrementAndGet()).forEach(d -> {
        });
        assertEquals(1, count.get());
    }

    @Test
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger count = new AtomicInteger(0);
        createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0, 4.0, 5.0).forEach(d -> count.incrementAndGet());
        assertEquals(5, count.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createDoubleStream(TEST_ARRAY).forEach(d -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        List<Double> consumed = new ArrayList<>();
        DoubleConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.forEach(action);

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleElementDoubleStream(3.0).forEach(d -> count.incrementAndGet());
        assertEquals(1, count.get());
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
    @DisplayName("Test thread safety")
    public void testThreadSafety() throws Exception {
        AtomicInteger counter = new AtomicInteger(0);

        parallelStream.forEach(d -> {
            counter.incrementAndGet();
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertEquals(10, counter.get());
    }

    @Test
    public void testToMap() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        Map<String, String> result = stream.toMap(d -> String.valueOf(d), d -> "Value_" + d, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("Value_1.0", result.get("1.0"));
        assertEquals("Value_2.0", result.get("2.0"));
        assertEquals("Value_3.0", result.get("3.0"));
    }

    @Test
    public void testToMap_ParallelPath() {
        Map<Double, Double> result = createDoubleStream(TEST_ARRAY).toMap(d -> d, d -> d * 2, (a, b) -> a, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Double> result = createSingleElementDoubleStream(5.0).toMap(d -> "k" + d, d -> d, (a, b) -> a, java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals(5.0, result.get("k5.0"), 0.0001);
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
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Double>> result = createDoubleStream(TEST_ARRAY).groupTo(d -> d < 14.0, Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Double>> result = createSingleElementDoubleStream(4.0).groupTo(d -> d > 3.0, java.util.stream.Collectors.toList(),
                java.util.HashMap::new);
        assertEquals(1, result.size());
        assertTrue(result.containsKey(true));
        assertEquals(1, result.get(true).size());
    }

    @Test
    @DisplayName("Test precision in calculations")
    public void testDoublePrecision() {
        parallelStream = createDoubleStream(new double[] { 0.1, 0.2, 0.3 });
        double sum = parallelStream.reduce(0.0, Double::sum);

        assertEquals(0.6, sum, 0.0000001);

        parallelStream = createDoubleStream(new double[] { 1e-15, 1e-15, 1e-15 });
        double smallSum = parallelStream.reduce(0.0, Double::sum);
        assertEquals(3e-15, smallSum, 1e-20);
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
    public void testReduce_WithIdentity_ParallelPath() {
        double result = createDoubleStream(TEST_ARRAY).reduce(0.0, Double::sum);
        double expected = 0;
        for (double v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result, 0.001);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalDouble result = createDoubleStream(TEST_ARRAY).reduce(Double::sum);
        assertTrue(result.isPresent());
    }

    @Test
    public void testReduceWithIdentity() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleBinaryOperator op = (d1, d2) -> d1 + d2;
        double result = stream.reduce(0.0, op);
        assertEquals(6.0, result, 0.0001);

        DoubleStream emptyStream = createDoubleStream(new double[] {});
        double emptyResult = emptyStream.reduce(100.0, op);
        assertEquals(100.0, emptyResult, 0.0001);
    }

    @Test
    public void testReduceWithoutIdentity() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleBinaryOperator accumulator = (d1, d2) -> d1 + d2;
        OptionalDouble result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals(6.0, result.get(), 0.0001);

        DoubleStream emptyStream = createDoubleStream(new double[] {});
        OptionalDouble emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testOverflowScenarios() {
        parallelStream = createDoubleStream(new double[] { Double.MAX_VALUE, Double.MAX_VALUE });
        double sum = parallelStream.reduce(0.0, Double::sum);
        assertTrue(Double.isInfinite(sum));
    }

    @Test
    public void testReduce_WithIdentity_SequentialFallback() {
        double result = createSingleElementDoubleStream(7.0).reduce(0.0, Double::sum);
        assertEquals(7.0, result, 0.0001);
    }

    @Test
    public void testReduce_NoIdentity_SequentialFallback() {
        OptionalDouble result = createSingleElementDoubleStream(9.0).reduce(Double::sum);
        assertTrue(result.isPresent());
        assertEquals(9.0, result.get(), 0.0001);
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals(72.0, createIteratorSplitStrategyDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).reduce(0.0, Double::sum), 0.0001);

        OptionalDouble reduced = createIteratorSplitStrategyDoubleStream(21.0, 2.0, 4.0).reduce(Double::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27.0, reduced.get(), 0.0001);

        OptionalDouble firstMatch = createIteratorSplitStrategyDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).findFirst(d -> {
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

        OptionalDouble anyMatch = createIteratorSplitStrategyDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0)
                .findAny(d -> d > 5.0 && ((int) d) % 2 == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21.0 || anyMatch.get() == 7.0 || anyMatch.get() == 11.0 || anyMatch.get() == 13.0);

        OptionalDouble lastMatch = createIteratorSplitStrategyDoubleStream(21.0, 2.0, 4.0, 7.0, 6.0, 11.0, 8.0, 13.0).findLast(d -> {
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
    public void testCollect_ParallelPath() {
        List<Double> result = createDoubleStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect() {
        DoubleStream stream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        List<Double> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1.0, 2.0, 3.0), collectedList);
    }

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Double> result = createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1.0, 2.0, 3.0), result);
    }

    @Test
    public void testCollect_SequentialFallback() {
        List<Double> result = createSingleElementDoubleStream(3.0).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(1, result.size());
        assertEquals(3.0, result.get(0), 0.0001);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).anyMatch(d -> d == 13.0));
        assertFalse(createDoubleStream(TEST_ARRAY).anyMatch(d -> d == 100.0));
        assertFalse(createDoubleStream(new double[] {}).anyMatch(d -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleElementDoubleStream(5.0).anyMatch(d -> d == 5.0));
        assertFalse(createSingleElementDoubleStream(5.0).anyMatch(d -> d == 6.0));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).allMatch(d -> d >= 1.0 && d <= 26.0));
        assertFalse(createDoubleStream(TEST_ARRAY).allMatch(d -> d < 26.0));
        assertTrue(createDoubleStream(new double[] {}).allMatch(d -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleElementDoubleStream(5.0).allMatch(d -> d > 0.0));
        assertFalse(createSingleElementDoubleStream(5.0).allMatch(d -> d > 10.0));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createDoubleStream(TEST_ARRAY).noneMatch(d -> d == 100.0));
        assertFalse(createDoubleStream(TEST_ARRAY).noneMatch(d -> d == 1.0));
        assertTrue(createDoubleStream(new double[] {}).noneMatch(d -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0, 4.0, 5.0).anyMatch(d -> d > 4.0));
        assertFalse(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).anyMatch(d -> d > 10.0));

        assertTrue(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).allMatch(d -> d >= 1.0 && d <= 3.0));
        assertFalse(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).allMatch(d -> d < 3.0));

        assertTrue(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).noneMatch(d -> d > 10.0));
        assertFalse(createIteratorSplitStrategyDoubleStream(1.0, 2.0, 3.0).noneMatch(d -> d > 2.0));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleElementDoubleStream(5.0).noneMatch(d -> d > 10.0));
        assertFalse(createSingleElementDoubleStream(5.0).noneMatch(d -> d > 0.0));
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
    public void testFindFirst_SequentialFallback() {
        OptionalDouble found = createSingleElementDoubleStream(5.0).findFirst(d -> d > 0.0);
        assertTrue(found.isPresent());
        assertEquals(5.0, found.get(), 0.0001);

        OptionalDouble notFound = createSingleElementDoubleStream(5.0).findFirst(d -> d > 10.0);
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
    public void testFindAny() {
        DoubleStream stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble result = stream.findAny(d -> d == 1.0);
        assertTrue(result.isPresent());
        assertEquals(1.0, result.get(), 0.0001);

        stream = createDoubleStream(new double[] { 4.0, 2.0, 1.0, 3.0, 1.0 });
        OptionalDouble notFound = stream.findAny(d -> d == 10.0);
        assertFalse(notFound.isPresent());

        OptionalDouble empty = createDoubleStream(new double[] {}).findAny(d -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalDouble found = createSingleElementDoubleStream(3.0).findAny(d -> d < 10.0);
        assertTrue(found.isPresent());
        assertEquals(3.0, found.get(), 0.0001);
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
    public void testFindLast_SequentialFallback() {
        OptionalDouble found = createSingleElementDoubleStream(8.0).findLast(d -> d > 0.0);
        assertTrue(found.isPresent());
        assertEquals(8.0, found.get(), 0.0001);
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
    public void testZipWithBinaryOperator() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0, 30.0);
        DoubleBinaryOperator zipper = (d1, d2) -> d1 + d2;
        List<Double> result = streamA.zipWith(streamB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11.0, result.get(0), 0.0001);
        assertEquals(22.0, result.get(1), 0.0001);
        assertEquals(33.0, result.get(2), 0.0001);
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
    @DisplayName("Test zipWith two streams with default values")
    public void testZipWithBinaryDefaults() {
        DoubleStream stream2 = createDoubleStream(new double[] { 10.0, 20.0, 30.0 });
        double[] result = parallelStream.zipWith(stream2, 0.0, 100.0, (a, b) -> a + b).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(11.0, result[0]);
        assertEquals(22.0, result[1]);
        assertEquals(33.0, result[2]);
        assertEquals(104.0, result[3]);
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
    public void testZipWithBinary_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).zipWith(DoubleStream.of(TEST_ARRAY), (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createDoubleStream(TEST_ARRAY).zipWith(DoubleStream.of(TEST_ARRAY), DoubleStream.of(TEST_ARRAY), (a, b, c) -> a + b + c).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        double[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createDoubleStream(TEST_ARRAY).zipWith(DoubleStream.of(shorter), 0.0, -1.0, (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        double[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createDoubleStream(TEST_ARRAY).zipWith(DoubleStream.of(shorter), DoubleStream.of(shorter), 0.0, -1.0, -2.0, (a, b, c) -> a + b + c)
                .count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        DoubleStream streamA = createDoubleStream(new double[] { 1.0, 2.0 });
        DoubleStream streamB = DoubleStream.of(10.0, 20.0, 30.0);
        double valA = 0.0;
        double valB = -1.0;
        DoubleBinaryOperator zipper = (d1, d2) -> {
            if (d1 == valA) {
                return d2;
            }
            if (d2 == valB) {
                return d1;
            }
            return d1 + d2;
        };
        List<Double> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11.0, result.get(0), 0.0001);
        assertEquals(22.0, result.get(1), 0.0001);
        assertEquals(30.0, result.get(2), 0.0001);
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
    @DisplayName("Test zipWith two streams with binary operator")
    public void testZipWithBinary() {
        DoubleStream stream2 = createDoubleStream(new double[] { 10.0, 20.0, 30.0, 40.0, 50.0 });
        DoubleStream zipped = parallelStream.zipWith(stream2, (a, b) -> a + b);
        double[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new double[] { 11.0, 22.0, 33.0, 44.0, 55.0 }, result);

        parallelStream = createDoubleStream(new double[] { 1.0, 2.0, 3.0 });
        stream2 = createDoubleStream(new double[] { 10.0, 20.0, 30.0, 40.0, 50.0 });
        zipped = parallelStream.zipWith(stream2, (a, b) -> a * b);
        assertEquals(3, zipped.count());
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
    public void testZipWith_SequentialFallback() {
        DoubleStream streamA = createSingleElementDoubleStream(3.0);
        DoubleStream streamB = DoubleStream.of(7.0);
        List<Double> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertEquals(1, result.size());
        assertEquals(10.0, result.get(0), 0.0001);
    }

    @Test
    public void testZipWithTernary_SequentialFallback() {
        DoubleStream streamA = createSingleElementDoubleStream(1.0);
        DoubleStream streamB = DoubleStream.of(2.0);
        DoubleStream streamC = DoubleStream.of(3.0);
        List<Double> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertEquals(1, result.size());
        assertEquals(6.0, result.get(0), 0.0001);
    }

    @Test
    public void testZipWithDefaults_SequentialFallback() {
        DoubleStream streamA = createSingleElementDoubleStream(5.0);
        DoubleStream streamB = DoubleStream.of(10.0, 20.0);
        List<Double> result = streamA.zipWith(streamB, 0.0, 0.0, (a, b) -> a + b).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(15.0, result.get(0), 0.0001);
        assertEquals(20.0, result.get(1), 0.0001);
    }

    @Test
    public void testZipWithTernaryDefaults_SequentialFallback() {
        DoubleStream streamA = createSingleElementDoubleStream(1.0);
        DoubleStream streamB = DoubleStream.of(2.0, 3.0);
        DoubleStream streamC = DoubleStream.of(4.0, 5.0, 6.0);
        List<Double> result = streamA.zipWith(streamB, streamC, 0.0, 0.0, 0.0, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [6.0, 7.0, 8.0]
        assertEquals(3, result.size());
        assertEquals(6.0, result.get(0), 0.0001);
    }

    @Test
    public void testZipWithBinaryDefaults_SequentialFallback_UnevenLengths() {
        List<Double> result = DoubleStream.of(1D, 2D, 3D)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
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
    public void testSequential_ParallelPath() {
        DoubleStream parallel = createDoubleStream(TEST_ARRAY);
        assertTrue(parallel.isParallel());
        DoubleStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(TEST_ARRAY.length, seq.count());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayDoubleStream) createDoubleStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayDoubleStream) createDoubleStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayDoubleStream) createDoubleStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    @DisplayName("Test method chaining")
    public void testMethodChaining() {
        List<String> result = parallelStream.filter(d -> d > 3)
                .map(d -> d * 2)
                .flatMapToObj(d -> Stream.of("Value: " + d, "Half: " + (d / 2)))
                .sorted()
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.contains("Value: 8.0"));
        assertTrue(result.contains("Half: 4.0"));
    }

    @Test
    public void testOnClose() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        DoubleStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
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
    public void testOnCloseEmptyHandler() {
        DoubleStream stream = createDoubleStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testBoundaryValues() {
        double[] boundaryArray = new double[] { Double.MIN_VALUE, -Double.MAX_VALUE, -1.0, 0.0, 1.0, Double.MAX_VALUE };
        parallelStream = createDoubleStream(boundaryArray);
        double[] result = parallelStream.sorted().toArray();
        assertEquals(6, result.length);
        assertEquals(-Double.MAX_VALUE, result[0], 0.0001);
        assertEquals(Double.MAX_VALUE, result[5], 0.0001);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final DoubleStream source = DoubleStream.of(new double[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final double[] source = { 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals(9.0, DoubleStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals(9.0, DoubleStream.of(source).parallel(ps).reduce(-1.0, (a, b) -> b));

        final List<Double> collected = DoubleStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0), collected);
    }

    // ---- perf review 2026-09-26 G101 begin ----
    // G101-01: findFirst/findLast return the lowest/highest matching index for both split strategies (also over a sub-range)
    @Test
    public void testFindFirstFindLast_manyElements_bothSplitStrategies() {
        final double[] source = new double[2000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000.0 + i;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(1300.0, DoubleStream.of(source).parallel(ps).findFirst(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(2900.0, DoubleStream.of(source).parallel(ps).findLast(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(1000.0, DoubleStream.of(source).parallel(ps).findFirst(v -> v == 1000 || v == 2999).get());
            assertEquals(2999.0, DoubleStream.of(source).parallel(ps).findLast(v -> v == 1000 || v == 2999).get());
            assertEquals(1000.0, DoubleStream.of(source).parallel(ps).findFirst(v -> true).get());
            assertEquals(2999.0, DoubleStream.of(source).parallel(ps).findLast(v -> true).get());
            assertFalse(DoubleStream.of(source).parallel(ps).findFirst(v -> v < 0).isPresent());
            assertFalse(DoubleStream.of(source).parallel(ps).findLast(v -> v < 0).isPresent());

            assertEquals(1100.0,
                    new ParallelArrayDoubleStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> true)
                            .get());
            assertEquals(2899.0,
                    new ParallelArrayDoubleStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> true)
                            .get());
            assertFalse(new ParallelArrayDoubleStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>())
                    .findFirst(v -> v == 1000)
                    .isPresent());
            assertFalse(
                    new ParallelArrayDoubleStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> v == 2999)
                            .isPresent());
        }
    }

    // G101-01: the matching value is returned bit-for-bit (-0.0 and NaN) by both split strategies
    @Test
    public void testFindFirstFindLast_signedZeroAndNaN_bothSplitStrategies() {
        final double[] source = new double[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000.0 + i;
        }

        source[300] = -0.0;
        source[700] = Double.NaN;

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(DoubleStream.of(source).parallel(ps).findFirst(v -> v == 0).get()));
            assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(DoubleStream.of(source).parallel(ps).findLast(v -> v == 0).get()));
            assertTrue(Double.isNaN(DoubleStream.of(source).parallel(ps).findFirst(Double::isNaN).get()));
            assertTrue(Double.isNaN(DoubleStream.of(source).parallel(ps).findLast(v -> v != v).get()));
        }
    }

    // ---- perf review 2026-09-26 G101 end ----
    // ---- deep review 2026-11-02 G107 begin ----
    // G107-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once (raw bits kept), and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final double[] specials = { Double.NaN, Double.longBitsToDouble(0x7ff8000000000123L), -0.0, 0.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Double.MAX_VALUE, -Double.MIN_VALUE };
        final double[] source = new double[41];
        for (int i = 0; i < source.length; i++) {
            source[i] = i % 5 == 4 ? specials[i % specials.length] : i;
        }

        final DoubleFunction<double[]> mapper = v -> {
            final int k = Double.isNaN(v) || Double.isInfinite(v) || Math.abs(v) > 1000 ? 3 : (int) Math.abs(v) % 4;
            switch (k) {
                case 0:
                    return null;
                case 1:
                    return new double[0];
                case 2:
                    return new double[] { v };
                default:
                    return new double[] { v, -v, Double.NaN };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final long[] expected = bitsDoubleG107(DoubleStream.of(source, from, to).flatMapArray(mapper).toArray());

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final long[] actual = bitsDoubleG107(
                            DoubleStream.of(source, from, to).parallel(new ParallelSettings(threads, strategy, null)).flatMapArray(mapper).toArray());
                    assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        assertEquals(0, DoubleStream.of(1, 2, 3, 4).parallel(4).flatMapArray(v -> v % 2 == 0 ? null : new double[0]).count());
        assertEquals(4, DoubleStream.of(1, 2, 3, 4).parallel(4).flatMapArray(v -> new double[] { 7 }).filter(v -> v == 7).count());

        final RuntimeException failure = new IllegalStateException("G107 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> DoubleStream.of(source).parallel(3).flatMapArray(v -> {
            if (v == 10) {
                throw failure;
            }

            return new double[] { v };
        }).toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }

    private static long[] bitsDoubleG107(final double[] values) {
        final long[] result = new long[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = Double.doubleToRawLongBits(values[i]);
        }

        Arrays.sort(result);
        return result;
    }
    // ---- deep review 2026-11-02 G107 end ----

    @Test
    public void testReduceWithEmptyTrailingSlice() {
        // 5 elements over 4 threads: slice size 2 leaves the last slice empty.
        final ParallelArrayDoubleStream s = new ParallelArrayDoubleStream(new double[] { 1, 2, 3, 4, 5 }, 0, 5, false, 4, SplitStrategy.ARRAY, null, false,
                new ArrayList<>());
        assertEquals(15d, s.reduce(Double::sum).getAsDouble(), 0.0);

        final ParallelArrayDoubleStream s2 = new ParallelArrayDoubleStream(new double[] { 1, 2, 3, 4, 5 }, 0, 5, false, 4, SplitStrategy.ARRAY, null, false,
                new ArrayList<>());
        assertEquals(5d, s2.reduce(Math::max).getAsDouble(), 0.0);
    }

    private DoubleStream createParallelDoubleStream(final SplitStrategy strategy, final int threads, final double... elements) {
        return DoubleStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build());
    }

    private static void assertContainsSuppressed(final Throwable primary, final Throwable expectedSuppressed) {
        for (final Throwable s : primary.getSuppressed()) {
            if (s == expectedSuppressed) {
                return;
            }
        }

        throw new AssertionError("Expected suppressed exception not found: " + expectedSuppressed + " in " + Arrays.toString(primary.getSuppressed()));
    }

    @Test
    public void testFlatMapAndFlatMapToIntCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMap: iteratorEx(), hasNext(), nextDouble() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMap boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("double flatMap close err mode=" + mode);
                final DoubleStream outer = createParallelDoubleStream(strategy, 2, 1.0, 2.0).flatMap(v -> {
                    if (v != 1.0) {
                        return DoubleStream.empty();
                    }

                    final DoubleStream child;
                    if (mode == 0) {
                        child = new IteratorDoubleStream(DoubleIterator.of(10.0)) {
                            @Override
                            DoubleIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = DoubleStream.of(new DoubleIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public double nextDouble() {
                                return 0.0;
                            }
                        });
                    } else {
                        child = DoubleStream.of(new DoubleIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public double nextDouble() {
                                throw primary;
                            }
                        });
                    }

                    return child.onClose(() -> {
                        innerClosed.set(true);
                        throw closeErr;
                    });
                });

                try {
                    final DoubleIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextDouble();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get(), "Child stream must be closed immediately on failure for " + strategy + " mode=" + mode);
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMapToInt boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("double flatMapToInt close err mode=" + mode);
                final IntStream outer = createParallelDoubleStream(strategy, 2, 1.0, 2.0).flatMapToInt(v -> {
                    if (v != 1.0) {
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
                    } else if (mode == 1) {
                        child = IntStream.of(new IntIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public int nextInt() {
                                return 0;
                            }
                        });
                    } else {
                        child = IntStream.of(new IntIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public int nextInt() {
                                throw primary;
                            }
                        });
                    }

                    return child.onClose(() -> {
                        innerClosed.set(true);
                        throw closeErr;
                    });
                });

                try {
                    final IntIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextInt();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get(), "Child IntStream must be closed immediately on failure for " + strategy + " mode=" + mode);
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }
        }
    }

    @Test
    public void testFlatMapToLongFloatObjCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMapToLong
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMapToLong boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("double flatMapToLong close err mode=" + mode);
                final LongStream outer = createParallelDoubleStream(strategy, 2, 1.0, 2.0).flatMapToLong(v -> {
                    if (v != 1.0) {
                        return LongStream.empty();
                    }

                    final LongStream child;
                    if (mode == 0) {
                        child = new IteratorLongStream(LongIterator.of(10L)) {
                            @Override
                            LongIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = LongStream.of(new LongIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public long nextLong() {
                                return 0L;
                            }
                        });
                    } else {
                        child = LongStream.of(new LongIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public long nextLong() {
                                throw primary;
                            }
                        });
                    }

                    return child.onClose(() -> {
                        innerClosed.set(true);
                        throw closeErr;
                    });
                });

                try {
                    final LongIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextLong();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToFloat
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMapToFloat boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("double flatMapToFloat close err mode=" + mode);
                final FloatStream outer = createParallelDoubleStream(strategy, 2, 1.0, 2.0).flatMapToFloat(v -> {
                    if (v != 1.0) {
                        return FloatStream.empty();
                    }

                    final FloatStream child;
                    if (mode == 0) {
                        child = new IteratorFloatStream(FloatIterator.of(10.0f)) {
                            @Override
                            FloatIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = FloatStream.of(new FloatIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public float nextFloat() {
                                return 0.0f;
                            }
                        });
                    } else {
                        child = FloatStream.of(new FloatIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public float nextFloat() {
                                throw primary;
                            }
                        });
                    }

                    return child.onClose(() -> {
                        innerClosed.set(true);
                        throw closeErr;
                    });
                });

                try {
                    final FloatIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextFloat();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToObj
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("double flatMapToObj boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("double flatMapToObj close err mode=" + mode);
                final Stream<String> outer = createParallelDoubleStream(strategy, 2, 1.0, 2.0).flatMapToObj(v -> {
                    if (v != 1.0) {
                        return Stream.<String> empty();
                    }

                    final Stream<String> child;
                    if (mode == 0) {
                        child = new IteratorStream<String>(Arrays.asList("a").iterator()) {
                            @Override
                            ObjIteratorEx<String> iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = Stream.of(new Iterator<String>() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public String next() {
                                return "a";
                            }
                        });
                    } else {
                        child = Stream.of(new Iterator<String>() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public String next() {
                                throw primary;
                            }
                        });
                    }

                    return child.onClose(() -> {
                        innerClosed.set(true);
                        throw closeErr;
                    });
                });

                try {
                    final Iterator<String> it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.next();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }
        }
    }

    @Test
    public void testFlatMapAndFlatMapArrayConcurrentEarlyClose() {
        final double[] source = new double[200];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 15; iter++) {
                // flatMap concurrent early close + draining buffered items from iterator() after close()
                final DoubleStream s1 = createParallelDoubleStream(strategy, 4, source).flatMap(v -> DoubleStream.of(v, v + 0.1, v + 0.2, v + 0.3, v + 0.4));
                final DoubleIterator it1 = s1.iterator();
                assertTrue(it1.hasNext());
                it1.nextDouble();
                s1.close();
                while (it1.hasNext()) {
                    it1.nextDouble();
                }

                // flatMapToInt concurrent early close + draining buffered items
                final IntStream s2 = createParallelDoubleStream(strategy, 4, source)
                        .flatMapToInt(v -> IntStream.of((int) v, (int) v + 1, (int) v + 2, (int) v + 3));
                final IntIterator it2 = s2.iterator();
                assertTrue(it2.hasNext());
                it2.nextInt();
                s2.close();
                while (it2.hasNext()) {
                    it2.nextInt();
                }

                // flatMapToLong / flatMapToFloat / flatMapToObj concurrent early close
                final LongStream s3 = createParallelDoubleStream(strategy, 4, source).flatMapToLong(v -> LongStream.of((long) v, (long) v + 1, (long) v + 2));
                final LongIterator it3 = s3.iterator();
                assertTrue(it3.hasNext());
                it3.nextLong();
                s3.close();
                while (it3.hasNext()) {
                    it3.nextLong();
                }

                final FloatStream s4 = createParallelDoubleStream(strategy, 4, source)
                        .flatMapToFloat(v -> FloatStream.of((float) v, (float) v + 0.5f, (float) v + 1.0f));
                final FloatIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextFloat();
                s4.close();
                while (it4.hasNext()) {
                    it4.nextFloat();
                }

                final Stream<Double> s5 = createParallelDoubleStream(strategy, 4, source).flatMapToObj(v -> Stream.of(v, v + 1, v + 2));
                final Iterator<Double> it5 = s5.iterator();
                assertTrue(it5.hasNext());
                it5.next();
                s5.close();
                while (it5.hasNext()) {
                    it5.next();
                }

                // flatMapArray concurrent early close + draining buffered items (regression for closeResource cur=null NPE race)
                final DoubleStream s6 = createParallelDoubleStream(strategy, 4, source).flatMapArray(v -> {
                    final double[] arr = new double[32];
                    Arrays.fill(arr, v);
                    return arr;
                });
                final DoubleIterator it6 = s6.iterator();
                assertTrue(it6.hasNext());
                it6.nextDouble();
                s6.close();
                while (it6.hasNext()) {
                    it6.nextDouble();
                }
            }

            assertEquals(5, createParallelDoubleStream(strategy, 4, source).flatMapArray(v -> new double[] { v, v + 1 }).limit(5).toArray().length);
        }
    }

    @Test
    public void testToMapAndGroupToDirectParallelPaths() {
        final double[] data = new double[20];
        for (int i = 0; i < data.length; i++) {
            data[i] = i + 1;
        }

        // toMap: SplitStrategy.ITERATOR happy path and commutative collision merge
        final Map<Integer, Double> iterMerged = createParallelDoubleStream(SplitStrategy.ITERATOR, 4, data).toMap(v -> ((int) v) % 3, v -> v, Double::sum,
                HashMap::new);
        assertEquals(63.0, iterMerged.get(0), 1e-9);
        assertEquals(70.0, iterMerged.get(1), 1e-9);
        assertEquals(77.0, iterMerged.get(2), 1e-9);

        // toMap: SplitStrategy.ARRAY encounter-order preservation with non-commutative mergeFunction
        final Map<Integer, String> arrayOrdered = createParallelDoubleStream(SplitStrategy.ARRAY, 4, data).toMap(v -> ((int) v) % 2,
                v -> String.valueOf((int) v), (a, b) -> a + "," + b, HashMap::new);
        assertEquals("1,3,5,7,9,11,13,15,17,19", arrayOrdered.get(1));
        assertEquals("2,4,6,8,10,12,14,16,18,20", arrayOrdered.get(0));

        // toMap: null key succeeds for HashMap, throws NullPointerException for ConcurrentHashMap
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<String, Double> withNullKey = createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).toMap(v -> v <= 2.0 ? null : "non-null", v -> v,
                    Double::sum, HashMap::new);
            assertEquals(3.0, withNullKey.get(null), 1e-9);
            assertEquals(7.0, withNullKey.get("non-null"), 1e-9);

            assertThrows(NullPointerException.class,
                    () -> createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).toMap(v -> (String) null, v -> v, Double::sum, ConcurrentHashMap::new));

            // mapFactory returning null throws NullPointerException
            assertThrows(NullPointerException.class, () -> createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).toMap(v -> (int) v, v -> v, Double::sum,
                    () -> (Map<Integer, Double>) null));
        }

        // groupTo: SplitStrategy.ITERATOR happy path
        final Map<Integer, Long> iterCounts = createParallelDoubleStream(SplitStrategy.ITERATOR, 4, data).groupTo(v -> ((int) v) % 2, Collectors.counting(),
                HashMap::new);
        assertEquals(10L, iterCounts.get(0));
        assertEquals(10L, iterCounts.get(1));

        // groupTo: SplitStrategy.ARRAY encounter-order preservation with distinct elements per group
        final Map<Integer, List<Double>> arrayGrouped = createParallelDoubleStream(SplitStrategy.ARRAY, 4, data).groupTo(v -> ((int) v) % 2,
                Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList(1.0, 3.0, 5.0, 7.0, 9.0, 11.0, 13.0, 15.0, 17.0, 19.0), arrayGrouped.get(1));
        assertEquals(Arrays.asList(2.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0, 20.0), arrayGrouped.get(0));

        // groupTo: non-IDENTITY_FINISH, nullable downstream container, null-key rejection, null mapFactory, failing accessor closes source
        final Collector<Double, Object, String> nullContainerCollector = Collector.of(() -> null, (acc, v) -> {
        }, (a, b) -> a, acc -> "ok");

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<Integer, String> finished = createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).groupTo(v -> ((int) v) % 2,
                    Collectors.collectingAndThen(Collectors.summingDouble(Double::doubleValue), sum -> "sum=" + sum.intValue()), HashMap::new);
            assertEquals("sum=4", finished.get(1));
            assertEquals("sum=6", finished.get(0));

            final Map<Integer, String> nullContainers = createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).groupTo(v -> ((int) v) % 2,
                    nullContainerCollector, HashMap::new);
            assertEquals("ok", nullContainers.get(0));
            assertEquals("ok", nullContainers.get(1));

            // (round 12, D1): a null key is permitted now (was NullPointerException).
            final List<Double> nullKeyGroup = new ArrayList<>(
                    createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).groupTo(v -> (String) null, Collectors.toList(), HashMap::new).get(null));
            java.util.Collections.sort(nullKeyGroup);
            assertEquals(Arrays.asList(1.0, 2.0, 3.0, 4.0), nullKeyGroup);

            assertThrows(NullPointerException.class, () -> createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).groupTo(v -> (int) v,
                    Collectors.toList(), () -> (Map<Integer, List<Double>>) null));

            final AtomicBoolean sourceClosed = new AtomicBoolean(false);
            final IllegalStateException accessorFailure = new IllegalStateException("downstream supplier accessor failed");
            final RuntimeException closeErr = new RuntimeException("source close err");
            final Collector<Double, List<Double>, List<Double>> failingCollector = new Collector<Double, List<Double>, List<Double>>() {
                @Override
                public Supplier<List<Double>> supplier() {
                    throw accessorFailure;
                }

                @Override
                public BiConsumer<List<Double>, Double> accumulator() {
                    return List::add;
                }

                @Override
                public BinaryOperator<List<Double>> combiner() {
                    return (a, b) -> {
                        a.addAll(b);
                        return a;
                    };
                }

                @Override
                public Function<List<Double>, List<Double>> finisher() {
                    return Function.identity();
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return Set.of(Characteristics.IDENTITY_FINISH);
                }
            };

            final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> createParallelDoubleStream(strategy, 4, 1.0, 2.0, 3.0, 4.0).onClose(() -> {
                        sourceClosed.set(true);
                        throw closeErr;
                    }).groupTo(v -> (int) v, failingCollector, HashMap::new));
            assertSame(accessorFailure, thrown);
            assertTrue(sourceClosed.get());
            assertContainsSuppressed(thrown, closeErr);
        }
    }

    @Test
    public void testClosePropagatesToSequentialViewAndSuppressesSecondaryException() {
        // Normal close propagation to the cached sequential() view and its close handlers
        {
            final AtomicBoolean parallelClosed = new AtomicBoolean(false);
            final AtomicBoolean seqClosed = new AtomicBoolean(false);
            final DoubleStream par = createDoubleStream(1d, 2d, 3d);
            final DoubleStream seq = par.sequential();
            par.onClose(() -> parallelClosed.set(true));
            seq.onClose(() -> seqClosed.set(true));

            par.close();

            assertTrue(parallelClosed.get());
            assertTrue(seqClosed.get());
            assertThrows(IllegalStateException.class, par::sequential);
            assertThrows(IllegalStateException.class, seq::toArray);
        }

        // seq.close() throws when super.close() succeeds -> rethrown as-is
        {
            final DoubleStream par = createDoubleStream(1d, 2d, 3d);
            final DoubleStream seq = par.sequential();
            final IllegalArgumentException seqFailure = new IllegalArgumentException("seq close failure");
            seq.onClose(() -> {
                throw seqFailure;
            });

            assertSame(seqFailure, assertThrows(IllegalArgumentException.class, par::close));
        }

        // Both super.close() and seq.close() throw -> seq exception suppressed on primary
        {
            final DoubleStream par = createDoubleStream(1d, 2d, 3d);
            final DoubleStream seq = par.sequential();
            final IllegalStateException primary = new IllegalStateException("parallel close primary");
            final IllegalArgumentException secondary = new IllegalArgumentException("seq close secondary");
            par.onClose(() -> {
                throw primary;
            });
            seq.onClose(() -> {
                throw secondary;
            });

            final IllegalStateException thrown = assertThrows(IllegalStateException.class, par::close);
            assertSame(primary, thrown);
            assertContainsSuppressed(thrown, secondary);
        }
    }

    /**
     * The shared-cursor (ITERATOR) terminal operations must lock a per-operation cursor, never the caller-visible
     * backing array: while another thread holds the array's monitor they must still complete. They used to
     * synchronize on the array itself and blocked until the monitor was released.
     */
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testIteratorTerminalOpsDoNotLockBackingArray() throws Exception {
        final double[] shared = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build();
        final Map<String, Callable<Object>> ops = new LinkedHashMap<>();
        final Map<String, Object> expected = new LinkedHashMap<>();

        ops.put("forEach", () -> {
            final AtomicInteger count = new AtomicInteger();
            DoubleStream.of(shared).parallel(ps).forEach(v -> count.incrementAndGet());
            return count.get();
        });
        expected.put("forEach", 8);
        ops.put("reduce(identity)", () -> DoubleStream.of(shared).parallel(ps).reduce(0, Double::sum));
        expected.put("reduce(identity)", 36.0);
        ops.put("reduce", () -> DoubleStream.of(shared).parallel(ps).reduce(Double::sum).orElseThrow());
        expected.put("reduce", 36.0);
        ops.put("collect", () -> DoubleStream.of(shared).parallel(ps).collect(ArrayList<Double>::new, (list, v) -> list.add(v), ArrayList::addAll).size());
        expected.put("collect", 8);
        ops.put("anyMatch", () -> DoubleStream.of(shared).parallel(ps).anyMatch(v -> v == 7));
        expected.put("anyMatch", true);
        ops.put("allMatch", () -> DoubleStream.of(shared).parallel(ps).allMatch(v -> v > 0));
        expected.put("allMatch", true);
        ops.put("noneMatch", () -> DoubleStream.of(shared).parallel(ps).noneMatch(v -> v > 8));
        expected.put("noneMatch", true);
        ops.put("findFirst", () -> DoubleStream.of(shared).parallel(ps).findFirst(v -> v >= 3).orElseThrow());
        expected.put("findFirst", 3.0);
        ops.put("findAny", () -> DoubleStream.of(shared).parallel(ps).findAny(v -> v == 5).orElseThrow());
        expected.put("findAny", 5.0);
        ops.put("findLast", () -> DoubleStream.of(shared).parallel(ps).findLast(v -> v <= 6).orElseThrow());
        expected.put("findLast", 6.0);
        ops.put("toMap", () -> DoubleStream.of(shared).parallel(ps).toMap(v -> v, v -> v * 2).size());
        expected.put("toMap", 8);
        ops.put("groupTo", () -> new HashMap<>(DoubleStream.of(shared).parallel(ps).groupTo(v -> ((int) v) % 2, Collectors.counting())));
        expected.put("groupTo", N.asMap(0, 4L, 1, 4L));

        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            final Thread t = new Thread(r, "backing-array-lock-test");
            t.setDaemon(true);
            return t;
        });
        final List<String> blocked = new ArrayList<>();

        try {
            for (final Map.Entry<String, Callable<Object>> op : ops.entrySet()) {
                final Object result;

                synchronized (shared) {
                    final Future<Object> future = pool.submit(op.getValue());

                    try {
                        result = future.get(3, TimeUnit.SECONDS);
                    } catch (final TimeoutException e) {
                        blocked.add(op.getKey());
                        continue;
                    }
                }

                assertEquals(expected.get(op.getKey()), result, op.getKey());
            }
        } finally {
            pool.shutdownNow();
        }

        assertTrue(blocked.isEmpty(), "Terminal operations blocked while another thread held the backing array's monitor: " + blocked);
    }

    /**
     * zipWith must forward this stream's cancelUncompletedThreads to Stream.parallelZip (the shorter overload used to
     * hard-code false), so closing the zipped stream early interrupts a blocked zip worker. Covers all four overloads.
     */
    @Test
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertDoubleZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(DoubleStream.of(10d, 20d), (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith
        assertDoubleZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(DoubleStream.of(10d, 20d), DoubleStream.of(100d, 101d), (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));

        // 2-arg zipWith with defaults
        assertDoubleZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(DoubleStream.of(10d, 20d), 0d, 0d, (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith with defaults
        assertDoubleZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(DoubleStream.of(10d, 20d), DoubleStream.of(100d, 101d), 0d, 0d, 0d, (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));
    }

    /**
     * Blocks the zip worker that handles the element 2 until it is released or interrupted.
     */
    private static final class DoubleZipBlocker {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);

        void blockIfSlowElement(final double a) {
            if (a == 2d) {
                slowStarted.countDown();

                try {
                    releaseLatch.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    interruptedLatch.countDown();
                }
            }
        }
    }

    @FunctionalInterface
    private interface DoubleZipFactory {
        DoubleStream create(DoubleStream source, DoubleZipBlocker blocker);
    }

    private static void assertDoubleZipCancelsOnEarlyClose(final DoubleZipFactory factory) throws InterruptedException {
        final DoubleZipBlocker blocker = new DoubleZipBlocker();
        final double[] elements = { 1d, 2d };
        // cancelUncompletedThreads = true
        final DoubleStream source = new ParallelArrayDoubleStream(elements, 0, elements.length, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (DoubleStream zipped = factory.create(source, blocker)) {
                final DoubleIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextDouble();
                assertTrue(blocker.slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(blocker.interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
        } finally {
            blocker.releaseLatch.countDown();
        }
    }

    /**
     * The per-worker slices of the parallel paths must cover exactly [fromIndex, toIndex), including sub-ranges with
     * fromIndex &gt; 0, sizes not divisible by the thread count (empty trailing slices) and more threads than elements.
     * Results are compared with the sequential stream as multisets (parallel output order is unspecified).
     */
    @Test
    public void testParallelPathsOverSubRangesMatchSequential() {
        final double[] source = new double[41];

        for (int i = 0; i < source.length; i++) {
            source[i] = i * 0.5 - 7;
        }

        // sizes 40, 9, 12, 17, 2, 3
        final int[][] ranges = { { 1, 41 }, { 3, 12 }, { 5, 17 }, { 2, 19 }, { 7, 9 }, { 38, 41 } };

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (final int[] range : ranges) {
                for (final int threads : new int[] { 4, 7, 64 }) {
                    final int from = range[0];
                    final int to = range[1];
                    final String ctx = strategy + " [" + from + ", " + to + ") threads=" + threads;
                    final double[] slice = Arrays.copyOfRange(source, from, to);
                    final Supplier<DoubleStream> par = () -> new ParallelArrayDoubleStream(source, from, to, false, threads, strategy, null, false, null);

                    assertArrayEquals(sortedCopy(DoubleStream.of(slice).filter(v -> ((int) v) % 2 == 0).toArray()),
                            sortedCopy(par.get().filter(v -> ((int) v) % 2 == 0).toArray()), "filter " + ctx);
                    assertArrayEquals(sortedCopy(DoubleStream.of(slice).map(v -> v * 3).toArray()), sortedCopy(par.get().map(v -> v * 3).toArray()),
                            "map " + ctx);
                    assertArrayEquals(sortedCopy(DoubleStream.of(slice).flatMap(v -> DoubleStream.of(v, -v)).toArray()),
                            sortedCopy(par.get().flatMap(v -> DoubleStream.of(v, -v)).toArray()), "flatMap " + ctx);
                    assertArrayEquals(sortedCopy(DoubleStream.of(slice).flatMapArray(v -> new double[] { v, v + 100 }).toArray()),
                            sortedCopy(par.get().flatMapArray(v -> new double[] { v, v + 100 }).toArray()), "flatMapArray " + ctx);
                    assertEquals(DoubleStream.of(slice).toMap(v -> v, v -> v * 2), par.get().toMap(v -> v, v -> v * 2), "toMap " + ctx);
                    assertEquals(sortedGroups(DoubleStream.of(slice).groupTo(v -> ((int) v) % 3, Collectors.toList())),
                            sortedGroups(par.get().groupTo(v -> ((int) v) % 3, Collectors.toList())), "groupTo " + ctx);
                }
            }
        }
    }

    private static double[] sortedCopy(final double[] a) {
        final double[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static Map<Integer, List<Double>> sortedGroups(final Map<Integer, List<Double>> groups) {
        final Map<Integer, List<Double>> result = new HashMap<>();

        for (final Map.Entry<Integer, List<Double>> e : groups.entrySet()) {
            final List<Double> values = new ArrayList<>(e.getValue());
            values.sort(null);
            result.put(e.getKey(), values);
        }

        return result;
    }

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayDoubleStream s = new ParallelArrayDoubleStream(new double[] { 1d, 2d }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        assertArrayEquals(new double[] { 5d, 6d }, DoubleStream.of(5d).parallel(4).flatMapArray(v -> new double[] { v, v + 1d }).toArray());

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> res = new ParallelArrayDoubleStream(new double[] { 1d, 2d, 3d, 4d, 5d }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(v -> v == 2d ? null : (v == 4d ? new String[0] : new String[] { "a" + (int) v, "b" + (int) v }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            org.junit.jupiter.api.Assertions.assertTrue(closed.get());
        }

        assertEquals(Arrays.asList("x7", "y7"), DoubleStream.of(7d).parallel(4).flatMapArrayToObj(v -> new String[] { "x" + (int) v, "y" + (int) v }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> DoubleStream.of(1d, 2d, 3d).parallel(2).flatMapArrayToObj(v -> {
            if (v == 2d) {
                throw new IllegalStateException("boom");
            }
            return new String[] { String.valueOf(v) };
        }).toList());
    }
}
