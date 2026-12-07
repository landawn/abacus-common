package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongBinaryOperator;
import com.landawn.abacus.util.function.LongConsumer;
import com.landawn.abacus.util.function.LongFunction;
import com.landawn.abacus.util.function.LongPredicate;
import com.landawn.abacus.util.function.LongTernaryOperator;
import com.landawn.abacus.util.function.LongToFloatFunction;
import com.landawn.abacus.util.function.LongUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorLongStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final long[] TEST_ARRAY = new long[] { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L, 21L, 22L,
            23L, 24L, 25L, 26L };
    private static final long[] DEFAULT_ARRAY = new long[] { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L };

    private LongStream parallelStream;

    protected LongStream createLongStream(long... elements) {
        return LongStream.of(elements)
                .map(e -> (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final LongStream testStream = createLongStream(1, 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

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
        parallelStream = createLongStream(DEFAULT_ARRAY);
    }

    // Single-thread parallel (sequential fallback) tests to cover the canBeSequential branches.
    protected LongStream createSingleThreadLongStream(long... elements) {
        return LongStream.of(elements).map(e -> (e + 0)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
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
    public void testFilter() {
        LongStream stream = createLongStream(TEST_ARRAY);
        List<Long> result = stream.filter(l -> l > 20L).toList();
        assertEquals(6, result.size());
        for (Long l : result) {
            assertTrue(l > 20L);
        }

        LongStream emptyStream = createLongStream(new long[] {});
        List<Long> emptyResult = emptyStream.filter(l -> true).toList();
        assertEquals(0, emptyResult.size());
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

    @Test
    public void testFilter_singleThread() {
        List<Long> result = createSingleThreadLongStream(TEST_ARRAY).filter(l -> l > 20L).toList();
        assertEquals(6, result.size());
        for (Long l : result) {
            assertTrue(l > 20L);
        }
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
    public void testTakeWhile_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L, 4L, 5L }).takeWhile(l -> l < 4L).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(3L));
    }

    @Test
    public void testDropWhile() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L, 4L, 5L });
        List<Long> result = stream.dropWhile(l -> l < 4L).toList();
        assertHaveSameElements(Arrays.asList(4L, 5L), result);

        LongStream stream2 = createLongStream(new long[] { 1L, 2L, 3L });
        List<Long> result2 = stream2.dropWhile(l -> true).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testDropWhile_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L, 4L, 5L }).dropWhile(l -> l < 4L).toList();
        assertHaveSameElements(Arrays.asList(4L, 5L), result);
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
    public void testMap_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).map(l -> l * 2L).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(2L));
        assertTrue(result.contains(4L));
        assertTrue(result.contains(6L));
    }

    @Test
    public void testMapToInt() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        List<Integer> result = stream.mapToInt(l -> (int) l * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);
    }

    @Test
    public void testMapToInt_singleThread() {
        List<Integer> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).mapToInt(l -> (int) l * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);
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
    public void testMapToFloat_singleThread() {
        List<Float> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).mapToFloat(l -> l * 0.5f).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(0.5f));
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testMapToDouble() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        List<Double> result = stream.mapToDouble(l -> (double) l).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
    }

    @Test
    public void testMapToDouble_singleThread() {
        List<Double> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).mapToDouble(l -> (double) l).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(3.0));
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
    public void testMapToObj_singleThread() {
        List<String> result = createSingleThreadLongStream(new long[] { 1L, 2L }).mapToObj(l -> "val_" + l).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("val_1"));
        assertTrue(result.contains("val_2"));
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
    public void testFlatMap_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMap(l -> LongStream.of(l, l + 10L)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(11L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(12L));
    }

    @Test
    public void testFlatmap_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMapArray(l -> new long[] { l, l + 10L }).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(11L));
    }

    @Test
    public void testFlatmapCollection() {
        List<Long> r = createLongStream(new long[] { 1L, 2L }).flatmap(l -> Arrays.asList(l, l * 10L)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1L, 10L, 2L, 20L), r);

        // empty
        assertEquals(0, createLongStream(new long[] {}).flatmap(l -> Arrays.asList((Long) l)).count());
        assertEquals(0, createLongStream(new long[] { 1L }).flatmap(l -> java.util.Collections.<Long> emptyList()).count());
        assertEquals(0, createLongStream(new long[] { 1L }).flatmap(l -> (java.util.Collection<Long>) null).count());

        // null elements -> 0L
        long[] withNulls = createLongStream(new long[] { 1L }).flatmap(l -> Arrays.asList((Long) null, 9L)).toArray();
        assertHaveSameElements(new long[] { 0L, 9L }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        List<Long> r = createSingleThreadLongStream(new long[] { 1L, 2L }).flatmap(l -> Arrays.asList(l, l + 10L)).boxed().toList();
        assertHaveSameElements(Arrays.asList(1L, 11L, 2L, 12L), r);

        long[] withNulls = createSingleThreadLongStream(new long[] { 1L }).flatmap(l -> Arrays.asList((Long) null, l)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals(0L, withNulls[0]);
        assertEquals(1L, withNulls[1]);
    }

    @Test
    public void testFlatMapToInt() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        List<Integer> result = stream.flatMapToInt(l -> IntStream.of((int) l, (int) (l * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(10));
        assertTrue(result.contains(2));
        assertTrue(result.contains(20));
    }

    @Test
    public void testFlatMapToInt_singleThread() {
        List<Integer> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMapToInt(l -> IntStream.of((int) l, (int) (l * 10))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(10));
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
    public void testFlatMapToFloat_singleThread() {
        List<Float> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMapToFloat(l -> FloatStream.of(l, (float) (l + 0.5))).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testFlatMapToDouble() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        List<Double> result = stream.flatMapToDouble(l -> DoubleStream.of(l, l + 0.5)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMapToDouble_singleThread() {
        List<Double> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMapToDouble(l -> DoubleStream.of(l, l + 0.5)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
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
    public void testFlatmapToObj() {
        LongStream stream = createLongStream(new long[] { 1L, 2L });
        List<String> result = stream.flatmapToObj(l -> Arrays.asList("X" + l, "Y" + l)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1", "Y1", "X2", "Y2")));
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
    public void testFlatMapToObj_largeArray() {
        List<String> result = createLongStream(TEST_ARRAY).flatMapToObj(l -> Stream.of(new String[] { "v" + l })).toList();
        assertEquals(26, result.size());
        assertTrue(result.contains("v1"));
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createLongStream(TEST_ARRAY).flatmapToObj(l -> Arrays.asList("a" + l, "b" + l)).toList();
        assertEquals(52, result.size());
    }

    @Test
    public void testFlatMapToObj_singleThread() {
        List<String> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatMapToObj(l -> Stream.of("A" + l, "B" + l)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B2"));
    }

    @Test
    public void testFlatmapToObj_singleThread() {
        List<String> result = createSingleThreadLongStream(new long[] { 1L, 2L }).flatmapToObj(l -> Arrays.asList("X" + l, "Y" + l)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1", "Y1", "X2", "Y2")));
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
    public void testOnEach_singleThread() {
        List<Long> consumed = new ArrayList<>();
        createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).onEach(l -> {
            synchronized (consumed) {
                consumed.add(l);
            }
        }).forEach(l -> {
        });
        assertEquals(3, consumed.size());
    }

    @Test
    public void testForEach_singleThread() {
        List<Long> collected = new ArrayList<>();
        createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).forEach(l -> collected.add(l));
        assertHaveSameElements(Arrays.asList(1L, 2L, 3L), collected);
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
    public void testToMap() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L, 1L });
        Map<String, Long> result = stream.toMap(l -> "Key_" + l, l -> l, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(2L, (long) result.get("Key_1"));
        assertEquals(2L, (long) result.get("Key_2"));
        assertEquals(3L, (long) result.get("Key_3"));
    }

    @Test
    public void testToMap_singleThread() {
        Map<String, Long> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).toMap(l -> "Key_" + l, l -> l, (v1, v2) -> v1 + v2,
                java.util.HashMap::new);
        assertEquals(3, result.size());
        assertEquals(1L, (long) result.get("Key_1"));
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
    public void testGroupTo_singleThread() {
        Map<String, List<Long>> result = createSingleThreadLongStream(new long[] { 1L, 2L, 1L }).groupTo(l -> String.valueOf(l),
                java.util.stream.Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get("1").size());
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        long sum = createLongStream(TEST_ARRAY).reduce(0L, Long::sum);
        assertEquals(351L, sum);

        OptionalLong opt = createLongStream(TEST_ARRAY).reduce(Long::sum);
        assertTrue(opt.isPresent());
        assertEquals(351L, opt.get());
    }

    @Test
    public void testConstructor_withDefaultValues() {
        LongStream stream = LongStream.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L, 20L).parallel();
        long sum = stream.reduce(0L, Long::sum);
        assertEquals(210L, sum);
    }

    @Test
    public void testReduceWithIdentity() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L });
        LongBinaryOperator op = (l1, l2) -> l1 + l2;
        long result = stream.reduce(0L, op);
        assertEquals(6L, result);

        LongStream emptyStream = createLongStream(new long[] {});
        long emptyResult = emptyStream.reduce(0L, op);
        assertEquals(0L, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        LongStream stream = createLongStream(new long[] { 1L, 2L, 3L, 4L, 5L });
        OptionalLong result = stream.reduce((l1, l2) -> l1 + l2);
        assertTrue(result.isPresent());
        assertEquals(15L, result.getAsLong());

        LongStream emptyStream = createLongStream(new long[] {});
        OptionalLong emptyResult = emptyStream.reduce((l1, l2) -> l1 + l2);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        long result = createLongStream(new long[0]).reduce(0L, Long::sum);
        assertEquals(0L, result);

        OptionalLong opt = createLongStream(new long[0]).reduce(Long::sum);
        assertFalse(opt.isPresent());
    }

    @Test
    public void testReduceWithIdentity_singleThread() {
        long result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).reduce(0L, (l1, l2) -> l1 + l2);
        assertEquals(6L, result);
    }

    @Test
    public void testReduceWithoutIdentity_singleThread() {
        OptionalLong result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).reduce((l1, l2) -> l1 + l2);
        assertTrue(result.isPresent());
        assertEquals(6L, result.getAsLong());
    }

    // Covers delayed-match ordering for iterator-backed terminal operations.
    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals(72L, createLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).reduce(0L, Long::sum));

        OptionalLong reduced = createLongStream(21L, 2L, 4L).reduce(Long::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27L, reduced.get());

        OptionalLong firstMatch = createLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findFirst(l -> {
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

        OptionalLong anyMatch = createLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findAny(l -> (l & 1L) == 1L && l > 5L);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21L || anyMatch.get() == 7L || anyMatch.get() == 11L || anyMatch.get() == 13L);

        OptionalLong lastMatch = createLongStream(21L, 2L, 4L, 7L, 6L, 11L, 8L, 13L).findLast(l -> {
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
        assertHaveSameElements(List.of(1L, 2L, 3L), collectedList);
    }

    @Test
    public void testCollect_singleThread() {
        List<Long> result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(Arrays.asList(1L, 2L, 3L), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createLongStream(TEST_ARRAY).anyMatch(l -> l == 26L));
        assertFalse(createLongStream(TEST_ARRAY).anyMatch(l -> l == 100L));
        assertFalse(createLongStream(new long[] {}).anyMatch(l -> true));
    }

    @Test
    public void testAnyMatch_singleThread() {
        assertTrue(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).anyMatch(l -> l == 2L));
        assertFalse(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).anyMatch(l -> l == 99L));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createLongStream(TEST_ARRAY).allMatch(l -> l >= 1L && l <= 26L));
        assertFalse(createLongStream(TEST_ARRAY).allMatch(l -> l < 26L));
        assertTrue(createLongStream(new long[] {}).allMatch(l -> false));
    }

    @Test
    public void testAllMatch_singleThread() {
        assertTrue(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).allMatch(l -> l > 0L));
        assertFalse(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).allMatch(l -> l > 1L));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createLongStream(TEST_ARRAY).noneMatch(l -> l > 100L));
        assertFalse(createLongStream(TEST_ARRAY).noneMatch(l -> l == 1L));
        assertTrue(createLongStream(new long[] {}).noneMatch(l -> true));
    }

    @Test
    public void testNoneMatch_singleThread() {
        assertTrue(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).noneMatch(l -> l > 100L));
        assertFalse(createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).noneMatch(l -> l == 1L));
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
    public void testFindFirst_singleThread() {
        OptionalLong result = createSingleThreadLongStream(new long[] { 4L, 2L, 1L, 3L }).findFirst(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.getAsLong());

        OptionalLong notFound = createSingleThreadLongStream(new long[] { 1L, 2L }).findFirst(l -> l == 99L);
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
        LongStream stream = createLongStream(TEST_ARRAY);
        OptionalLong result = stream.findAny(l -> l == 13L);
        assertTrue(result.isPresent());
        assertEquals(13L, result.getAsLong());

        LongStream stream2 = createLongStream(TEST_ARRAY);
        OptionalLong notFound = stream2.findAny(l -> l == 100L);
        assertFalse(notFound.isPresent());

        OptionalLong empty = createLongStream(new long[] {}).findAny(l -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_singleThread() {
        OptionalLong result = createSingleThreadLongStream(new long[] { 1L, 2L, 3L }).findAny(l -> l == 2L);
        assertTrue(result.isPresent());

        OptionalLong notFound = createSingleThreadLongStream(new long[] { 1L, 2L }).findAny(l -> l == 99L);
        assertFalse(notFound.isPresent());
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
    public void testFindLast_singleThread() {
        OptionalLong result = createSingleThreadLongStream(new long[] { 1L, 2L, 1L }).findLast(l -> l == 1L);
        assertTrue(result.isPresent());
        assertEquals(1L, result.getAsLong());

        OptionalLong notFound = createSingleThreadLongStream(new long[] { 1L, 2L }).findLast(l -> l == 99L);
        assertFalse(notFound.isPresent());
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
    public void testZipWithTwoStreams() {
        LongStream streamA = createLongStream(new long[] { 1L, 2L, 3L });
        LongStream streamB = LongStream.of(10L, 20L, 30L);
        long[] result = streamA.zipWith(streamB, (a, b) -> a + b).toArray();
        assertHaveSameElements(new long[] { 11L, 22L, 33L }, result);
    }

    @Test
    public void testZipWithTwoStreamsWithDefaultValues() {
        LongStream streamA = createLongStream(new long[] { 1L, 2L, 3L });
        LongStream streamB = LongStream.of(10L);
        long[] result = streamA.zipWith(streamB, 0L, -1L, (a, b) -> a + b).toArray();
        assertHaveSameElements(new long[] { 11L, 1L, 2L }, result);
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
        List<Long> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(101L, result.get(0));
        assertEquals(111L, result.get(1));
        assertEquals(121L, result.get(2));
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
    public void testZipWith_singleThread() {
        LongStream streamA = createSingleThreadLongStream(new long[] { 1L, 2L, 3L });
        LongStream streamB = LongStream.of(10L, 20L, 30L);
        List<Long> result = streamA.zipWith(streamB, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11L, 22L, 33L), result);
    }

    @Test
    public void testZipWithTwoDefaultValues_singleThread() {
        LongStream streamA = createSingleThreadLongStream(new long[] { 1L, 2L });
        LongStream streamB = LongStream.of(10L);
        List<Long> result = streamA.zipWith(streamB, 0L, -1L, (a, b) -> a + b).toList();
        assertHaveSameElements(Arrays.asList(11L, 1L), result);
    }

    @Test
    public void testZipWithThreeStreams_singleThread() {
        LongStream streamA = createSingleThreadLongStream(new long[] { 1L, 2L });
        LongStream streamB = LongStream.of(10L, 20L);
        LongStream streamC = LongStream.of(100L, 200L);
        List<Long> result = streamA.zipWith(streamB, streamC, (a, b, c) -> a + b + c).toList();
        assertHaveSameElements(Arrays.asList(111L, 222L), result);
    }

    @Test
    public void testZipWithThreeDefaultValues_singleThread() {
        LongStream streamA = createSingleThreadLongStream(new long[] { 1L });
        LongStream streamB = LongStream.of(10L, 20L);
        LongStream streamC = LongStream.of(100L, 200L, 300L);
        List<Long> result = streamA.zipWith(streamB, streamC, 0L, 0L, 0L, (a, b, c) -> a + b + c).sorted().toList();
        // sorted ascending: [111, 220, 300]
        assertEquals(3, result.size());
        assertEquals(111L, result.get(0));
    }

    @Test
    public void testZipWithBinaryDefaults_singleThread_UnevenLengths() {
        List<Long> result = LongStream.of(1L, 2L, 3L)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(LongStream.of(10L), 0L, -1L, Long::sum)
                .toList();

        assertEquals(Arrays.asList(11L, 1L, 2L), result);
    }

    @Test
    public void testIsParallel() {
        LongStream stream = createLongStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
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
    public void testSequential_singleThread() {
        LongStream stream = createSingleThreadLongStream(new long[] { 1L, 2L, 3L });
        LongStream seq = stream.sequential();
        assertFalse(seq.isParallel());
        List<Long> result = seq.toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelIteratorLongStream) createLongStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorLongStream) createLongStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelIteratorLongStream) createLongStream(TEST_ARRAY)).asyncExecutor() != null);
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
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final LongStream source = LongStream.of(com.landawn.abacus.util.LongIterator.of(new long[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorLongStream g103Parallel(final long... values) {
        return new ParallelIteratorLongStream(com.landawn.abacus.util.LongIterator.of(values), false, 4, null, null, false, null);
    }

    private static long[] g103Values(final int size) {
        final long[] values = new long[size];

        for (int i = 0; i < size; i++) {
            values[i] = i * 3L;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final long[] values = g103Values(3000);
        final long threshold = values[1000];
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
        final long[] values = g103Values(3000);
        final long threshold = values[1000];
        final long upper = values[10];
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
        final long[] values = g103Values(3000);
        final long failAt = values[1500];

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

    // ---- perf review 2026-09-26 G103 end ----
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
                    final long[] actual = new ParallelIteratorLongStream(com.landawn.abacus.util.LongIterator.of(source, from, to), false, threads, strategy,
                            null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final long[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorLongStream(com.landawn.abacus.util.LongIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new long[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { 7, 7, 7, 7 },
                new ParallelIteratorLongStream(com.landawn.abacus.util.LongIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new long[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorLongStream(com.landawn.abacus.util.LongIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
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

    private static LongStream par(final long... a) {
        return new ParallelIteratorLongStream(LongIterator.of(a), false, 4, null, null, false, null);
    }

    @Test
    public void testTakeWhileConsumesWholeSource() {
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, par(1, 2, 3, 4, 5).takeWhile(x -> true).sorted().toArray());
        assertArrayEquals(new long[0], par().takeWhile(x -> true).toArray());
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final long[] source = new long[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1L;
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final LongStream stream = new ParallelIteratorLongStream(LongIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final long[] arr = new long[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final LongIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextLong();
            stream.close();

            while (iter.hasNext()) {
                iter.nextLong();
            }

            assertTrue(closed.get());
        }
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

        final LongStream a = new ParallelIteratorLongStream(LongIterator.of(1L, 2L), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final LongStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(LongStream.of(10L, 20L), (x, y) -> blockOnSecondLong(x, x + y, workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(LongStream.of(10L, 20L), LongStream.of(100L, 200L),
                    (x, y, z) -> blockOnSecondLong(x, x + y + z, workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(LongStream.of(10L), 0L, 99L, (x, y) -> blockOnSecondLong(x, x + y, workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(LongStream.of(10L), LongStream.of(100L), 0L, 99L, 999L,
                    (x, y, z) -> blockOnSecondLong(x, x + y + z, workerBlocked, release, workerInterrupted));
        }

        try {
            final LongIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextLong();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static long blockOnSecondLong(final long x, final long result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == 2L) {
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

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.LongFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 3L) {
                throw new IOException("key io failure");
            }
            return "k" + v;
        };
        final IOException keyEx = assertThrows(IOException.class,
                () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnKeyEx.set(true)).toMap(failingKeyMapper, v -> v, Long::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.LongFunction<Long, IOException> failingValueMapper = v -> {
            if (v == 2L) {
                throw new IOException("value io failure");
            }
            return v;
        };
        final IOException valueEx = assertThrows(IOException.class, () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnValueEx.set(true))
                .toMap(v -> "k" + v, failingValueMapper, Long::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + v, v -> v, Long::sum, () -> (HashMap<String, Long>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPathsAndNullableContainer() {
        // Downstream collector accessor throwing closes source stream before workers start.
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Long, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Long> accumulator() {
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
                () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnAccessor.set(true)).groupTo(v -> "k" + v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        // Null mapFactory result closes source stream.
        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + v, Collectors.toList(), () -> (HashMap<String, List<Long>>) null));
        assertTrue(closedOnNullMap.get());

        // Null keyMapper result in parallel mode groups under the null key and closes source stream.
        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Long>> nullKeyGroups = createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 2L ? null : "k" + v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList(2L), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        // Checked exception from keyMapper propagates and closes source stream.
        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.LongFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 3L) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + v;
        };
        final IOException checkedEx = assertThrows(IOException.class,
                () -> createLongStream(1L, 2L, 3L, 4L).onClose(() -> closedOnCheckedEx.set(true)).groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());

        // Nullable downstream container with non-IDENTITY_FINISH finisher works across parallel workers.
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accumulatedCount = new AtomicInteger();
        final Collector<Long, Object, String> nullableContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (acc, val) -> accumulatedCount.incrementAndGet(), (left, right) -> null, acc -> "count=" + accumulatedCount.get());

        final long[] many = new long[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = i + 1L;
        }
        final Map<String, String> grouped = createLongStream(many).groupTo(v -> "all", nullableContainerCollector, HashMap::new);
        assertEquals("count=40", grouped.get("all"));
        // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
        assertEquals(many.length, supplierCalls.get(), "Supplier is invoked again for every element while it returns null");
    }

    // mode 0: mapped.iteratorEx() throws; mode 1: the mapped iterator's hasNext() throws; mode 2: its nextXxx() throws.
    // In every case the worker must close the mapped stream at once instead of leaving it to the outer close().
    @Test
    public void testFlatMapAndFlatMapToIntCloseMappedStreamOnFailure() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMap boom mode=" + mode);
                final LongStream outer = new ParallelIteratorLongStream(LongIterator.of(1L, 2L), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMap(v -> {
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
                            } else {
                                child = LongStream.of(new LongIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public long nextLong() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final LongIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextLong();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("long flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorLongStream(LongIterator.of(1L, 2L), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToInt(v -> {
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
        final LongIterator source = new LongIterator() {
            private long cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 1000;
            }

            @Override
            public long nextLong() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch mappersBlocked = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch lateClosed = new CountDownLatch(2);
        final AtomicInteger lateOpened = new AtomicInteger();

        final LongStream outer = new ParallelIteratorLongStream(source, false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
            if (v == 1L) {
                return LongStream.of(100L);
            }

            mappersBlocked.countDown();

            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            lateOpened.incrementAndGet();
            return LongStream.of(v).onClose(lateClosed::countDown);
        });

        try {
            final LongIterator iter = outer.iterator();
            assertTrue(iter.hasNext());
            assertEquals(100L, iter.nextLong());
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

    @Test
    public void testFlatMapConcurrentEarlyCloseAndIteratorExFailureClosesMappedStream() {
        // 1. Concurrent early close while worker threads pull mapped streams (regression for adopt-before-iteratorEx race).
        for (int iter = 0; iter < 15; iter++) {
            final long[] source = new long[200];
            for (int i = 0; i < source.length; i++) {
                source[i] = i + 1L;
            }

            final IntStream s1 = new ParallelIteratorLongStream(LongIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, false, null)
                    .flatMapToInt(v -> IntStream.of((int) v, (int) v + 1, (int) v + 2, (int) v + 3));
            final IntIterator it1 = s1.iterator();
            assertTrue(it1.hasNext());
            it1.nextInt();
            s1.close();
            while (it1.hasNext()) {
                it1.nextInt();
            }

            final Stream<Long> s2 = new ParallelIteratorLongStream(LongIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, false, null)
                    .flatMapToObj(v -> Stream.of(v, v + 1L, v + 2L));
            final Iterator<Long> it2 = s2.iterator();
            assertTrue(it2.hasNext());
            it2.next();
            s2.close();
            while (it2.hasNext()) {
                it2.next();
            }
        }

        // 2. If mapped.iteratorEx() throws before adopt(), mapped must still be closed and the failure propagated.
        final AtomicInteger closedCount = new AtomicInteger();
        final IllegalStateException boom = new IllegalStateException("iteratorEx failure");
        final IntStream failing = new ParallelIteratorLongStream(LongIterator.of(1L, 2L, 3L, 4L), false, 2, SplitStrategy.ITERATOR, null, false, null)
                .flatMapToInt(v -> {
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

    /**
     * Closing the parallel stream also closes its cached {@code sequential()} view: a handler registered on that view runs
     * when a terminal operation closes the parallel stream, and the view rejects further use after an explicit
     * {@code close()} of the parallel stream.
     */
    @Test
    public void testCloseAlsoClosesCachedSequentialView() {
        final AtomicBoolean parallelHandler = new AtomicBoolean(false);
        final AtomicBoolean sequentialHandler = new AtomicBoolean(false);
        final LongStream par = LongStream.of(LongIterator.of(1L, 2L, 3L, 4L)).parallel(2).onClose(() -> parallelHandler.set(true));
        final LongStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final LongStream par2 = LongStream.of(LongIterator.of(1L, 2L, 3L)).parallel(2);
        final LongStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final AtomicBoolean closed = new AtomicBoolean();
        final java.util.List<String> res = LongStream.of(LongIterator.of(1L, 2L, 3L, 4L))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(v -> v == 2L ? null : (v == 3L ? new String[0] : new String[] { "a" + v, "b" + v }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("a1", "a4", "b1", "b4"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> LongStream.generate(seq::incrementAndGet).limit(1_000_000).parallel(3).flatMapArrayToObj(v -> {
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
