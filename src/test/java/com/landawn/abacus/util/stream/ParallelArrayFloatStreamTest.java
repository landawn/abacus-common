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
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.FloatToDoubleFunction;
import com.landawn.abacus.util.function.FloatToIntFunction;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayFloatStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final float[] TEST_ARRAY = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f, 11.0f, 12.0f, 13.0f, 14.0f, 15.0f, 16.0f, 17.0f,
            18.0f, 19.0f, 20.0f, 21.0f, 22.0f, 23.0f, 24.0f, 25.0f, 26.0f };
    private static final float[] DEFAULT_ARRAY = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f };

    private FloatStream parallelStream;

    protected FloatStream createFloatStream(float... elements) {
        return FloatStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected FloatStream createIteratorSplitStrategyFloatStream(float... elements) {
        return new ParallelArrayFloatStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        parallelStream = createFloatStream(DEFAULT_ARRAY);
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final FloatStream testStream = createFloatStream(1.0f, 2.0f).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce(0.0f, (left, right) -> {
            if (right == 2.0f) {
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

    // Helper: creates a ParallelArrayFloatStream with a single element so canBeSequential() returns true.
    protected FloatStream createSingleElementFloatStream(float value) {
        return new ParallelArrayFloatStream(new float[] { value }, 0, 1, false, testMaxThreadNum, SplitStrategy.ARRAY, null, false, new ArrayList<>());
    }

    // Covers the iterator-based terminal-operation branch in ParallelArrayFloatStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals(15.0f, createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).reduce(0.0f, Float::sum), 0.0001f);

        OptionalFloat reduced = createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).reduce(Float::sum);
        assertTrue(reduced.isPresent());
        assertEquals(15.0f, reduced.get(), 0.0001f);

        OptionalFloat firstOdd = createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).findFirst(f -> f == 1.0f || f == 3.0f || f == 5.0f);
        assertTrue(firstOdd.isPresent());
        assertEquals(1.0f, firstOdd.get(), 0.0001f);

        OptionalFloat anyOdd = createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).findAny(f -> f == 1.0f || f == 3.0f || f == 5.0f);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == 1.0f || anyOdd.get() == 3.0f || anyOdd.get() == 5.0f);

        OptionalFloat lastOdd = createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).findLast(f -> f == 1.0f || f == 3.0f || f == 5.0f);
        assertTrue(lastOdd.isPresent());
        assertEquals(5.0f, lastOdd.get(), 0.0001f);

        OptionalFloat notFound = createIteratorSplitStrategyFloatStream(4.0f, 2.0f, 1.0f, 3.0f, 5.0f).findAny(f -> f > 10.0f);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        FloatPredicate predicate = f -> f > 13.0f;
        List<Float> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains(14.0f));
        assertFalse(result.contains(1.0f));
    }

    @Test
    @DisplayName("Test complex parallel operations")
    public void testComplexParallelOperations() {
        float[] result = parallelStream.filter(f -> f % 2 == 0).map(f -> f * 2).sorted().toArray();

        assertArrayEquals(new float[] { 4.0f, 8.0f, 12.0f, 16.0f, 20.0f }, result);

        parallelStream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f });
        double sum = parallelStream.mapToDouble(f -> f).reduce(0.0, Double::sum);

        assertEquals(55.0, sum);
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
    public void testSpecialFloatValues() {
        parallelStream = createFloatStream(
                new float[] { Float.MIN_VALUE, Float.MAX_VALUE, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.0f, -0.0f });

        long finiteCount = parallelStream.filter(Float::isFinite).count();
        assertEquals(4, finiteCount);
    }

    // Sequential-fallback branch tests (maxThreadNum > 1 but array has <= 1 element)

    @Test
    public void testFilter_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(5.0f).filter(f -> f > 3.0f).toList();
        assertEquals(1, result.size());
        assertEquals(5.0f, result.get(0), 0.0001f);

        List<Float> empty = createSingleElementFloatStream(1.0f).filter(f -> f > 3.0f).toList();
        assertEquals(0, empty.size());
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
    public void testTakeWhile_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(2.0f).takeWhile(f -> f < 5.0f).toList();
        assertEquals(1, result.size());
        assertEquals(2.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testDropWhile() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        FloatPredicate predicate = f -> f < 4.0f;
        List<Float> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains(4.0f));
        assertFalse(result.contains(3.0f));
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(2.0f).dropWhile(f -> f < 5.0f).toList();
        assertEquals(0, result.size());

        List<Float> kept = createSingleElementFloatStream(10.0f).dropWhile(f -> f < 5.0f).toList();
        assertEquals(1, kept.size());
        assertEquals(10.0f, kept.get(0), 0.0001f);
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
    public void testMap_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(3.0f).map(f -> f * 2.0f).toList();
        assertEquals(1, result.size());
        assertEquals(6.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testMapToInt() {
        FloatStream stream = createFloatStream(new float[] { 10.1f, 20.9f, 30.0f });
        FloatToIntFunction mapper = f -> (int) f;
        List<Integer> result = stream.mapToInt(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(10));
        assertTrue(result.contains(20));
        assertTrue(result.contains(30));
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementFloatStream(7.9f).mapToInt(f -> (int) f).toList();
        assertEquals(1, result.size());
        assertEquals(7, result.get(0));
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
    public void testMapToLong_empty() {
        parallelStream = createFloatStream(new float[] {});
        long[] result = parallelStream.mapToLong(f -> (long) f).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToLong_SequentialFallback() {
        List<Long> result = createSingleElementFloatStream(4.0f).mapToLong(f -> (long) f).toList();
        assertEquals(1, result.size());
        assertEquals(4L, result.get(0));
    }

    @Test
    public void testMapToDouble() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatToDoubleFunction mapper = f -> f * 2.0;
        List<Double> result = stream.mapToDouble(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(4.0));
        assertTrue(result.contains(6.0));
    }

    @Test
    public void testMapToDouble_SequentialFallback() {
        List<Double> result = createSingleElementFloatStream(3.0f).mapToDouble(f -> f * 2.0).toList();
        assertEquals(1, result.size());
        assertEquals(6.0, result.get(0), 0.0001);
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
    public void testMapToObj_SequentialFallback() {
        List<String> result = createSingleElementFloatStream(9.0f).mapToObj(f -> "v" + f).toList();
        assertEquals(1, result.size());
        assertEquals("v9.0", result.get(0));
    }

    @Test
    public void testFlatMapFloatStream() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatFunction<FloatStream> mapper = f -> FloatStream.of(f, f + 0.5f);
        List<Float> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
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
    @DisplayName("Test flatmap with array method")
    public void testFlatmapArray() {
        FloatStream flattened = parallelStream.flatMapArray(f -> new float[] { f, f * 2 });
        float[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        flattened = parallelStream.flatMapArray(f -> f % 2 == 0 ? new float[] { f } : new float[0]);
        assertArrayEquals(new float[] { 2.0f }, flattened.toArray());
    }

    // Tests covering parallel code paths with large array

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMap(f -> FloatStream.of(f, f * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMapArray(f -> new float[] { f, f * 10 }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatmap(f -> Arrays.asList(f, f * 10f)).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback
        float[] r = createFloatStream(new float[] { 1f, 2f }).flatmap(f -> Arrays.asList(f, f * 10f)).toArray();
        java.util.Arrays.sort(r);
        assertArrayEquals(new float[] { 1f, 2f, 10f, 20f }, r, 0.0001f);

        // empty
        assertEquals(0, createFloatStream(new float[] {}).flatmap(f -> Arrays.asList((Float) f)).count());
        assertEquals(0, createFloatStream(TEST_ARRAY).flatmap(f -> java.util.Collections.<Float> emptyList()).count());
        assertEquals(0, createFloatStream(TEST_ARRAY).flatmap(f -> (java.util.Collection<Float>) null).count());

        // null elements -> 0f
        float[] withNulls = createFloatStream(new float[] { 1f, 2f }).flatmap(f -> Arrays.asList((Float) null, f)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new float[] { 0f, 0f, 1f, 2f }, withNulls, 0.0001f);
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
    public void testFlatMap_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(2.0f).flatMap(f -> FloatStream.of(f, f + 1.0f)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(3.0f));
    }

    @Test
    public void testFlatmapArray_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(2.0f).flatMapArray(f -> new float[] { f, f * 2.0f }).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(4.0f));
    }

    @Test
    public void testFlatMapToInt() {
        FloatStream stream = createFloatStream(new float[] { 1.5f, 2.8f });
        FloatFunction<IntStream> mapper = f -> IntStream.of((int) f, (int) (f * 2));
        List<Integer> result = stream.flatMapToInt(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(3));
        assertTrue(result.contains(2));
        assertTrue(result.contains(5));
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMapToInt(f -> IntStream.of((int) f)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementFloatStream(3.0f).flatMapToInt(f -> IntStream.of((int) f, (int) f + 1)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(3));
        assertTrue(result.contains(4));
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
    public void testFlatMapToLong_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMapToLong(f -> LongStream.of((long) f)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToLong_SequentialFallback() {
        List<Long> result = createSingleElementFloatStream(5.0f).flatMapToLong(f -> LongStream.of((long) f, (long) f * 2)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(5L));
        assertTrue(result.contains(10L));
    }

    @Test
    public void testFlatMapToDouble() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatFunction<DoubleStream> mapper = f -> DoubleStream.of(f, f + 0.5);
        List<Double> result = stream.flatMapToDouble(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMapToDouble_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMapToDouble(f -> DoubleStream.of((double) f)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToDouble_SequentialFallback() {
        List<Double> result = createSingleElementFloatStream(4.0f).flatMapToDouble(f -> DoubleStream.of(f, f * 1.5)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(4.0));
        assertTrue(result.contains(6.0));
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
    public void testFlatMapToObjCollection() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatFunction<Collection<String>> mapper = f -> {
            List<String> list = new ArrayList<>();
            list.add("X" + f);
            list.add("Y" + f);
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
        Stream<String> flattened = parallelStream.flatMapToObj(f -> Stream.of("A" + f, "B" + f));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B10.0"));
    }

    @Test
    @DisplayName("Test flatmapToObj with collection method")
    public void testFlatmapToObjCollection() {
        Stream<Float> flattened = parallelStream.flatmapToObj(f -> Arrays.asList(Float.valueOf(f), Float.valueOf(f * 10)));
        List<Float> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertEquals(Float.valueOf(1.0f), result.get(0));
        assertEquals(Float.valueOf(100.0f), result.get(19));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatMapToObj(f -> Stream.of(f, f * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).flatmapToObj(f -> Arrays.asList(f, f * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleElementFloatStream(1.0f).flatMapToObj(f -> Stream.of("A" + f, "B" + f)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("A1.0"));
        assertTrue(result.contains("B1.0"));
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleElementFloatStream(2.0f).flatmapToObj(f -> java.util.Arrays.asList("X" + f, "Y" + f)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("X2.0"));
        assertTrue(result.contains("Y2.0"));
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
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleElementFloatStream(7.0f).peek(f -> count.incrementAndGet()).forEach(f -> {
        });
        assertEquals(1, count.get());
    }

    @Test
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger count = new AtomicInteger(0);
        createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).forEach(f -> count.incrementAndGet());
        assertEquals(5, count.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createFloatStream(TEST_ARRAY).forEach(f -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        List<Float> consumed = new ArrayList<>();
        FloatConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.forEach(action);
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleElementFloatStream(3.0f).forEach(f -> count.incrementAndGet());
        assertEquals(1, count.get());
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
    @DisplayName("Test thread safety")
    public void testThreadSafety() throws Exception {
        AtomicInteger counter = new AtomicInteger(0);

        parallelStream.forEach(f -> {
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
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        Map<String, String> result = stream.toMap(f -> String.valueOf(f), f -> "Value_" + f, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("Value_1.0", result.get("1.0"));
        assertEquals("Value_2.0", result.get("2.0"));
        assertEquals("Value_3.0", result.get("3.0"));
    }

    @Test
    public void testToMap_ParallelPath() {
        Map<Float, Float> result = createFloatStream(TEST_ARRAY).toMap(f -> f, f -> f * 2, (a, b) -> a, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Float> result = createSingleElementFloatStream(5.0f).toMap(f -> "k" + f, f -> f, (a, b) -> a, java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals(5.0f, result.get("k5.0"), 0.0001f);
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
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Float>> result = createSingleElementFloatStream(4.0f).groupTo(f -> f > 3.0f, java.util.stream.Collectors.toList(),
                java.util.HashMap::new);
        assertEquals(1, result.size());
        assertTrue(result.containsKey(true));
        assertEquals(1, result.get(true).size());
    }

    @Test
    @DisplayName("Test precision in calculations")
    public void testFloatPrecision() {
        parallelStream = createFloatStream(new float[] { 0.1f, 0.2f, 0.3f });
        float sum = parallelStream.reduce(0.0f, Float::sum);

        assertEquals(0.6f, sum, 0.0001f);

        parallelStream = createFloatStream(new float[] { 1e-7f, 1e-7f, 1e-7f });
        float smallSum = parallelStream.reduce(0.0f, Float::sum);
        assertEquals(3e-7f, smallSum, 1e-10f);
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
    public void testReduce_WithIdentity_ParallelPath() {
        float result = createFloatStream(TEST_ARRAY).reduce(0.0f, Float::sum);
        float expected = 0;
        for (float v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result, 0.01f);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalFloat result = createFloatStream(TEST_ARRAY).reduce(Float::sum);
        assertTrue(result.isPresent());
    }

    @Test
    public void testReduceWithIdentity() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatBinaryOperator op = (f1, f2) -> f1 + f2;
        float result = stream.reduce(0.0f, op);
        assertEquals(6.0f, result, 0.0001f);

        FloatStream emptyStream = createFloatStream(new float[] {});
        float emptyResult = emptyStream.reduce(100.0f, op);
        assertEquals(100.0f, emptyResult, 0.0001f);
    }

    @Test
    public void testReduceWithoutIdentity() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatBinaryOperator accumulator = (f1, f2) -> f1 + f2;
        OptionalFloat result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals(6.0f, result.get(), 0.0001f);

        FloatStream emptyStream = createFloatStream(new float[] {});
        OptionalFloat emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testOverflowScenarios() {
        parallelStream = createFloatStream(new float[] { Float.MAX_VALUE, Float.MAX_VALUE });
        float sum = parallelStream.reduce(0.0f, Float::sum);
        assertTrue(Float.isInfinite(sum));
    }

    @Test
    public void testReduce_WithIdentity_SequentialFallback() {
        float result = createSingleElementFloatStream(7.0f).reduce(0.0f, Float::sum);
        assertEquals(7.0f, result, 0.0001f);
    }

    @Test
    public void testReduce_NoIdentity_SequentialFallback() {
        OptionalFloat result = createSingleElementFloatStream(9.0f).reduce(Float::sum);
        assertTrue(result.isPresent());
        assertEquals(9.0f, result.get(), 0.0001f);
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals(72.0f, createIteratorSplitStrategyFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).reduce(0.0f, Float::sum), 0.0001f);

        OptionalFloat reduced = createIteratorSplitStrategyFloatStream(21.0f, 2.0f, 4.0f).reduce(Float::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27.0f, reduced.get(), 0.0001f);

        OptionalFloat firstMatch = createIteratorSplitStrategyFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).findFirst(f -> {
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

        OptionalFloat anyMatch = createIteratorSplitStrategyFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f)
                .findAny(f -> f > 5.0f && ((int) f) % 2 == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21.0f || anyMatch.get() == 7.0f || anyMatch.get() == 11.0f || anyMatch.get() == 13.0f);

        OptionalFloat lastMatch = createIteratorSplitStrategyFloatStream(21.0f, 2.0f, 4.0f, 7.0f, 6.0f, 11.0f, 8.0f, 13.0f).findLast(f -> {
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
    public void testCollect_ParallelPath() {
        List<Float> result = createFloatStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect() {
        FloatStream stream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        List<Float> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1.0f, 2.0f, 3.0f), collectedList);
    }

    @Test
    public void testCollect_SequentialFallback() {
        List<Float> result = createSingleElementFloatStream(3.0f).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(1, result.size());
        assertEquals(3.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).anyMatch(f -> f == 13.0f));
        assertFalse(createFloatStream(TEST_ARRAY).anyMatch(f -> f == 100.0f));
        assertFalse(createFloatStream(new float[] {}).anyMatch(f -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleElementFloatStream(5.0f).anyMatch(f -> f == 5.0f));
        assertFalse(createSingleElementFloatStream(5.0f).anyMatch(f -> f == 6.0f));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).allMatch(f -> f >= 1.0f && f <= 26.0f));
        assertFalse(createFloatStream(TEST_ARRAY).allMatch(f -> f < 26.0f));
        assertTrue(createFloatStream(new float[] {}).allMatch(f -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleElementFloatStream(5.0f).allMatch(f -> f > 0.0f));
        assertFalse(createSingleElementFloatStream(5.0f).allMatch(f -> f > 10.0f));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createFloatStream(TEST_ARRAY).noneMatch(f -> f == 100.0f));
        assertFalse(createFloatStream(TEST_ARRAY).noneMatch(f -> f == 1.0f));
        assertTrue(createFloatStream(new float[] {}).noneMatch(f -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).anyMatch(f -> f > 4.0f));
        assertFalse(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f).anyMatch(f -> f > 10.0f));

        assertTrue(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f).allMatch(f -> f >= 1.0f && f <= 3.0f));
        assertFalse(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f).allMatch(f -> f < 3.0f));

        assertTrue(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f).noneMatch(f -> f > 10.0f));
        assertFalse(createIteratorSplitStrategyFloatStream(1.0f, 2.0f, 3.0f).noneMatch(f -> f > 2.0f));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleElementFloatStream(5.0f).noneMatch(f -> f > 10.0f));
        assertFalse(createSingleElementFloatStream(5.0f).noneMatch(f -> f > 0.0f));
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
    public void testFindFirst_SequentialFallback() {
        OptionalFloat found = createSingleElementFloatStream(5.0f).findFirst(f -> f > 0.0f);
        assertTrue(found.isPresent());
        assertEquals(5.0f, found.get(), 0.0001f);

        OptionalFloat notFound = createSingleElementFloatStream(5.0f).findFirst(f -> f > 10.0f);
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
        FloatStream stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat result = stream.findAny(f -> f == 1.0f);
        assertTrue(result.isPresent());
        assertEquals(1.0f, result.get(), 0.0001f);

        stream = createFloatStream(new float[] { 4.0f, 2.0f, 1.0f, 3.0f, 1.0f });
        OptionalFloat notFound = stream.findAny(f -> f == 10.0f);
        assertFalse(notFound.isPresent());

        OptionalFloat empty = createFloatStream(new float[] {}).findAny(f -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalFloat found = createSingleElementFloatStream(3.0f).findAny(f -> f < 10.0f);
        assertTrue(found.isPresent());
        assertEquals(3.0f, found.get(), 0.0001f);
    }

    @Test
    @DisplayName("Test findAny with predicate method")
    public void testFindAnyWithPredicate() throws Exception {
        OptionalFloat result = parallelStream.findAny(f -> f > 5);

        assertTrue(result.isPresent());
        assertTrue(result.get() > 5);

        parallelStream = createFloatStream(TEST_ARRAY);
        result = parallelStream.findAny(f -> f > 30);
        assertFalse(result.isPresent());

        parallelStream = createFloatStream(new float[] { 5.0f });
        result = parallelStream.findAny(f -> f == 5.0f);
        assertTrue(result.isPresent());
        assertEquals(5.0f, result.get());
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
    public void testFindLast_SequentialFallback() {
        OptionalFloat found = createSingleElementFloatStream(8.0f).findLast(f -> f > 0.0f);
        assertTrue(found.isPresent());
        assertEquals(8.0f, found.get(), 0.0001f);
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
    public void testZipWithBinaryOperator() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f, 30.0f);
        FloatBinaryOperator zipper = (f1, f2) -> f1 + f2;
        List<Float> result = streamA.zipWith(streamB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11.0f, result.get(0), 0.0001f);
        assertEquals(22.0f, result.get(1), 0.0001f);
        assertEquals(33.0f, result.get(2), 0.0001f);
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
    @DisplayName("Test zipWith two streams with default values")
    public void testZipWithBinaryDefaults() {
        FloatStream stream2 = createFloatStream(new float[] { 10.0f, 20.0f, 30.0f });
        float[] result = parallelStream.zipWith(stream2, 0.0f, 100.0f, (a, b) -> a + b).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(11.0f, result[0]);
        assertEquals(22.0f, result[1]);
        assertEquals(33.0f, result[2]);
        assertEquals(104.0f, result[3]);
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
    public void testZipWithBinary_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).zipWith(FloatStream.of(TEST_ARRAY), (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createFloatStream(TEST_ARRAY).zipWith(FloatStream.of(TEST_ARRAY), FloatStream.of(TEST_ARRAY), (a, b, c) -> a + b + c).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        float[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createFloatStream(TEST_ARRAY).zipWith(FloatStream.of(shorter), 0.0f, -1.0f, (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        float[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createFloatStream(TEST_ARRAY).zipWith(FloatStream.of(shorter), FloatStream.of(shorter), 0.0f, -1.0f, -2.0f, (a, b, c) -> a + b + c)
                .count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        FloatStream streamA = createFloatStream(new float[] { 1.0f, 2.0f });
        FloatStream streamB = FloatStream.of(10.0f, 20.0f, 30.0f);
        float valA = 0.0f;
        float valB = -1.0f;
        FloatBinaryOperator zipper = (f1, f2) -> {
            if (f1 == valA) {
                return f2;
            }
            if (f2 == valB) {
                return f1;
            }
            return f1 + f2;
        };
        List<Float> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11.0f, result.get(0), 0.0001f);
        assertEquals(22.0f, result.get(1), 0.0001f);
        assertEquals(30.0f, result.get(2), 0.0001f);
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
    @DisplayName("Test zipWith two streams with binary operator")
    public void testZipWithBinary() {
        FloatStream stream2 = createFloatStream(new float[] { 10.0f, 20.0f, 30.0f, 40.0f, 50.0f });
        FloatStream zipped = parallelStream.zipWith(stream2, (a, b) -> a + b);
        float[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new float[] { 11.0f, 22.0f, 33.0f, 44.0f, 55.0f }, result);

        parallelStream = createFloatStream(new float[] { 1.0f, 2.0f, 3.0f });
        stream2 = createFloatStream(new float[] { 10.0f, 20.0f, 30.0f, 40.0f, 50.0f });
        zipped = parallelStream.zipWith(stream2, (a, b) -> a * b);
        assertEquals(3, zipped.count());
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
    public void testZipWith_SequentialFallback() {
        FloatStream streamA = createSingleElementFloatStream(3.0f);
        FloatStream streamB = FloatStream.of(7.0f);
        List<Float> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertEquals(1, result.size());
        assertEquals(10.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testZipWithTernary_SequentialFallback() {
        FloatStream streamA = createSingleElementFloatStream(1.0f);
        FloatStream streamB = FloatStream.of(2.0f);
        FloatStream streamC = FloatStream.of(3.0f);
        List<Float> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertEquals(1, result.size());
        assertEquals(6.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testZipWithDefaults_SequentialFallback() {
        FloatStream streamA = createSingleElementFloatStream(5.0f);
        FloatStream streamB = FloatStream.of(10.0f, 20.0f);
        List<Float> result = streamA.zipWith(streamB, 0.0f, 0.0f, (a, b) -> a + b).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(15.0f, result.get(0), 0.0001f);
        assertEquals(20.0f, result.get(1), 0.0001f);
    }

    @Test
    public void testZipWithTernaryDefaults_SequentialFallback() {
        FloatStream streamA = createSingleElementFloatStream(1.0f);
        FloatStream streamB = FloatStream.of(2.0f, 3.0f);
        FloatStream streamC = FloatStream.of(4.0f, 5.0f, 6.0f);
        List<Float> result = streamA.zipWith(streamB, streamC, 0.0f, 0.0f, 0.0f, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [6.0, 7.0, 8.0]
        assertEquals(3, result.size());
        assertEquals(6.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testZipWithBinaryDefaults_SequentialFallback_UnevenLengths() {
        List<Float> result = FloatStream.of(1F, 2F, 3F)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(FloatStream.of(10F), 0F, -1F, (a, b) -> a + b)
                .toList();

        assertEquals(3, result.size());
        assertEquals(11F, result.get(0), 0.0001F);
        assertEquals(1F, result.get(1), 0.0001F);
        assertEquals(2F, result.get(2), 0.0001F);
    }

    @Test
    public void testIsParallel() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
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
    public void testSequential_ParallelPath() {
        FloatStream parallel = createFloatStream(TEST_ARRAY);
        assertTrue(parallel.isParallel());
        FloatStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(TEST_ARRAY.length, seq.count());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayFloatStream) createFloatStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayFloatStream) createFloatStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayFloatStream) createFloatStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    @DisplayName("Test method chaining")
    public void testMethodChaining() {
        List<String> result = parallelStream.filter(f -> f > 3)
                .map(f -> f * 2)
                .flatMapToObj(f -> Stream.of("Value: " + f, "Half: " + (f / 2)))
                .sorted()
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.contains("Value: 8.0"));
        assertTrue(result.contains("Half: 4.0"));
    }

    @Test
    public void testOnClose() {
        FloatStream stream = createFloatStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        FloatStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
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
    public void testOnCloseEmptyHandler() {
        FloatStream stream = createFloatStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testBoundaryValues() {
        float[] boundaryArray = new float[] { Float.MIN_VALUE, -Float.MAX_VALUE, -1.0f, 0.0f, 1.0f, Float.MAX_VALUE };
        parallelStream = createFloatStream(boundaryArray);
        float[] result = parallelStream.sorted().toArray();
        assertEquals(6, result.length);
        assertEquals(-Float.MAX_VALUE, result[0], 0.0001f);
        assertEquals(Float.MAX_VALUE, result[5], 0.0001f);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final FloatStream source = FloatStream.of(new float[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final float[] source = { 0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals(9f, FloatStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals(9f, FloatStream.of(source).parallel(ps).reduce(-1f, (a, b) -> b));

        final List<Float> collected = FloatStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList(0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f), collected);
    }

    // ---- perf review 2026-09-26 G101 begin ----
    // G101-01: findFirst/findLast return the lowest/highest matching index for both split strategies (also over a sub-range)
    @Test
    public void testFindFirstFindLast_manyElements_bothSplitStrategies() {
        final float[] source = new float[2000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000.0f + i;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(1300.0f, FloatStream.of(source).parallel(ps).findFirst(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(2900.0f, FloatStream.of(source).parallel(ps).findLast(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(1000.0f, FloatStream.of(source).parallel(ps).findFirst(v -> v == 1000 || v == 2999).get());
            assertEquals(2999.0f, FloatStream.of(source).parallel(ps).findLast(v -> v == 1000 || v == 2999).get());
            assertEquals(1000.0f, FloatStream.of(source).parallel(ps).findFirst(v -> true).get());
            assertEquals(2999.0f, FloatStream.of(source).parallel(ps).findLast(v -> true).get());
            assertFalse(FloatStream.of(source).parallel(ps).findFirst(v -> v < 0).isPresent());
            assertFalse(FloatStream.of(source).parallel(ps).findLast(v -> v < 0).isPresent());

            assertEquals(1100.0f,
                    new ParallelArrayFloatStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> true)
                            .get());
            assertEquals(2899.0f,
                    new ParallelArrayFloatStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> true)
                            .get());
            assertFalse(
                    new ParallelArrayFloatStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> v == 1000)
                            .isPresent());
            assertFalse(
                    new ParallelArrayFloatStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> v == 2999)
                            .isPresent());
        }
    }

    // G101-01: the matching value is returned bit-for-bit (-0.0 and NaN) by both split strategies
    @Test
    public void testFindFirstFindLast_signedZeroAndNaN_bothSplitStrategies() {
        final float[] source = new float[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000.0f + i;
        }

        source[300] = -0.0f;
        source[700] = Float.NaN;

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(FloatStream.of(source).parallel(ps).findFirst(v -> v == 0).get()));
            assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(FloatStream.of(source).parallel(ps).findLast(v -> v == 0).get()));
            assertTrue(Float.isNaN(FloatStream.of(source).parallel(ps).findFirst(Float::isNaN).get()));
            assertTrue(Float.isNaN(FloatStream.of(source).parallel(ps).findLast(v -> v != v).get()));
        }
    }

    // ---- perf review 2026-09-26 G101 end ----
    // ---- deep review 2026-11-02 G107 begin ----
    // G107-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once (raw bits kept), and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final float[] specials = { Float.NaN, Float.intBitsToFloat(0x7fc00123), -0.0f, 0.0f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MAX_VALUE,
                -Float.MIN_VALUE };
        final float[] source = new float[41];
        for (int i = 0; i < source.length; i++) {
            source[i] = i % 5 == 4 ? specials[i % specials.length] : i;
        }

        final FloatFunction<float[]> mapper = v -> {
            final int k = Float.isNaN(v) || Float.isInfinite(v) || Math.abs(v) > 1000 ? 3 : (int) Math.abs(v) % 4;
            switch (k) {
                case 0:
                    return null;
                case 1:
                    return new float[0];
                case 2:
                    return new float[] { v };
                default:
                    return new float[] { v, -v, Float.NaN };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final int[] expected = bitsFloatG107(FloatStream.of(source, from, to).flatMapArray(mapper).toArray());

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final int[] actual = bitsFloatG107(
                            FloatStream.of(source, from, to).parallel(new ParallelSettings(threads, strategy, null)).flatMapArray(mapper).toArray());
                    assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        assertEquals(0, FloatStream.of(1f, 2f, 3f, 4f).parallel(4).flatMapArray(v -> v % 2 == 0 ? null : new float[0]).count());
        assertEquals(4, FloatStream.of(1f, 2f, 3f, 4f).parallel(4).flatMapArray(v -> new float[] { 7f }).filter(v -> v == 7f).count());

        final RuntimeException failure = new IllegalStateException("G107 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> FloatStream.of(source).parallel(3).flatMapArray(v -> {
            if (v == 10f) {
                throw failure;
            }

            return new float[] { v };
        }).toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }

    private static int[] bitsFloatG107(final float[] values) {
        final int[] result = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = Float.floatToRawIntBits(values[i]);
        }

        Arrays.sort(result);
        return result;
    }
    // ---- deep review 2026-11-02 G107 end ----

    private static FloatStream arrayParallel(final int threads, final float... elements) {
        return FloatStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(threads).build());
    }

    @Test
    public void testReduceWithEmptyTrailingSlice() {
        assertEquals(15f, arrayParallel(4, 1, 2, 3, 4, 5).reduce((a, b) -> a + b).get(), 0.0001f);
        assertEquals(15f, arrayParallel(4, 1, 2, 3, 4, 5).reduce(0f, (a, b) -> a + b), 0.0001f);
    }

    @Test
    public void testDropWhileAllMatching() {
        assertArrayEquals(new float[0], arrayParallel(3, 1, 2, 3, 4, 5, 6).dropWhile(x -> true).toArray());
    }

    private FloatStream createParallelFloatStream(final SplitStrategy strategy, final int threads, final float... elements) {
        return FloatStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build());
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
            // flatMap: iteratorEx(), hasNext(), nextFloat() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMap boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("float flatMap close err mode=" + mode);
                final FloatStream outer = createParallelFloatStream(strategy, 2, 1.0f, 2.0f).flatMap(v -> {
                    if (v != 1.0f) {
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
                    assertTrue(innerClosed.get(), "Child FloatStream must be closed immediately on failure for " + strategy + " mode=" + mode);
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToInt boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("float flatMapToInt close err mode=" + mode);
                final IntStream outer = createParallelFloatStream(strategy, 2, 1.0f, 2.0f).flatMapToInt(v -> {
                    if (v != 1.0f) {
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
    public void testFlatMapToLongDoubleObjCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMapToLong
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToLong boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("float flatMapToLong close err mode=" + mode);
                final LongStream outer = createParallelFloatStream(strategy, 2, 1.0f, 2.0f).flatMapToLong(v -> {
                    if (v != 1.0f) {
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

            // flatMapToDouble
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToDouble boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("float flatMapToDouble close err mode=" + mode);
                final DoubleStream outer = createParallelFloatStream(strategy, 2, 1.0f, 2.0f).flatMapToDouble(v -> {
                    if (v != 1.0f) {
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
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToObj
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("float flatMapToObj boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("float flatMapToObj close err mode=" + mode);
                final Stream<String> outer = createParallelFloatStream(strategy, 2, 1.0f, 2.0f).flatMapToObj(v -> {
                    if (v != 1.0f) {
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
        final float[] source = new float[200];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 15; iter++) {
                final FloatStream s1 = createParallelFloatStream(strategy, 4, source).flatMap(v -> FloatStream.of(v, v + 0.1f, v + 0.2f, v + 0.3f, v + 0.4f));
                final FloatIterator it1 = s1.iterator();
                assertTrue(it1.hasNext());
                it1.nextFloat();
                s1.close();
                while (it1.hasNext()) {
                    it1.nextFloat();
                }

                final IntStream s2 = createParallelFloatStream(strategy, 4, source)
                        .flatMapToInt(v -> IntStream.of((int) v, (int) v + 1, (int) v + 2, (int) v + 3));
                final IntIterator it2 = s2.iterator();
                assertTrue(it2.hasNext());
                it2.nextInt();
                s2.close();
                while (it2.hasNext()) {
                    it2.nextInt();
                }

                final LongStream s3 = createParallelFloatStream(strategy, 4, source).flatMapToLong(v -> LongStream.of((long) v, (long) v + 1, (long) v + 2));
                final LongIterator it3 = s3.iterator();
                assertTrue(it3.hasNext());
                it3.nextLong();
                s3.close();
                while (it3.hasNext()) {
                    it3.nextLong();
                }

                final DoubleStream s4 = createParallelFloatStream(strategy, 4, source).flatMapToDouble(v -> DoubleStream.of(v, v + 0.5, v + 1.0));
                final DoubleIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextDouble();
                s4.close();
                while (it4.hasNext()) {
                    it4.nextDouble();
                }

                final Stream<Float> s5 = createParallelFloatStream(strategy, 4, source).flatMapToObj(v -> Stream.of(v, v + 1f, v + 2f));
                final Iterator<Float> it5 = s5.iterator();
                assertTrue(it5.hasNext());
                it5.next();
                s5.close();
                while (it5.hasNext()) {
                    it5.next();
                }

                // flatMapArray concurrent early close + draining buffered items (regression for closeResource cur=null NPE race)
                final FloatStream s6 = createParallelFloatStream(strategy, 4, source).flatMapArray(v -> {
                    final float[] arr = new float[32];
                    Arrays.fill(arr, v);
                    return arr;
                });
                final FloatIterator it6 = s6.iterator();
                assertTrue(it6.hasNext());
                it6.nextFloat();
                s6.close();
                while (it6.hasNext()) {
                    it6.nextFloat();
                }
            }

            assertEquals(5, createParallelFloatStream(strategy, 4, source).flatMapArray(v -> new float[] { v, v + 1f }).limit(5).toArray().length);
        }
    }

    @Test
    public void testToMapAndGroupToDirectParallelPaths() {
        final float[] data = new float[20];
        for (int i = 0; i < data.length; i++) {
            data[i] = i + 1;
        }

        // toMap: SplitStrategy.ITERATOR happy path and commutative collision merge
        final Map<Integer, Float> iterMerged = createParallelFloatStream(SplitStrategy.ITERATOR, 4, data).toMap(v -> ((int) v) % 3, v -> v, Float::sum,
                HashMap::new);
        assertEquals(63.0f, iterMerged.get(0), 1e-4f);
        assertEquals(70.0f, iterMerged.get(1), 1e-4f);
        assertEquals(77.0f, iterMerged.get(2), 1e-4f);

        // toMap: SplitStrategy.ARRAY encounter-order preservation with non-commutative mergeFunction
        final Map<Integer, String> arrayOrdered = createParallelFloatStream(SplitStrategy.ARRAY, 4, data).toMap(v -> ((int) v) % 2,
                v -> String.valueOf((int) v), (a, b) -> a + "," + b, HashMap::new);
        assertEquals("1,3,5,7,9,11,13,15,17,19", arrayOrdered.get(1));
        assertEquals("2,4,6,8,10,12,14,16,18,20", arrayOrdered.get(0));

        // toMap: null key succeeds for HashMap, throws NullPointerException for ConcurrentHashMap; null mapFactory throws NPE
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<String, Float> withNullKey = createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).toMap(v -> v <= 2.0f ? null : "non-null",
                    v -> v, Float::sum, HashMap::new);
            assertEquals(3.0f, withNullKey.get(null), 1e-4f);
            assertEquals(7.0f, withNullKey.get("non-null"), 1e-4f);

            assertThrows(NullPointerException.class,
                    () -> createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).toMap(v -> (String) null, v -> v, Float::sum, ConcurrentHashMap::new));

            assertThrows(NullPointerException.class, () -> createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).toMap(v -> (int) v, v -> v,
                    Float::sum, () -> (Map<Integer, Float>) null));
        }

        // groupTo: SplitStrategy.ITERATOR happy path
        final Map<Integer, Long> iterCounts = createParallelFloatStream(SplitStrategy.ITERATOR, 4, data).groupTo(v -> ((int) v) % 2, Collectors.counting(),
                HashMap::new);
        assertEquals(10L, iterCounts.get(0));
        assertEquals(10L, iterCounts.get(1));

        // groupTo: SplitStrategy.ARRAY encounter-order preservation with distinct elements per group
        final Map<Integer, List<Float>> arrayGrouped = createParallelFloatStream(SplitStrategy.ARRAY, 4, data).groupTo(v -> ((int) v) % 2, Collectors.toList(),
                HashMap::new);
        assertEquals(Arrays.asList(1.0f, 3.0f, 5.0f, 7.0f, 9.0f, 11.0f, 13.0f, 15.0f, 17.0f, 19.0f), arrayGrouped.get(1));
        assertEquals(Arrays.asList(2.0f, 4.0f, 6.0f, 8.0f, 10.0f, 12.0f, 14.0f, 16.0f, 18.0f, 20.0f), arrayGrouped.get(0));

        // groupTo: non-IDENTITY_FINISH, nullable downstream container, null-key rejection, null mapFactory, failing accessor closes source
        final Collector<Float, Object, String> nullContainerCollector = Collector.of(() -> null, (acc, v) -> {
        }, (a, b) -> a, acc -> "ok");

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<Integer, String> finished = createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).groupTo(v -> ((int) v) % 2,
                    Collectors.collectingAndThen(Collectors.summingDouble(Float::doubleValue), sum -> "sum=" + sum.intValue()), HashMap::new);
            assertEquals("sum=4", finished.get(1));
            assertEquals("sum=6", finished.get(0));

            final Map<Integer, String> nullContainers = createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).groupTo(v -> ((int) v) % 2,
                    nullContainerCollector, HashMap::new);
            assertEquals("ok", nullContainers.get(0));
            assertEquals("ok", nullContainers.get(1));

            // (round 12, D1): a null key is permitted now (was NullPointerException).
            final List<Float> nullKeyGroup = new ArrayList<>(
                    createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).groupTo(v -> (String) null, Collectors.toList(), HashMap::new).get(null));
            java.util.Collections.sort(nullKeyGroup);
            assertEquals(Arrays.asList(1.0f, 2.0f, 3.0f, 4.0f), nullKeyGroup);

            assertThrows(NullPointerException.class, () -> createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).groupTo(v -> (int) v,
                    Collectors.toList(), () -> (Map<Integer, List<Float>>) null));

            final AtomicBoolean sourceClosed = new AtomicBoolean(false);
            final IllegalStateException accessorFailure = new IllegalStateException("downstream supplier accessor failed");
            final RuntimeException closeErr = new RuntimeException("source close err");
            final Collector<Float, List<Float>, List<Float>> failingCollector = new Collector<Float, List<Float>, List<Float>>() {
                @Override
                public Supplier<List<Float>> supplier() {
                    throw accessorFailure;
                }

                @Override
                public BiConsumer<List<Float>, Float> accumulator() {
                    return List::add;
                }

                @Override
                public BinaryOperator<List<Float>> combiner() {
                    return (a, b) -> {
                        a.addAll(b);
                        return a;
                    };
                }

                @Override
                public Function<List<Float>, List<Float>> finisher() {
                    return Function.identity();
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return Set.of(Characteristics.IDENTITY_FINISH);
                }
            };

            final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> createParallelFloatStream(strategy, 4, 1.0f, 2.0f, 3.0f, 4.0f).onClose(() -> {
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
            final FloatStream par = createFloatStream(1f, 2f, 3f);
            final FloatStream seq = par.sequential();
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
            final FloatStream par = createFloatStream(1f, 2f, 3f);
            final FloatStream seq = par.sequential();
            final IllegalArgumentException seqFailure = new IllegalArgumentException("seq close failure");
            seq.onClose(() -> {
                throw seqFailure;
            });

            assertSame(seqFailure, assertThrows(IllegalArgumentException.class, par::close));
        }

        // Both super.close() and seq.close() throw -> seq exception suppressed on primary
        {
            final FloatStream par = createFloatStream(1f, 2f, 3f);
            final FloatStream seq = par.sequential();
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

    @Test
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertFloatZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(FloatStream.of(10f, 20f), (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith
        assertFloatZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(FloatStream.of(10f, 20f), FloatStream.of(100f, 101f), (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));

        // 2-arg zipWith with defaults
        assertFloatZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(FloatStream.of(10f, 20f), 0f, 0f, (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith with defaults
        assertFloatZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(FloatStream.of(10f, 20f), FloatStream.of(100f, 101f), 0f, 0f, 0f, (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));
    }

    // Blocks the zip worker that handles the element 2 until it is released or interrupted.
    private static final class FloatZipBlocker {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);

        void blockIfSlowElement(final float a) {
            if (a == 2f) {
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
    private interface FloatZipFactory {
        FloatStream create(FloatStream source, FloatZipBlocker blocker);
    }

    private static void assertFloatZipCancelsOnEarlyClose(final FloatZipFactory factory) throws InterruptedException {
        final FloatZipBlocker blocker = new FloatZipBlocker();
        final float[] elements = { 1f, 2f };
        // cancelUncompletedThreads = true
        final FloatStream source = new ParallelArrayFloatStream(elements, 0, elements.length, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (FloatStream zipped = factory.create(source, blocker)) {
                final FloatIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextFloat();
                assertTrue(blocker.slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(blocker.interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
        } finally {
            blocker.releaseLatch.countDown();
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
        final float[] shared = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build();
        final Map<String, Callable<Object>> ops = new LinkedHashMap<>();
        final Map<String, Object> expected = new LinkedHashMap<>();

        ops.put("forEach", () -> {
            final AtomicInteger count = new AtomicInteger();
            FloatStream.of(shared).parallel(ps).forEach(v -> count.incrementAndGet());
            return count.get();
        });
        expected.put("forEach", 8);
        ops.put("reduce(identity)", () -> FloatStream.of(shared).parallel(ps).reduce(0f, Float::sum));
        expected.put("reduce(identity)", 36.0f);
        ops.put("reduce", () -> FloatStream.of(shared).parallel(ps).reduce(Float::sum).orElseThrow());
        expected.put("reduce", 36.0f);
        ops.put("collect", () -> FloatStream.of(shared).parallel(ps).collect(ArrayList<Float>::new, (list, v) -> list.add(v), ArrayList::addAll).size());
        expected.put("collect", 8);
        ops.put("anyMatch", () -> FloatStream.of(shared).parallel(ps).anyMatch(v -> v == 7));
        expected.put("anyMatch", true);
        ops.put("allMatch", () -> FloatStream.of(shared).parallel(ps).allMatch(v -> v > 0));
        expected.put("allMatch", true);
        ops.put("noneMatch", () -> FloatStream.of(shared).parallel(ps).noneMatch(v -> v > 8));
        expected.put("noneMatch", true);
        ops.put("findFirst", () -> FloatStream.of(shared).parallel(ps).findFirst(v -> v >= 3).orElseThrow());
        expected.put("findFirst", 3.0f);
        ops.put("findAny", () -> FloatStream.of(shared).parallel(ps).findAny(v -> v == 5).orElseThrow());
        expected.put("findAny", 5.0f);
        ops.put("findLast", () -> FloatStream.of(shared).parallel(ps).findLast(v -> v <= 6).orElseThrow());
        expected.put("findLast", 6.0f);
        ops.put("toMap", () -> FloatStream.of(shared).parallel(ps).toMap(v -> v, v -> v * 2).size());
        expected.put("toMap", 8);
        ops.put("groupTo", () -> new HashMap<>(FloatStream.of(shared).parallel(ps).groupTo(v -> ((int) v) % 2, Collectors.counting())));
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
     * The per-worker slices of the parallel paths must cover exactly [fromIndex, toIndex), including sub-ranges with
     * fromIndex &gt; 0, sizes not divisible by the thread count (empty trailing slices) and more threads than elements.
     * Results are compared with the sequential stream as multisets (parallel output order is unspecified).
     */
    @Test
    public void testParallelPathsOverSubRangesMatchSequential() {
        final float[] source = new float[41];

        for (int i = 0; i < source.length; i++) {
            source[i] = i * 0.5f - 7;
        }

        // sizes 40, 9, 12, 17, 2, 3
        final int[][] ranges = { { 1, 41 }, { 3, 12 }, { 5, 17 }, { 2, 19 }, { 7, 9 }, { 38, 41 } };

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (final int[] range : ranges) {
                for (final int threads : new int[] { 4, 7, 64 }) {
                    final int from = range[0];
                    final int to = range[1];
                    final String ctx = strategy + " [" + from + ", " + to + ") threads=" + threads;
                    final float[] slice = Arrays.copyOfRange(source, from, to);
                    final Supplier<FloatStream> par = () -> new ParallelArrayFloatStream(source, from, to, false, threads, strategy, null, false, null);

                    assertArrayEquals(sortedCopy(FloatStream.of(slice).filter(v -> ((int) v) % 2 == 0).toArray()),
                            sortedCopy(par.get().filter(v -> ((int) v) % 2 == 0).toArray()), "filter " + ctx);
                    assertArrayEquals(sortedCopy(FloatStream.of(slice).map(v -> v * 3).toArray()), sortedCopy(par.get().map(v -> v * 3).toArray()),
                            "map " + ctx);
                    assertArrayEquals(sortedCopy(FloatStream.of(slice).flatMap(v -> FloatStream.of(v, -v)).toArray()),
                            sortedCopy(par.get().flatMap(v -> FloatStream.of(v, -v)).toArray()), "flatMap " + ctx);
                    assertArrayEquals(sortedCopy(FloatStream.of(slice).flatMapArray(v -> new float[] { v, v + 100 }).toArray()),
                            sortedCopy(par.get().flatMapArray(v -> new float[] { v, v + 100 }).toArray()), "flatMapArray " + ctx);
                    assertEquals(FloatStream.of(slice).toMap(v -> v, v -> v * 2), par.get().toMap(v -> v, v -> v * 2), "toMap " + ctx);
                    assertEquals(sortedGroups(FloatStream.of(slice).groupTo(v -> ((int) v) % 3, Collectors.toList())),
                            sortedGroups(par.get().groupTo(v -> ((int) v) % 3, Collectors.toList())), "groupTo " + ctx);
                }
            }
        }
    }

    private static float[] sortedCopy(final float[] a) {
        final float[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static Map<Integer, List<Float>> sortedGroups(final Map<Integer, List<Float>> groups) {
        final Map<Integer, List<Float>> result = new HashMap<>();

        for (final Map.Entry<Integer, List<Float>> e : groups.entrySet()) {
            final List<Float> values = new ArrayList<>(e.getValue());
            values.sort(null);
            result.put(e.getKey(), values);
        }

        return result;
    }

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayFloatStream s = new ParallelArrayFloatStream(new float[] { 1f, 2f }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        assertArrayEquals(new float[] { 5f, 6f }, FloatStream.of(5f).parallel(4).flatMapArray(v -> new float[] { v, v + 1f }).toArray());

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> res = new ParallelArrayFloatStream(new float[] { 1f, 2f, 3f, 4f, 5f }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(v -> v == 2f ? null : (v == 4f ? new String[0] : new String[] { "a" + (int) v, "b" + (int) v }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            org.junit.jupiter.api.Assertions.assertTrue(closed.get());
        }

        assertEquals(Arrays.asList("x7", "y7"), FloatStream.of(7f).parallel(4).flatMapArrayToObj(v -> new String[] { "x" + (int) v, "y" + (int) v }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> FloatStream.of(1f, 2f, 3f).parallel(2).flatMapArrayToObj(v -> {
            if (v == 2f) {
                throw new IllegalStateException("boom");
            }
            return new String[] { String.valueOf(v) };
        }).toList());
    }
}
