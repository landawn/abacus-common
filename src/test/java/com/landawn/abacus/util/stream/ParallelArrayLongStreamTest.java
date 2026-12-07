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
import java.util.concurrent.atomic.AtomicLong;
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
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongBinaryOperator;
import com.landawn.abacus.util.function.LongConsumer;
import com.landawn.abacus.util.function.LongFunction;
import com.landawn.abacus.util.function.LongPredicate;
import com.landawn.abacus.util.function.LongTernaryOperator;
import com.landawn.abacus.util.function.LongToDoubleFunction;
import com.landawn.abacus.util.function.LongToFloatFunction;
import com.landawn.abacus.util.function.LongToIntFunction;
import com.landawn.abacus.util.function.LongUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayLongStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final long[] TEST_ARRAY = new long[] { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L, 21L, 22L,
            23L, 24L, 25L, 26L };
    private static final long[] DEFAULT_ARRAY = new long[] { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L };

    private LongStream parallelStream;

    protected LongStream createLongStream(long... elements) {
        return LongStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected LongStream createIteratorSplitStrategyLongStream(long... elements) {
        return new ParallelArrayLongStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        parallelStream = createLongStream(DEFAULT_ARRAY);
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final LongStream testStream = createLongStream(1L, 2L).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce(0L, (left, right) -> {
            if (right == 2L) {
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

    // Helper: creates a ParallelArrayLongStream with a single element so canBeSequential() returns true.
    protected LongStream createSingleElementLongStream(long value) {
        return new ParallelArrayLongStream(new long[] { value }, 0, 1, false, testMaxThreadNum, SplitStrategy.ARRAY, null, false, new ArrayList<>());
    }

    // Covers the iterator-based terminal-operation branch in ParallelArrayLongStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals(15L, createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).reduce(0L, Long::sum));

        OptionalLong reduced = createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).reduce(Long::sum);
        assertTrue(reduced.isPresent());
        assertEquals(15L, reduced.get());

        OptionalLong firstOdd = createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).findFirst(l -> (l & 1L) == 1L);
        assertTrue(firstOdd.isPresent());
        assertEquals(1L, firstOdd.get());

        OptionalLong anyOdd = createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).findAny(l -> (l & 1L) == 1L);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == 1L || anyOdd.get() == 3L || anyOdd.get() == 5L);

        OptionalLong lastOdd = createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).findLast(l -> (l & 1L) == 1L);
        assertTrue(lastOdd.isPresent());
        assertEquals(5L, lastOdd.get());

        OptionalLong notFound = createIteratorSplitStrategyLongStream(4L, 2L, 1L, 3L, 5L).findAny(l -> l > 10L);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        LongStream stream = createLongStream(TEST_ARRAY);
        LongPredicate predicate = l -> l > 13L;
        List<Long> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains(14L));
        assertFalse(result.contains(1L));
    }

    @Test
    @DisplayName("Test complex parallel operations")
    public void testComplexParallelOperations() {
        long[] result = parallelStream.filter(l -> l % 2 == 0).map(l -> l * 2).sorted().toArray();

        assertArrayEquals(new long[] { 4L, 8L, 12L, 16L, 20L }, result);

        parallelStream = createLongStream(new long[] { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L });
        long sum = parallelStream.map(l -> l * 2).reduce(0L, Long::sum);

        assertEquals(110L, sum);
    }

    @Test
    @DisplayName("Test with specific long patterns")
    public void testSpecificLongPatterns() {
        parallelStream = createLongStream(new long[] { 1L, 2L, 4L, 8L, 16L, 32L, 64L, 128L });
        long[] powersOfTwo = parallelStream.filter(l -> (l & (l - 1)) == 0).toArray();
        assertEquals(8, powersOfTwo.length);

        parallelStream = createLongStream(new long[] { 3L, 6L, 9L, 12L, 15L });
        boolean allDivisibleBy3 = parallelStream.allMatch(l -> l % 3 == 0);
        assertTrue(allDivisibleBy3);
    }

    @Test
    @DisplayName("Test edge cases")
    public void testEdgeCases() {
        parallelStream = createLongStream(new long[0]);
        assertEquals(0, parallelStream.count());

        parallelStream = createLongStream(new long[] { 42L });
        assertEquals(42L, parallelStream.first().getAsLong());

        parallelStream = createLongStream(new long[] { -5L, -3L, -1L, 0L, 1L, 3L, 5L });
        long positiveCount = parallelStream.filter(l -> l > 0).count();
        assertEquals(3, positiveCount);

        parallelStream = createLongStream(new long[] { Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE });
        assertEquals(5, parallelStream.count());
    }

    // Sequential-fallback branch tests (maxThreadNum > 1 but array has <= 1 element)

    @Test
    public void testFilter_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(5L).filter(l -> l > 3L).toList();
        assertEquals(1, result.size());
        assertEquals(5L, result.get(0));

        List<Long> empty = createSingleElementLongStream(1L).filter(l -> l > 3L).toList();
        assertEquals(0, empty.size());
    }

    @Test
    @DisplayName("Test exception handling in parallel operations")
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            parallelStream.filter(l -> {
                if (l == 5L) {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        parallelStream = createLongStream(TEST_ARRAY);
        assertThrows(RuntimeException.class, () -> {
            parallelStream.map(l -> {
                if (l == 7L) {
                    throw new RuntimeException("Test exception in map");
                }
                return l;
            }).toArray();
        });
    }

    @Test
    @DisplayName("Test parallel stream state after operations")
    public void testStreamStateAfterOperations() {
        parallelStream.count();

        assertThrows(IllegalStateException.class, () -> {
            parallelStream.filter(l -> l > 5).count();
        });
    }

    @Test
    public void testTakeWhile() {
        LongStream stream = createLongStream(TEST_ARRAY);
        LongPredicate predicate = l -> l < 4L;
        List<Long> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(3L));
        assertFalse(result.contains(4L));
    }

    @Test
    public void testTakeWhile_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(2L).takeWhile(l -> l < 5L).toList();
        assertEquals(1, result.size());
        assertEquals(2L, result.get(0));
    }

    @Test
    public void testDropWhile() {
        LongStream stream = createLongStream(TEST_ARRAY);
        LongPredicate predicate = l -> l < 4L;
        List<Long> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains(4L));
        assertFalse(result.contains(3L));
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(2L).dropWhile(l -> l < 5L).toList();
        assertEquals(0, result.size());

        List<Long> kept = createSingleElementLongStream(10L).dropWhile(l -> l < 5L).toList();
        assertEquals(1, kept.size());
        assertEquals(10L, kept.get(0));
    }

    @Test
    public void testMap() {
        LongStream stream = createLongStream(TEST_ARRAY);
        LongUnaryOperator mapper = l -> l + 1L;
        List<Long> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(2L));
        assertFalse(result.contains(1L));
    }

    @Test
    public void testMap_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(3L).map(l -> l * 2L).toList();
        assertEquals(1, result.size());
        assertEquals(6L, result.get(0));
    }

    @Test
    public void testMapToInt() {
        LongStream stream = createLongStream(new long[] { 10L, 20L, 30L });
        LongToIntFunction mapper = l -> (int) (l / 10L);
        List<Integer> result = stream.mapToInt(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testMapToInt_empty() {
        parallelStream = createLongStream(new long[] {});
        int[] result = parallelStream.mapToInt(l -> (int) l).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementLongStream(7L).mapToInt(l -> (int) l).toList();
        assertEquals(1, result.size());
        assertEquals(7, result.get(0));
    }

    @Test
    public void testMapToFloat() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        LongToFloatFunction mapper = l -> l * 0.5f;
        List<Float> result = stream.mapToFloat(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(0.5f));
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testMapToFloat_empty() {
        parallelStream = createLongStream(new long[] {});
        float[] result = parallelStream.mapToFloat(l -> (float) l).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToFloat_SequentialFallback() {
        List<Float> result = createSingleElementLongStream(4L).mapToFloat(l -> l * 0.5f).toList();
        assertEquals(1, result.size());
        assertEquals(2.0f, result.get(0), 0.0001f);
    }

    @Test
    public void testMapToDouble() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        LongToDoubleFunction mapper = l -> l * 0.5;
        List<Double> result = stream.mapToDouble(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(0.5));
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
    }

    @Test
    public void testMapToDouble_empty() {
        parallelStream = createLongStream(new long[] {});
        double[] result = parallelStream.mapToDouble(l -> (double) l).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToDouble_SequentialFallback() {
        List<Double> result = createSingleElementLongStream(3L).mapToDouble(l -> l * 2.0).toList();
        assertEquals(1, result.size());
        assertEquals(6.0, result.get(0), 0.0001);
    }

    @Test
    public void testMapToObj() {
        LongStream stream = createLongStream(TEST_ARRAY);
        LongFunction<String> mapper = l -> "Long_" + l;
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("Long_1"));
        assertTrue(result.contains("Long_26"));
    }

    @Test
    public void testMapToObj_SequentialFallback() {
        List<String> result = createSingleElementLongStream(9L).mapToObj(l -> "v" + l).toList();
        assertEquals(1, result.size());
        assertEquals("v9", result.get(0));
    }

    @Test
    public void testFlatMapLongStream() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<LongStream> mapper = l -> LongStream.of(l, l + 10L);
        List<Long> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(11L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(12L));
    }

    @Test
    public void testFlatMapLongArray() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<long[]> mapper = l -> new long[] { l, l + 10L };
        List<Long> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(11L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(12L));
    }

    @Test
    @DisplayName("Test flatmap with array method")
    public void testFlatmapArray() {
        LongStream flattened = parallelStream.flatMapArray(l -> new long[] { l, l * 2 });
        long[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createLongStream(new long[] { 1L, 2L, 3L });
        flattened = parallelStream.flatMapArray(l -> l % 2 == 0 ? new long[] { l } : new long[0]);
        assertArrayEquals(new long[] { 2L }, flattened.toArray());
    }

    // Tests covering parallel code paths with large array

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMap(l -> LongStream.of(l, l * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMapArray(l -> new long[] { l, l * 10 }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatmap(l -> Arrays.asList(l, l * 10L)).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback
        long[] r = createLongStream(new long[] { 1L, 2L }).flatmap(l -> Arrays.asList(l, l * 10L)).toArray();
        java.util.Arrays.sort(r);
        assertArrayEquals(new long[] { 1L, 2L, 10L, 20L }, r);

        // empty
        assertEquals(0, createLongStream(new long[] {}).flatmap(l -> Arrays.asList((Long) l)).count());
        assertEquals(0, createLongStream(TEST_ARRAY).flatmap(l -> java.util.Collections.<Long> emptyList()).count());
        assertEquals(0, createLongStream(TEST_ARRAY).flatmap(l -> (java.util.Collection<Long>) null).count());

        // null elements -> 0L
        long[] withNulls = createLongStream(new long[] { 1L, 2L }).flatmap(l -> Arrays.asList((Long) null, l)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new long[] { 0L, 0L, 1L, 2L }, withNulls);
    }

    @Test
    @DisplayName("Test flatMap method")
    public void testFlatMap() {
        LongStream flattened = parallelStream.flatMap(l -> LongStream.of(l, l + 10));
        long[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createLongStream(new long[] { 1L, 2L, 3L });
        flattened = parallelStream.flatMap(l -> l % 2 == 0 ? LongStream.of(l) : LongStream.empty());
        assertArrayEquals(new long[] { 2L }, flattened.toArray());
    }

    @Test
    public void testFlatMap_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(2L).flatMap(l -> LongStream.of(l, l + 1L)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2L));
        assertTrue(result.contains(3L));
    }

    @Test
    public void testFlatmapArray_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(2L).flatMapArray(l -> new long[] { l, l * 2L }).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(2L));
        assertTrue(result.contains(4L));
    }

    @Test
    public void testFlatMapToInt() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<IntStream> mapper = l -> IntStream.of((int) l, (int) (l * 2));
        List<Integer> result = stream.flatMapToInt(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(4));
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMapToInt(l -> IntStream.of((int) l)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleElementLongStream(3L).flatMapToInt(l -> IntStream.of((int) l, (int) l + 1)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(3));
        assertTrue(result.contains(4));
    }

    @Test
    public void testFlatMapToFloat() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<FloatStream> mapper = l -> FloatStream.of(l, (float) (l + 0.5));
        List<Float> result = stream.flatMapToFloat(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    public void testFlatMapToFloat_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMapToFloat(l -> FloatStream.of((float) l)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToFloat_SequentialFallback() {
        List<Float> result = createSingleElementLongStream(5L).flatMapToFloat(l -> FloatStream.of(l, l * 2.0f)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(5.0f));
        assertTrue(result.contains(10.0f));
    }

    @Test
    public void testFlatMapToDouble() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<DoubleStream> mapper = l -> DoubleStream.of(l, l + 0.5);
        List<Double> result = stream.flatMapToDouble(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMapToDouble_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMapToDouble(l -> DoubleStream.of((double) l)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToDouble_SequentialFallback() {
        List<Double> result = createSingleElementLongStream(4L).flatMapToDouble(l -> DoubleStream.of(l, l * 1.5)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(4.0));
        assertTrue(result.contains(6.0));
    }

    @Test
    public void testFlatMapToObjStream() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<Stream<String>> mapper = l -> Stream.of("A" + l, "B" + l);
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B1"));
        assertTrue(result.contains("A2"));
        assertTrue(result.contains("B2"));
    }

    @Test
    public void testFlatMapToObjCollection() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        LongFunction<Collection<String>> mapper = l -> {
            List<String> list = new ArrayList<>();
            list.add("X" + l);
            list.add("Y" + l);
            return list;
        };
        List<String> result = stream.flatmapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("X1"));
        assertTrue(result.contains("Y1"));
        assertTrue(result.contains("X2"));
        assertTrue(result.contains("Y2"));
    }

    @Test
    @DisplayName("Test flatMapToObj method")
    public void testFlatMapToObj() {
        Stream<String> flattened = parallelStream.flatMapToObj(l -> Stream.of("A" + l, "B" + l));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B10"));
    }

    @Test
    @DisplayName("Test flatmapToObj with collection method")
    public void testFlatmapToObjCollection() {
        Stream<Long> flattened = parallelStream.flatmapToObj(l -> Arrays.asList(Long.valueOf(l), Long.valueOf(l * 10)));
        List<Long> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertEquals(Long.valueOf(1L), result.get(0));
        assertEquals(Long.valueOf(100L), result.get(19));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatMapToObj(l -> Stream.of(l, l * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).flatmapToObj(l -> Arrays.asList(l, l * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleElementLongStream(1L).flatMapToObj(l -> Stream.of("A" + l, "B" + l)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B1"));
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleElementLongStream(2L).flatmapToObj(l -> java.util.Arrays.asList("X" + l, "Y" + l)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("X2"));
        assertTrue(result.contains("Y2"));
    }

    @Test
    public void testOnEach() {
        LongStream stream = createLongStream(TEST_ARRAY);
        List<Long> consumed = new ArrayList<>();
        LongConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(l -> {
        });
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleElementLongStream(7L).peek(l -> count.incrementAndGet()).forEach(l -> {
        });
        assertEquals(1, count.get());
    }

    @Test
    public void testForEach_IteratorSplitStrategy() {
        java.util.concurrent.atomic.AtomicLong sum = new java.util.concurrent.atomic.AtomicLong(0);
        createIteratorSplitStrategyLongStream(1L, 2L, 3L, 4L, 5L).forEach(l -> sum.addAndGet(l));
        assertEquals(15L, sum.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createLongStream(TEST_ARRAY).forEach(l -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach() {
        LongStream stream = createLongStream(TEST_ARRAY);
        List<Long> consumed = new ArrayList<>();
        LongConsumer action = it -> {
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
        createSingleElementLongStream(3L).forEach(l -> count.incrementAndGet());
        assertEquals(1, count.get());
    }

    @Test
    public void testForEachWithException() {
        LongStream stream = createLongStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(l -> {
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

        parallelStream.forEach(l -> {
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
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        Map<String, String> result = stream.toMap(l -> String.valueOf(l), l -> "Value_" + l, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("Value_1", result.get("1"));
        assertEquals("Value_2", result.get("2"));
        assertEquals("Value_3", result.get("3"));
    }

    @Test
    public void testToMap_ParallelPath() {
        Map<Long, Long> result = createLongStream(TEST_ARRAY).toMap(l -> l, l -> l * 2, (a, b) -> a, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Long> result = createSingleElementLongStream(5L).toMap(l -> "k" + l, l -> l, (a, b) -> a, java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals(5L, result.get("k5"));
    }

    @Test
    public void testGroupTo() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 1L, 3L, 2L });
        Map<String, List<Long>> result = stream.groupTo(l -> String.valueOf(l), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of(1L, 1L), result.get("1"));
        assertEquals(List.of(2L, 2L), result.get("2"));
        assertEquals(List.of(3L), result.get("3"));
    }

    @Test
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Long>> result = createLongStream(TEST_ARRAY).groupTo(l -> l < 14L, Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Long>> result = createSingleElementLongStream(4L).groupTo(l -> l > 3L, Collectors.toList(), java.util.HashMap::new);
        assertEquals(1, result.size());
        assertTrue(result.containsKey(true));
        assertEquals(1, result.get(true).size());
    }

    @Test
    @DisplayName("Test with large arrays")
    public void testLargeArrays() {
        long[] largeArray = new long[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i + 1L;
        }

        parallelStream = createLongStream(largeArray);

        long sum = parallelStream.reduce(0L, Long::sum);
        assertEquals(500500L, sum);

        parallelStream = createLongStream(largeArray);
        long evenCount = parallelStream.filter(l -> l % 2 == 0).count();
        assertEquals(500, evenCount);
    }

    @Test
    public void testReduce_WithIdentity_ParallelPath() {
        long result = createLongStream(TEST_ARRAY).reduce(0L, Long::sum);
        long expected = 0;
        for (long v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalLong result = createLongStream(TEST_ARRAY).reduce(Long::sum);
        assertTrue(result.isPresent());
    }

    @Test
    public void testReduceWithIdentity() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        LongBinaryOperator op = (l1, l2) -> l1 + l2;
        long result = stream.reduce(0L, op);
        assertEquals(6L, result);

        LongStream emptyStream = createLongStream(new long[] {});
        long emptyResult = emptyStream.reduce(100L, op);
        assertEquals(100L, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        LongBinaryOperator accumulator = (l1, l2) -> l1 + l2;
        OptionalLong result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals(6L, result.get());

        LongStream emptyStream = createLongStream(new long[] {});
        OptionalLong emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_WithIdentity_SequentialFallback() {
        long result = createSingleElementLongStream(7L).reduce(0L, Long::sum);
        assertEquals(7L, result);
    }

    @Test
    public void testReduce_NoIdentity_SequentialFallback() {
        OptionalLong result = createSingleElementLongStream(9L).reduce(Long::sum);
        assertTrue(result.isPresent());
        assertEquals(9L, result.get());
    }

    @Test
    @DisplayName("Test overflow scenarios")
    public void testOverflowScenarios() {
        parallelStream = createLongStream(new long[] { Long.MAX_VALUE - 1, 1L, 1L });

        assertEquals(Long.MIN_VALUE, parallelStream.reduce(0L, Long::sum));
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals(72L, createIteratorSplitStrategyLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).reduce(0L, Long::sum));

        OptionalLong reduced = createIteratorSplitStrategyLongStream(21L, 2L, 4L).reduce(Long::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27L, reduced.get());

        OptionalLong firstMatch = createIteratorSplitStrategyLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findFirst(l -> {
            if (l == 21L) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return (l & 1L) == 1L && l > 5L;
        });
        assertTrue(firstMatch.isPresent());
        assertEquals(21L, firstMatch.get());

        OptionalLong anyMatch = createIteratorSplitStrategyLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findAny(l -> (l & 1L) == 1L && l > 5L);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21L || anyMatch.get() == 7L || anyMatch.get() == 11L || anyMatch.get() == 13L);

        OptionalLong lastMatch = createIteratorSplitStrategyLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findLast(l -> {
            if (l == 13L) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return (l & 1L) == 1L && l > 5L;
        });
        assertTrue(lastMatch.isPresent());
        assertEquals(13L, lastMatch.get());
    }

    @Test
    public void testCollect() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        List<Long> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(List.of(1L, 2L, 3L), collectedList);
    }

    @Test
    public void testCollect_ParallelPath() {
        List<Long> result = createLongStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Long> result = createIteratorSplitStrategyLongStream(1L, 2L, 3L).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1L, 2L, 3L), result);
    }

    @Test
    public void testCollect_SequentialFallback() {
        List<Long> result = createSingleElementLongStream(3L).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(1, result.size());
        assertEquals(3L, result.get(0));
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createLongStream(TEST_ARRAY).anyMatch(l -> l == 13L));
        assertFalse(createLongStream(TEST_ARRAY).anyMatch(l -> l == 100L));
        assertFalse(createLongStream(new long[] {}).anyMatch(l -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleElementLongStream(5L).anyMatch(l -> l == 5L));
        assertFalse(createSingleElementLongStream(5L).anyMatch(l -> l == 6L));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createLongStream(TEST_ARRAY).allMatch(l -> l >= 1L && l <= 26L));
        assertFalse(createLongStream(TEST_ARRAY).allMatch(l -> l < 26L));
        assertTrue(createLongStream(new long[] {}).allMatch(l -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleElementLongStream(5L).allMatch(l -> l > 0L));
        assertFalse(createSingleElementLongStream(5L).allMatch(l -> l > 10L));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createLongStream(TEST_ARRAY).noneMatch(l -> l == 100L));
        assertFalse(createLongStream(TEST_ARRAY).noneMatch(l -> l == 1L));
        assertTrue(createLongStream(new long[] {}).noneMatch(l -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyLongStream(1L, 2L, 3L, 4L, 5L).anyMatch(l -> l > 4L));
        assertFalse(createIteratorSplitStrategyLongStream(1L, 2L, 3L).anyMatch(l -> l > 10L));

        assertTrue(createIteratorSplitStrategyLongStream(1L, 2L, 3L).allMatch(l -> l >= 1L && l <= 3L));
        assertFalse(createIteratorSplitStrategyLongStream(1L, 2L, 3L).allMatch(l -> l < 3L));

        assertTrue(createIteratorSplitStrategyLongStream(1L, 2L, 3L).noneMatch(l -> l > 10L));
        assertFalse(createIteratorSplitStrategyLongStream(1L, 2L, 3L).noneMatch(l -> l > 2L));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleElementLongStream(5L).noneMatch(l -> l > 10L));
        assertFalse(createSingleElementLongStream(5L).noneMatch(l -> l > 0L));
    }

    @Test
    public void testFindFirst() {
        OptionalLong result = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findFirst(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.get());

        OptionalLong notFound = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findFirst(l -> l == 10L);
        assertFalse(notFound.isPresent());

        OptionalLong empty = createLongStream(new long[] {}).findFirst(l -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindFirst_SequentialFallback() {
        OptionalLong found = createSingleElementLongStream(5L).findFirst(l -> l > 0L);
        assertTrue(found.isPresent());
        assertEquals(5L, found.get());

        OptionalLong notFound = createSingleElementLongStream(5L).findFirst(l -> l > 10L);
        assertFalse(notFound.isPresent());
    }

    @Test
    @DisplayName("Test findFirst with predicate method")
    public void testFindFirstWithPredicate() throws Exception {
        OptionalLong result = parallelStream.findFirst(l -> l > 5);

        assertTrue(result.isPresent());
        assertEquals(6L, result.getAsLong());

        parallelStream = createLongStream(TEST_ARRAY);
        result = parallelStream.findFirst(l -> l > 30);
        assertFalse(result.isPresent());

        parallelStream = createLongStream(TEST_ARRAY);
        result = parallelStream.findFirst(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.getAsLong());
    }

    @Test
    public void testFindAny() {
        OptionalLong result = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findAny(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.get());

        OptionalLong notFound = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findAny(l -> l == 10L);
        assertFalse(notFound.isPresent());

        OptionalLong empty = createLongStream(new long[] {}).findAny(l -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalLong found = createSingleElementLongStream(3L).findAny(l -> l < 10L);
        assertTrue(found.isPresent());
        assertEquals(3L, found.get());
    }

    @Test
    @DisplayName("Test findAny with predicate method")
    public void testFindAnyWithPredicate() throws Exception {
        OptionalLong result = parallelStream.findAny(l -> l > 5);

        assertTrue(result.isPresent());
        assertTrue(result.getAsLong() > 5);

        parallelStream = createLongStream(TEST_ARRAY);
        result = parallelStream.findAny(l -> l > 30);
        assertFalse(result.isPresent());

        parallelStream = createLongStream(new long[] { 5L });
        result = parallelStream.findAny(l -> l == 5L);
        assertTrue(result.isPresent());
        assertEquals(5L, result.getAsLong());
    }

    @Test
    public void testFindLast() {
        OptionalLong result = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findLast(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.get());

        OptionalLong notFound = createLongStream(new long[] { 4L, 2L, 1L, 3L, 1L }).findLast(l -> l == 10L);
        assertFalse(notFound.isPresent());

        OptionalLong empty = createLongStream(new long[] {}).findLast(l -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindLast_SequentialFallback() {
        OptionalLong found = createSingleElementLongStream(8L).findLast(l -> l > 0L);
        assertTrue(found.isPresent());
        assertEquals(8L, found.get());
    }

    @Test
    @DisplayName("Test findLast with predicate method")
    public void testFindLastWithPredicate() throws Exception {
        OptionalLong result = parallelStream.findLast(l -> l < 5);

        assertTrue(result.isPresent());
        assertEquals(4L, result.getAsLong());

        parallelStream = createLongStream(TEST_ARRAY);
        result = parallelStream.findLast(l -> l > 30);
        assertFalse(result.isPresent());

        parallelStream = createLongStream(TEST_ARRAY);
        result = parallelStream.findLast(l -> l == 10L);
        assertTrue(result.isPresent());
        assertEquals(10L, result.getAsLong());
    }

    @Test
    public void testZipWithBinaryOperator() {
        LongStream streamA = createLongStream(new long[] { 1L, 2L, 3L });
        LongStream streamB = LongStream.of(10L, 20L, 30L);
        LongBinaryOperator zipper = (l1, l2) -> l1 + l2;
        List<Long> result = streamA.zipWith(streamB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11L, result.get(0));
        assertEquals(22L, result.get(1));
        assertEquals(33L, result.get(2));
    }

    @Test
    public void testZipWithTernaryOperator() {
        LongStream streamA = createLongStream(new long[] { 1L, 2L });
        LongStream streamB = LongStream.of(10L, 20L);
        LongStream streamC = LongStream.of(100L, 101L);
        LongTernaryOperator zipper = (l1, l2, l3) -> l1 + l2 + l3;
        List<Long> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(1L + 10L + 100L, result.get(0));
        assertEquals(2L + 20L + 101L, result.get(1));
    }

    @Test
    @DisplayName("Test zipWith two streams with default values")
    public void testZipWithBinaryDefaults() {
        LongStream stream2 = createLongStream(new long[] { 10L, 20L, 30L });
        long[] result = parallelStream.zipWith(stream2, 0L, 100L, (a, b) -> a + b).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(11L, result[0]);
        assertEquals(22L, result[1]);
        assertEquals(33L, result[2]);
        assertEquals(104L, result[3]);
    }

    @Test
    @DisplayName("Test zipWith three streams with default values")
    public void testZipWithTernaryDefaults() {
        LongStream stream2 = createLongStream(new long[] { 10L, 20L });
        LongStream stream3 = createLongStream(new long[] { 1L, 2L, 3L, 4L });
        long[] result = parallelStream.zipWith(stream2, stream3, 0L, 0L, 1L, (a, b, c) -> a + b + c).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(6L, result[0]);
        assertEquals(6L, result[1]);
        assertEquals(24L, result[9]);
    }

    @Test
    public void testZipWithBinary_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).zipWith(LongStream.of(TEST_ARRAY), (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createLongStream(TEST_ARRAY).zipWith(LongStream.of(TEST_ARRAY), LongStream.of(TEST_ARRAY), (a, b, c) -> a + b + c).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        long[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createLongStream(TEST_ARRAY).zipWith(LongStream.of(shorter), 0L, -1L, (a, b) -> a + b).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        long[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createLongStream(TEST_ARRAY).zipWith(LongStream.of(shorter), LongStream.of(shorter), 0L, -1L, -2L, (a, b, c) -> a + b + c).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        LongStream streamA = createLongStream(new long[] { 1L, 2L });
        LongStream streamB = LongStream.of(10L, 20L, 30L);
        long valA = 0L;
        long valB = -1L;
        LongBinaryOperator zipper = (l1, l2) -> {
            return l1 + l2;
        };
        List<Long> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11L, result.get(0));
        assertEquals(22L, result.get(1));
        assertEquals(30L, result.get(2));
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        LongStream streamA = createLongStream(new long[] { 1L });
        LongStream streamB = LongStream.of(10L, 20L);
        LongStream streamC = LongStream.of(100L, 101L, 102L);
        long valA = 0L;
        long valB = -1L;
        long valC = -2L;
        LongTernaryOperator zipper = (l1, l2, l3) -> {
            return l1 + l2 + l3;
        };
        // A padded parallel zip runs in parallel even for a 0/1-element receiver (its length is the longest input), so
        // its output order is not guaranteed: compare the elements only.
        final long[] result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).toArray();
        assertHaveSameElements(new long[] { 1L + 10L + 100L, 0L + 20L + 101L, 0L + -1L + 102L }, result);
    }

    @Test
    @DisplayName("Test zipWith two streams with binary operator")
    public void testZipWithBinary() {
        LongStream stream2 = createLongStream(new long[] { 10L, 20L, 30L, 40L, 50L });
        LongStream zipped = parallelStream.zipWith(stream2, (a, b) -> a + b);
        long[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new long[] { 11L, 22L, 33L, 44L, 55L }, result);

        parallelStream = createLongStream(new long[] { 1L, 2L, 3L });
        stream2 = createLongStream(new long[] { 10L, 20L, 30L, 40L, 50L });
        zipped = parallelStream.zipWith(stream2, (a, b) -> a * b);
        assertEquals(3, zipped.count());
    }

    @Test
    @DisplayName("Test zipWith three streams with ternary operator")
    public void testZipWithTernary() {
        LongStream stream2 = createLongStream(new long[] { 10L, 20L, 30L, 40L, 50L });
        LongStream stream3 = createLongStream(new long[] { 100L, 100L, 100L, 100L, 100L });
        LongStream zipped = parallelStream.zipWith(stream2, stream3, (a, b, c) -> (a + b) * c / 100);
        long[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new long[] { 11L, 22L, 33L, 44L, 55L }, result);
    }

    @Test
    public void testZipWith_SequentialFallback() {
        LongStream streamA = createSingleElementLongStream(3L);
        LongStream streamB = LongStream.of(7L);
        List<Long> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertEquals(1, result.size());
        assertEquals(10L, result.get(0));
    }

    @Test
    public void testZipWithTernary_SequentialFallback() {
        LongStream streamA = createSingleElementLongStream(1L);
        LongStream streamB = LongStream.of(2L);
        LongStream streamC = LongStream.of(3L);
        List<Long> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertEquals(1, result.size());
        assertEquals(6L, result.get(0));
    }

    @Test
    public void testZipWithDefaults_SequentialFallback() {
        LongStream streamA = createSingleElementLongStream(5L);
        LongStream streamB = LongStream.of(10L, 20L);
        List<Long> result = streamA.zipWith(streamB, 0L, 0L, (a, b) -> a + b).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(15L, result.get(0));
        assertEquals(20L, result.get(1));
    }

    @Test
    public void testZipWithTernaryDefaults_SequentialFallback() {
        LongStream streamA = createSingleElementLongStream(1L);
        LongStream streamB = LongStream.of(2L, 3L);
        LongStream streamC = LongStream.of(4L, 5L, 6L);
        List<Long> result = streamA.zipWith(streamB, streamC, 0L, 0L, 0L, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [6, 7, 8]
        assertEquals(3, result.size());
        assertEquals(6L, result.get(0));
    }

    @Test
    public void testZipWithBinaryDefaults_SequentialFallback_UnevenLengths() {
        List<Long> result = LongStream.of(1L, 2L, 3L)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(LongStream.of(10L), 0L, -1L, Long::sum)
                .toList();

        assertEquals(Arrays.asList(11L, 1L, 2L), result);
    }

    @Test
    public void testIsParallel() {
        LongStream stream = createLongStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
    }

    @Test
    public void testSequential() {
        LongStream parallelStream = createLongStream(TEST_ARRAY);
        LongStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Long> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        for (int i = 0; i < TEST_ARRAY.length; i++) {
            assertEquals(TEST_ARRAY[i], result.get(i));
        }
        parallelStream.close();
        sequentialStream.close();
    }

    @Test
    public void testSequential_ParallelPath() {
        LongStream parallel = createLongStream(TEST_ARRAY);
        assertTrue(parallel.isParallel());
        LongStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(TEST_ARRAY.length, seq.count());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayLongStream) createLongStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayLongStream) createLongStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayLongStream) createLongStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    @DisplayName("Test method chaining")
    public void testMethodChaining() {
        List<String> result = parallelStream.filter(l -> l > 3)
                .map(l -> l * 2)
                .flatMapToObj(l -> Stream.of("Value: " + l, "Half: " + (l / 2)))
                .sorted()
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.contains("Value: 8"));
        assertTrue(result.contains("Half: 4"));
    }

    @Test
    public void testOnClose() {
        LongStream stream = createLongStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        LongStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        LongStream stream = createLongStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        LongStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testOnCloseEmptyHandler() {
        LongStream stream = createLongStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testBoundaryValues() {
        long[] boundaryArray = new long[] { Long.MIN_VALUE, Long.MIN_VALUE + 1, -1L, 0L, 1L, Long.MAX_VALUE - 1, Long.MAX_VALUE };
        parallelStream = createLongStream(boundaryArray);
        long[] result = parallelStream.sorted().toArray();
        assertEquals(7, result.length);
        assertEquals(Long.MIN_VALUE, result[0]);
        assertEquals(Long.MAX_VALUE, result[6]);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final LongStream source = LongStream.of(new long[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final long[] source = { 0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals(9L, LongStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals(9L, LongStream.of(source).parallel(ps).reduce(-1L, (a, b) -> b));

        final List<Long> collected = LongStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), collected);
    }

    // ---- perf review 2026-09-26 G101 begin ----
    // G101-01: findFirst/findLast return the lowest/highest matching index for both split strategies (also over a sub-range)
    @Test
    public void testFindFirstFindLast_manyElements_bothSplitStrategies() {
        final long[] source = new long[2000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000L + i;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(1300L, LongStream.of(source).parallel(ps).findFirst(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(2900L, LongStream.of(source).parallel(ps).findLast(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(1000L, LongStream.of(source).parallel(ps).findFirst(v -> v == 1000 || v == 2999).get());
            assertEquals(2999L, LongStream.of(source).parallel(ps).findLast(v -> v == 1000 || v == 2999).get());
            assertEquals(1000L, LongStream.of(source).parallel(ps).findFirst(v -> true).get());
            assertEquals(2999L, LongStream.of(source).parallel(ps).findLast(v -> true).get());
            assertFalse(LongStream.of(source).parallel(ps).findFirst(v -> v < 0).isPresent());
            assertFalse(LongStream.of(source).parallel(ps).findLast(v -> v < 0).isPresent());

            assertEquals(1100L,
                    new ParallelArrayLongStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> true)
                            .get());
            assertEquals(2899L,
                    new ParallelArrayLongStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> true)
                            .get());
            assertFalse(
                    new ParallelArrayLongStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> v == 1000)
                            .isPresent());
            assertFalse(
                    new ParallelArrayLongStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> v == 2999)
                            .isPresent());
        }
    }

    // ---- perf review 2026-09-26 G101 end ----
    // ---- deep review 2026-11-02 G120 begin ----
    // G120-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final long[] source = new long[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = i % 26 + 3L;
        }

        final java.util.function.LongFunction<long[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new long[0];
                case 2:
                    return new long[] { v };
                default:
                    return new long[] { v, (v + 100), -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final long[] expected = LongStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 38 : 32, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final long[] actual = new ParallelArrayLongStream(source, from, to, false, threads, strategy, null, false, new ArrayList<>())
                            .flatMapArray(mapper)
                            .toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final long[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelArrayLongStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new long[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { 7, 7, 7, 7 },
                new ParallelArrayLongStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>()).flatMapArray(v -> new long[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelArrayLongStream(source, 0, source.length, false, 3, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new long[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static LongStream arrayParallel(final int threads, final long... elements) {
        return LongStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(threads).build());
    }

    @Test
    public void testReduceWithEmptyTrailingSlice() {
        // 5 elements over 4 threads: slice size 2, so the 4th slice is empty
        assertEquals(15L, arrayParallel(4, 1, 2, 3, 4, 5).reduce(Long::sum).get());
        assertEquals(15L, arrayParallel(4, 1, 2, 3, 4, 5).reduce(0L, Long::sum));
    }

    @Test
    public void testDropWhileAllMatching() {
        assertArrayEquals(new long[0], arrayParallel(3, 1, 2, 3, 4, 5, 6).dropWhile(x -> true).toArray());
    }

    private LongStream createParallelLongStream(final SplitStrategy strategy, final int threads, final long... elements) {
        return LongStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build());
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
            // flatMap: iteratorEx(), hasNext(), nextLong() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMap boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("long flatMap close err mode=" + mode);
                final LongStream outer = createParallelLongStream(strategy, 2, 1L, 2L).flatMap(v -> {
                    if (v != 1L) {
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
                    assertTrue(innerClosed.get(), "Child LongStream must be closed immediately on failure for " + strategy + " mode=" + mode);
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt() failures close child immediately and suppress secondary close errors
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMapToInt boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("long flatMapToInt close err mode=" + mode);
                final IntStream outer = createParallelLongStream(strategy, 2, 1L, 2L).flatMapToInt(v -> {
                    if (v != 1L) {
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
    public void testFlatMapToFloatDoubleObjCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMapToFloat
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMapToFloat boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("long flatMapToFloat close err mode=" + mode);
                final FloatStream outer = createParallelLongStream(strategy, 2, 1L, 2L).flatMapToFloat(v -> {
                    if (v != 1L) {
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

            // flatMapToDouble
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMapToDouble boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("long flatMapToDouble close err mode=" + mode);
                final DoubleStream outer = createParallelLongStream(strategy, 2, 1L, 2L).flatMapToDouble(v -> {
                    if (v != 1L) {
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
                final IllegalStateException primary = new IllegalStateException("long flatMapToObj boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("long flatMapToObj close err mode=" + mode);
                final Stream<String> outer = createParallelLongStream(strategy, 2, 1L, 2L).flatMapToObj(v -> {
                    if (v != 1L) {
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
        final long[] source = new long[200];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1L;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 15; iter++) {
                final LongStream s1 = createParallelLongStream(strategy, 4, source).flatMap(v -> LongStream.of(v, v + 1, v + 2, v + 3));
                final LongIterator it1 = s1.iterator();
                assertTrue(it1.hasNext());
                it1.nextLong();
                s1.close();
                while (it1.hasNext()) {
                    it1.nextLong();
                }

                final IntStream s2 = createParallelLongStream(strategy, 4, source)
                        .flatMapToInt(v -> IntStream.of((int) v, (int) v + 1, (int) v + 2, (int) v + 3));
                final IntIterator it2 = s2.iterator();
                assertTrue(it2.hasNext());
                it2.nextInt();
                s2.close();
                while (it2.hasNext()) {
                    it2.nextInt();
                }

                final FloatStream s3 = createParallelLongStream(strategy, 4, source).flatMapToFloat(v -> FloatStream.of(v, v + 0.5f, v + 1.0f));
                final FloatIterator it3 = s3.iterator();
                assertTrue(it3.hasNext());
                it3.nextFloat();
                s3.close();
                while (it3.hasNext()) {
                    it3.nextFloat();
                }

                final DoubleStream s4 = createParallelLongStream(strategy, 4, source).flatMapToDouble(v -> DoubleStream.of(v, v + 0.5, v + 1.0));
                final DoubleIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextDouble();
                s4.close();
                while (it4.hasNext()) {
                    it4.nextDouble();
                }

                final Stream<Long> s5 = createParallelLongStream(strategy, 4, source).flatMapToObj(v -> Stream.of(v, v + 1L, v + 2L));
                final Iterator<Long> it5 = s5.iterator();
                assertTrue(it5.hasNext());
                it5.next();
                s5.close();
                while (it5.hasNext()) {
                    it5.next();
                }

                // flatMapArray concurrent early close + draining buffered items (regression for closeResource cur=null NPE race)
                final LongStream s6 = createParallelLongStream(strategy, 4, source).flatMapArray(v -> {
                    final long[] arr = new long[32];
                    Arrays.fill(arr, v);
                    return arr;
                });
                final LongIterator it6 = s6.iterator();
                assertTrue(it6.hasNext());
                it6.nextLong();
                s6.close();
                while (it6.hasNext()) {
                    it6.nextLong();
                }
            }

            assertEquals(5, createParallelLongStream(strategy, 4, source).flatMapArray(v -> new long[] { v, v + 1L }).limit(5).toArray().length);
        }
    }

    @Test
    public void testToMapAndGroupToDirectParallelPaths() {
        final long[] data = new long[20];
        for (int i = 0; i < data.length; i++) {
            data[i] = i + 1L;
        }

        // toMap: SplitStrategy.ITERATOR happy path and commutative collision merge
        final Map<Long, Long> iterMerged = createParallelLongStream(SplitStrategy.ITERATOR, 4, data).toMap(v -> v % 3L, v -> v, Long::sum, HashMap::new);
        assertEquals(63L, iterMerged.get(0L));
        assertEquals(70L, iterMerged.get(1L));
        assertEquals(77L, iterMerged.get(2L));

        // toMap: SplitStrategy.ARRAY encounter-order preservation with non-commutative mergeFunction
        final Map<Long, String> arrayOrdered = createParallelLongStream(SplitStrategy.ARRAY, 4, data).toMap(v -> v % 2L, String::valueOf, (a, b) -> a + "," + b,
                HashMap::new);
        assertEquals("1,3,5,7,9,11,13,15,17,19", arrayOrdered.get(1L));
        assertEquals("2,4,6,8,10,12,14,16,18,20", arrayOrdered.get(0L));

        // toMap: null key succeeds for HashMap, throws NullPointerException for ConcurrentHashMap; null mapFactory throws NPE
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<String, Long> withNullKey = createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).toMap(v -> v <= 2L ? null : "non-null", v -> v,
                    Long::sum, HashMap::new);
            assertEquals(3L, withNullKey.get(null));
            assertEquals(7L, withNullKey.get("non-null"));

            assertThrows(NullPointerException.class,
                    () -> createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).toMap(v -> (String) null, v -> v, Long::sum, ConcurrentHashMap::new));

            assertThrows(NullPointerException.class,
                    () -> createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).toMap(v -> v, v -> v, Long::sum, () -> (Map<Long, Long>) null));
        }

        // groupTo: SplitStrategy.ITERATOR happy path
        final Map<Long, Long> iterCounts = createParallelLongStream(SplitStrategy.ITERATOR, 4, data).groupTo(v -> v % 2L, Collectors.counting(), HashMap::new);
        assertEquals(10L, iterCounts.get(0L));
        assertEquals(10L, iterCounts.get(1L));

        // groupTo: SplitStrategy.ARRAY encounter-order preservation with distinct elements per group
        final Map<Long, List<Long>> arrayGrouped = createParallelLongStream(SplitStrategy.ARRAY, 4, data).groupTo(v -> v % 2L, Collectors.toList(),
                HashMap::new);
        assertEquals(Arrays.asList(1L, 3L, 5L, 7L, 9L, 11L, 13L, 15L, 17L, 19L), arrayGrouped.get(1L));
        assertEquals(Arrays.asList(2L, 4L, 6L, 8L, 10L, 12L, 14L, 16L, 18L, 20L), arrayGrouped.get(0L));

        // groupTo: non-IDENTITY_FINISH, nullable downstream container, null-key rejection, null mapFactory, failing accessor closes source
        final Collector<Long, Object, String> nullContainerCollector = Collector.of(() -> null, (acc, v) -> {
        }, (a, b) -> a, acc -> "ok");

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<Long, String> finished = createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).groupTo(v -> v % 2L,
                    Collectors.collectingAndThen(Collectors.summingLong(Long::longValue), sum -> "sum=" + sum), HashMap::new);
            assertEquals("sum=4", finished.get(1L));
            assertEquals("sum=6", finished.get(0L));

            final Map<Long, String> nullContainers = createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).groupTo(v -> v % 2L, nullContainerCollector,
                    HashMap::new);
            assertEquals("ok", nullContainers.get(0L));
            assertEquals("ok", nullContainers.get(1L));

            // (round 12, D1): a null key is permitted now (was NullPointerException).
            final List<Long> nullKeyGroup = new ArrayList<>(
                    createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).groupTo(v -> (String) null, Collectors.toList(), HashMap::new).get(null));
            java.util.Collections.sort(nullKeyGroup);
            assertEquals(Arrays.asList(1L, 2L, 3L, 4L), nullKeyGroup);

            assertThrows(NullPointerException.class,
                    () -> createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).groupTo(v -> v, Collectors.toList(), () -> (Map<Long, List<Long>>) null));

            final AtomicBoolean sourceClosed = new AtomicBoolean(false);
            final IllegalStateException accessorFailure = new IllegalStateException("downstream supplier accessor failed");
            final RuntimeException closeErr = new RuntimeException("source close err");
            final Collector<Long, List<Long>, List<Long>> failingCollector = new Collector<Long, List<Long>, List<Long>>() {
                @Override
                public Supplier<List<Long>> supplier() {
                    throw accessorFailure;
                }

                @Override
                public BiConsumer<List<Long>, Long> accumulator() {
                    return List::add;
                }

                @Override
                public BinaryOperator<List<Long>> combiner() {
                    return (a, b) -> {
                        a.addAll(b);
                        return a;
                    };
                }

                @Override
                public Function<List<Long>, List<Long>> finisher() {
                    return Function.identity();
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return Set.of(Characteristics.IDENTITY_FINISH);
                }
            };

            final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> createParallelLongStream(strategy, 4, 1L, 2L, 3L, 4L).onClose(() -> {
                        sourceClosed.set(true);
                        throw closeErr;
                    }).groupTo(v -> v, failingCollector, HashMap::new));
            assertSame(accessorFailure, thrown);
            assertTrue(sourceClosed.get());
            assertContainsSuppressed(thrown, closeErr);
        }
    }

    @Test
    public void testClosePropagatesToSequentialViewAndSuppressesExceptions() {
        // 1. Happy-path close propagation from parallel stream to cached sequential view
        final AtomicBoolean parClosed = new AtomicBoolean(false);
        final AtomicBoolean seqClosed = new AtomicBoolean(false);
        final LongStream par = createParallelLongStream(SplitStrategy.ARRAY, 2, 1L, 2L, 3L).onClose(() -> parClosed.set(true));
        final LongStream seq = par.sequential().onClose(() -> seqClosed.set(true));
        par.close();
        assertTrue(parClosed.get());
        assertTrue(seqClosed.get());
        assertThrows(IllegalStateException.class, seq::count);
        assertThrows(IllegalStateException.class, par::sequential);

        // 2. Both super.close() and seq.close() throw distinct exceptions -> primary thrown with seq exception suppressed
        final AtomicBoolean parClosed2 = new AtomicBoolean(false);
        final AtomicBoolean seqClosed2 = new AtomicBoolean(false);
        final IllegalStateException primary = new IllegalStateException("parallel close failure");
        final RuntimeException secondary = new RuntimeException("sequential close failure");
        final LongStream par2 = createParallelLongStream(SplitStrategy.ARRAY, 2, 1L, 2L, 3L).onClose(() -> {
            parClosed2.set(true);
            throw primary;
        });
        final LongStream seq2 = par2.sequential().onClose(() -> {
            seqClosed2.set(true);
            throw secondary;
        });
        final IllegalStateException thrown = assertThrows(IllegalStateException.class, par2::close);
        assertSame(primary, thrown);
        assertTrue(parClosed2.get());
        assertTrue(seqClosed2.get());
        assertContainsSuppressed(thrown, secondary);
        assertThrows(IllegalStateException.class, seq2::count);

        // 3. Only seq.close() throws -> seq exception propagates cleanly
        final RuntimeException seqOnlyErr = new RuntimeException("seq-only close failure");
        final LongStream par3 = createParallelLongStream(SplitStrategy.ITERATOR, 2, 1L, 2L, 3L);
        final LongStream seq3 = par3.sequential().onClose(() -> {
            throw seqOnlyErr;
        });
        final RuntimeException thrownSeqOnly = assertThrows(RuntimeException.class, par3::close);
        assertSame(seqOnlyErr, thrownSeqOnly);
        assertThrows(IllegalStateException.class, seq3::count);

        // 4. Both throw the same exception instance -> no self-suppression IllegalArgumentException
        final IllegalStateException sharedErr = new IllegalStateException("shared close failure");
        final LongStream par4 = createParallelLongStream(SplitStrategy.ARRAY, 2, 1L, 2L, 3L).onClose(() -> {
            throw sharedErr;
        });
        final LongStream seq4 = par4.sequential().onClose(() -> {
            throw sharedErr;
        });
        final IllegalStateException thrownShared = assertThrows(IllegalStateException.class, par4::close);
        assertSame(sharedErr, thrownShared);
        assertEquals(0, thrownShared.getSuppressed().length);
        assertThrows(IllegalStateException.class, seq4::count);
    }

    @Test
    public void testFlatMapIteratorExFailureClosesMappedStreamAndPropagates() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicInteger closedCount = new AtomicInteger();
            final IllegalStateException boom = new IllegalStateException("iteratorEx failure");

            final IntStream failing = createParallelLongStream(strategy, 2, 1L, 2L, 3L, 4L).flatMapToInt(v -> {
                if (v == 2L) {
                    return new ArrayIntStream(new int[] { 20 }) {
                        @Override
                        IntIteratorEx iteratorEx() {
                            throw boom;
                        }
                    }.onClose(closedCount::incrementAndGet);
                }
                return IntStream.of((int) v);
            });

            final RuntimeException thrown = assertThrows(RuntimeException.class, failing::toArray);
            assertSame(boom, thrown);
            assertEquals(1, closedCount.get(), "mapped stream must be closed when iteratorEx() throws");
        }
    }

    /**
     * {@link SplitStrategy#ITERATOR} terminal operations synchronize on a per-operation cursor, never on the
     * caller-visible backing array: they must complete while the caller holds the array's monitor. The caller (this
     * test thread) holds {@code synchronized (shared)} for the whole check, so a worker that locks the array blocks
     * deterministically and the operation times out.
     */
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testIteratorSplitTerminalOpsDoNotLockBackingArray() throws Exception {
        final long[] shared = { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L };
        final ExecutorService pool = Executors.newSingleThreadExecutor();

        try {
            synchronized (shared) {
                assertEquals(36L, (long) callUnlocked(pool, "forEach", () -> {
                    final AtomicLong sum = new AtomicLong();
                    iteratorSplitOver(shared).forEach(sum::addAndGet);
                    return sum.get();
                }));
                assertEquals(36L, (long) callUnlocked(pool, "reduce(identity, op)", () -> iteratorSplitOver(shared).reduce(0L, Long::sum)));
                assertEquals(OptionalLong.of(36L), callUnlocked(pool, "reduce(op)", () -> iteratorSplitOver(shared).reduce(Long::sum)));
                assertEquals(OptionalLong.of(3L), callUnlocked(pool, "findFirst", () -> iteratorSplitOver(shared).findFirst(x -> x > 2L)));
                assertEquals(OptionalLong.of(8L), callUnlocked(pool, "findLast", () -> iteratorSplitOver(shared).findLast(x -> x > 2L)));
                assertTrue(callUnlocked(pool, "findAny", () -> iteratorSplitOver(shared).findAny(x -> x > 2L)).isPresent());
                assertTrue(callUnlocked(pool, "anyMatch", () -> iteratorSplitOver(shared).anyMatch(x -> x == 7L)));
                assertTrue(callUnlocked(pool, "allMatch", () -> iteratorSplitOver(shared).allMatch(x -> x > 0L)));
                assertTrue(callUnlocked(pool, "noneMatch", () -> iteratorSplitOver(shared).noneMatch(x -> x > 8L)));
                assertEquals(8, (int) callUnlocked(pool, "collect",
                        () -> iteratorSplitOver(shared).collect(ArrayList<Long>::new, (list, v) -> list.add(v), ArrayList::addAll).size()));
                final Map<Long, Long> sums = callUnlocked(pool, "toMap", () -> iteratorSplitOver(shared).toMap(x -> x % 2L, x -> x, Long::sum, HashMap::new));
                assertEquals(20L, sums.get(0L));
                assertEquals(16L, sums.get(1L));
                final Map<Long, Long> counts = callUnlocked(pool, "groupTo",
                        () -> iteratorSplitOver(shared).groupTo(x -> x % 2L, Collectors.counting(), HashMap::new));
                assertEquals(4L, counts.get(0L));
                assertEquals(4L, counts.get(1L));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static LongStream iteratorSplitOver(final long[] shared) {
        return new ParallelArrayLongStream(shared, 0, shared.length, false, 2, SplitStrategy.ITERATOR, null, false, null);
    }

    private static <T> T callUnlocked(final ExecutorService pool, final String op, final Callable<T> call) throws Exception {
        final Future<T> future = pool.submit(call);

        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (final TimeoutException e) {
            throw new AssertionError(op + " blocked while the caller holds the backing array's monitor", e);
        }
    }

    /**
     * Every {@code zipWith} overload forwards this stream's {@code cancelUncompletedThreads} to
     * {@code Stream.parallelZip}: closing the zipped stream early must interrupt a blocked zip worker.
     */
    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertLongZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(LongStream.of(10L, 20L), (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith
        assertLongZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(LongStream.of(10L, 20L), LongStream.of(100L, 101L), (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));

        // 2-arg zipWith with defaults
        assertLongZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(LongStream.of(10L, 20L), 0L, 0L, (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith with defaults
        assertLongZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(LongStream.of(10L, 20L), LongStream.of(100L, 101L), 0L, 0L, 0L, (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));
    }

    /**
     * Blocks the zip worker that handles the element 2 until it is released or interrupted.
     */
    private static final class LongZipBlocker {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);

        void blockIfSlowElement(final long a) {
            if (a == 2L) {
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
    private interface LongZipFactory {
        LongStream create(LongStream source, LongZipBlocker blocker);
    }

    private static void assertLongZipCancelsOnEarlyClose(final LongZipFactory factory) throws InterruptedException {
        final LongZipBlocker blocker = new LongZipBlocker();
        final long[] elements = { 1L, 2L };
        // cancelUncompletedThreads = true
        final LongStream source = new ParallelArrayLongStream(elements, 0, elements.length, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (LongStream zipped = factory.create(source, blocker)) {
                final LongIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextLong();
                assertTrue(blocker.slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(blocker.interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
        } finally {
            blocker.releaseLatch.countDown();
        }
    }

    /**
     * {@link SplitStrategy#ARRAY} slices: a sub-range starting after index 0, sizes that do not divide evenly by the
     * thread count (empty trailing slices) and more threads than elements must still process every element of the
     * range exactly once, for intermediate operations (compared as multisets) and for toMap/groupTo.
     */
    @Test
    public void testArraySplitUnevenSlicesAndSubRangesMatchSequential() {
        final long[] source = new long[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (i * 7L % 23L) + (1L << 40);
        }

        final int[][] ranges = { { 0, 37 }, { 1, 37 }, { 5, 15 }, { 3, 6 }, { 2, 4 }, { 10, 11 }, { 4, 4 } };

        for (final int threads : new int[] { 2, 3, 4, 7, 9, 64 }) {
            for (final int[] range : ranges) {
                final int from = range[0];
                final int to = range[1];
                final String tag = "threads=" + threads + " range=[" + from + ", " + to + ")";
                final long[] ref = Arrays.copyOfRange(source, from, to);
                final Supplier<LongStream> par = () -> new ParallelArrayLongStream(source, from, to, false, threads, SplitStrategy.ARRAY, null, false, null);

                assertArrayEquals(sortedCopy(LongStream.of(ref).filter(x -> x % 2L == 0L).toArray()), sortedCopy(par.get().filter(x -> x % 2L == 0L).toArray()),
                        "filter " + tag);
                assertArrayEquals(sortedCopy(LongStream.of(ref).map(x -> x * 3L + 1L).toArray()), sortedCopy(par.get().map(x -> x * 3L + 1L).toArray()),
                        "map " + tag);
                assertArrayEquals(sortedCopy(LongStream.of(ref).flatMap(x -> LongStream.of(x, -x)).toArray()),
                        sortedCopy(par.get().flatMap(x -> LongStream.of(x, -x)).toArray()), "flatMap " + tag);
                assertArrayEquals(sortedCopy(LongStream.of(ref).flatMapArray(x -> new long[(int) (x % 3L)]).toArray()),
                        sortedCopy(par.get().flatMapArray(x -> new long[(int) (x % 3L)]).toArray()), "flatMapArray " + tag);
                final Map<Long, Long> expectedSums = LongStream.of(ref).toMap(x -> x % 5L, x -> x, Long::sum, HashMap::new);
                final Map<Long, Long> actualSums = par.get().toMap(x -> x % 5L, x -> x, Long::sum, HashMap::new);
                assertEquals(expectedSums, actualSums, "toMap " + tag);
                final Map<Long, Long> expectedCounts = LongStream.of(ref).groupTo(x -> x % 5L, Collectors.counting(), HashMap::new);
                final Map<Long, Long> actualCounts = par.get().groupTo(x -> x % 5L, Collectors.counting(), HashMap::new);
                assertEquals(expectedCounts, actualCounts, "groupTo " + tag);
                final Map<Long, List<Long>> expectedLists = LongStream.of(ref).groupTo(x -> x % 5L, Collectors.toList(), LinkedHashMap::new);
                final Map<Long, List<Long>> actualLists = par.get().groupTo(x -> x % 5L, Collectors.toList(), LinkedHashMap::new);
                assertEquals(expectedLists, actualLists, "groupTo toList " + tag);
            }
        }
    }

    private static long[] sortedCopy(final long[] a) {
        final long[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayLongStream s = new ParallelArrayLongStream(new long[] { 1L, 2L }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> res = new ParallelArrayLongStream(new long[] { 1L, 2L, 3L, 4L, 5L }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(v -> v == 2L ? null : (v == 4L ? new String[0] : new String[] { "a" + v, "b" + v }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            org.junit.jupiter.api.Assertions.assertTrue(closed.get());
        }

        assertEquals(Arrays.asList("x7", "y7"), LongStream.of(7L).parallel(4).flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> LongStream.of(1L, 2L, 3L).parallel(2).flatMapArrayToObj(v -> {
            if (v == 2L) {
                throw new IllegalStateException("boom");
            }
            return new String[] { String.valueOf(v) };
        }).toList());
    }
}
