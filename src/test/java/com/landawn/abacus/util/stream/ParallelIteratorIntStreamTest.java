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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntBinaryOperator;
import com.landawn.abacus.util.function.IntConsumer;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.function.IntPredicate;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToDoubleFunction;
import com.landawn.abacus.util.function.IntToLongFunction;
import com.landawn.abacus.util.function.IntUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorIntStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;

    private static final int[] TEST_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26 };
    private static final int[] DEFAULT_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

    private IntStream parallelStream;

    protected IntStream createIntStream(int... elements) {
        return IntStream.of(elements)
                .map(e -> (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final IntStream testStream = createIntStream(1, 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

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
        parallelStream = createIntStream(DEFAULT_ARRAY);
    }

    @Test
    @DisplayName("Test with specific int patterns")
    public void testSpecificIntPatterns() {
        parallelStream = createIntStream(new int[] { 1, 2, 4, 8, 16, 32, 64, 128 });
        int[] powersOfTwo = parallelStream.filter(i -> (i & (i - 1)) == 0).toArray();
        assertEquals(8, powersOfTwo.length);

        parallelStream = createIntStream(new int[] { 3, 6, 9, 12, 15 });
        boolean allDivisibleBy3 = parallelStream.allMatch(i -> i % 3 == 0);
        assertTrue(allDivisibleBy3);
    }

    // filter parallel path with large array
    @Test
    public void testFilter_ParallelPath() {
        List<Integer> result = createIntStream(TEST_ARRAY).filter(i -> i % 2 == 0).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains(2));
        assertFalse(result.contains(1));
    }

    @Test
    @DisplayName("Test edge cases")
    public void testEdgeCases() {
        parallelStream = createIntStream(new int[0]);
        assertEquals(0, parallelStream.count());

        parallelStream = createIntStream(new int[] { 42 });
        assertEquals(42, parallelStream.first().getAsInt());

        parallelStream = createIntStream(new int[] { -5, -3, -1, 0, 1, 3, 5 });
        long positiveCount = parallelStream.filter(i -> i > 0).count();
        assertEquals(3, positiveCount);

        parallelStream = createIntStream(new int[] { Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE });
        assertEquals(5, parallelStream.count());
    }

    @Test
    @DisplayName("Test exception handling in parallel operations")
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            parallelStream.filter(i -> {
                if (i == 5) {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        parallelStream = createIntStream(TEST_ARRAY);
        assertThrows(RuntimeException.class, () -> {
            parallelStream.map(i -> {
                if (i == 7) {
                    throw new RuntimeException("Test exception in map");
                }
                return i;
            }).toArray();
        });
    }

    @Test
    public void testTakeWhile() {
        IntStream stream = createIntStream(TEST_ARRAY);
        IntPredicate predicate = i -> i < 4;
        List<Integer> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
        assertFalse(result.contains(4));
    }

    @Test
    public void testTakeWhile_SequentialFallback_maxThreadNum1() {
        List<Integer> result = IntStream.of(1, 2, 3, 4, 5)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .takeWhile(i -> i < 4)
                .toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testDropWhile() {
        int[] result = createIntStream(1, 2, 3, 4, 5).dropWhile(n -> n < 3).sorted().toArray();
        assertTrue(result.length >= 2);
        // After dropping while < 3, should include 3, 4, 5
        boolean hasThree = false;
        for (int v : result) {
            if (v == 3) {
                hasThree = true;
                break;
            }
        }
        assertTrue(hasThree);
    }

    @Test
    public void testDropWhile_SequentialFallback_maxThreadNum1() {
        List<Integer> result = IntStream.of(1, 2, 3, 4, 5)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .dropWhile(i -> i < 3)
                .toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMap() {
        IntStream stream = createIntStream(TEST_ARRAY);
        IntUnaryOperator mapper = i -> i + 1;
        List<Integer> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(2));
        assertFalse(result.contains(1));
    }

    // mapToObj parallel path with large array
    @Test
    public void testMapToObj_ParallelPath() {
        List<String> result = createIntStream(TEST_ARRAY).mapToObj(i -> "v" + i).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("v1"));
        assertTrue(result.contains("v26"));
    }

    // mapToChar parallel path with large array
    @Test
    public void testMapToChar_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToChar(i -> (char) ('a' + i % 26)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // mapToByte parallel path with large array
    @Test
    public void testMapToByte_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToByte(i -> (byte) i).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // mapToShort parallel path with large array
    @Test
    public void testMapToShort_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToShort(i -> (short) i).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // mapToLong parallel path with large array
    @Test
    public void testMapToLong_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToLong(i -> (long) i).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // mapToFloat parallel path with large array
    @Test
    public void testMapToFloat_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToFloat(i -> (float) i).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // mapToDouble parallel path with large array
    @Test
    public void testMapToDouble_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).mapToDouble(i -> (double) i).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // map parallel path with large array
    @Test
    public void testMap_ParallelPath() {
        int sum = createIntStream(TEST_ARRAY).map(i -> i * 2).reduce(0, Integer::sum);
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v * 2;
        }
        assertEquals(expected, sum);
    }

    @Test
    public void testMapToChar() {
        List<Character> result = createIntStream(65, 66, 67).mapToChar(i -> (char) i).boxed().sorted().toList();
        assertEquals(3, result.size());
        assertEquals('A', (char) result.get(0));
        assertEquals('C', (char) result.get(2));
    }

    @Test
    public void testMapToChar_SequentialFallback_maxThreadNum1() {
        List<Character> result = IntStream.of(65, 66, 67)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToChar(i -> (char) i)
                .toList();
        assertEquals(3, result.size());
        assertTrue(result.contains('A'));
    }

    @Test
    public void testMapToByte() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntToByteFunction mapper = i -> (byte) (i * 10);
        List<Byte> result = stream.mapToByte(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains((byte) 10));
        assertTrue(result.contains((byte) 20));
        assertTrue(result.contains((byte) 30));
    }

    @Test
    public void testMapToByte_SequentialFallback_maxThreadNum1() {
        List<Byte> result = IntStream.of(1, 2, 3)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToByte(i -> (byte) i)
                .toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMapToShort() {
        List<Short> result = createIntStream(1, 2, 3).mapToShort(i -> (short) i).boxed().sorted().toList();
        assertEquals(3, result.size());
        assertEquals((short) 1, (short) result.get(0));
    }

    @Test
    public void testMapToShort_SequentialFallback_maxThreadNum1() {
        List<Short> result = IntStream.of(100, 200, 300)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToShort(i -> (short) i)
                .toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testMapToLong() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntToLongFunction mapper = i -> (long) i * 1000;
        List<Long> result = stream.mapToLong(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1000L));
        assertTrue(result.contains(2000L));
        assertTrue(result.contains(3000L));
    }

    @Test
    public void testMapToLong_SequentialFallback_maxThreadNum1() {
        List<Long> result = IntStream.of(1, 2, 3)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToLong(i -> (long) i * 1000)
                .toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1000L));
    }

    @Test
    public void testMapToFloat() {
        List<Float> result = createIntStream(1, 2, 3).mapToFloat(i -> i * 1.5f).boxed().sorted().toList();
        assertEquals(3, result.size());
        assertEquals(1.5f, result.get(0), 0.001f);
    }

    @Test
    public void testMapToFloat_SequentialFallback_maxThreadNum1() {
        List<Float> result = IntStream.of(2, 4)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToFloat(i -> i * 0.5f)
                .toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(1.0f));
    }

    @Test
    public void testMapToDouble() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntToDoubleFunction mapper = i -> i / 2.0;
        List<Double> result = stream.mapToDouble(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(0.5));
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
    }

    @Test
    public void testMapToDouble_SequentialFallback_maxThreadNum1() {
        List<Double> result = IntStream.of(3, 6)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToDouble(i -> i * 1.5)
                .toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testMapToObj_SequentialFallback_maxThreadNum1() {
        List<String> result = IntStream.of(10, 20)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapToObj(i -> "n" + i)
                .toList();
        assertEquals(2, result.size());
        assertTrue(result.contains("n10"));
    }

    @Test
    public void testFlatMapIntStream() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<IntStream> mapper = i -> IntStream.of(i, i + 10);
        List<Integer> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(11));
        assertTrue(result.contains(2));
        assertTrue(result.contains(12));
    }

    // flatMapToByte is uncovered
    @Test
    public void testFlatMapToByte() {
        List<Byte> result = createIntStream(1, 2, 3).flatMapToByte(i -> ByteStream.of((byte) i, (byte) (i * 2))).toList();
        assertEquals(6, result.size());
        assertTrue(result.contains((byte) 1));
        assertTrue(result.contains((byte) 6));
    }

    // flatMapToLong is uncovered
    @Test
    public void testFlatMapToLong() {
        List<Long> result = createIntStream(1, 2, 3).flatMapToLong(i -> LongStream.of(i, (long) i * 10)).toList();
        assertEquals(6, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(30L));
    }

    // flatMapToDouble is uncovered
    @Test
    public void testFlatMapToDouble() {
        List<Double> result = createIntStream(1, 2, 3).flatMapToDouble(i -> DoubleStream.of(i, i + 0.5)).toList();
        assertEquals(6, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(3.5));
    }

    // flatMapArray(IntFunction<int[]>) maps each element to a primitive array
    @Test
    public void testFlatmapPrimitiveArray() {
        int[] result = createIntStream(1, 2, 3).flatMapArray(i -> new int[] { i, i * 10 }).sorted().toArray();
        assertEquals(6, result.length);
        assertEquals(1, result[0]);
        assertEquals(30, result[5]);
    }

    @Test
    public void testFlatmapCollection() {
        int[] r = createIntStream(1, 2, 3).flatmap(i -> Arrays.asList(i, i * 10)).sorted().toArray();
        assertEquals(6, r.length);
        assertEquals(1, r[0]);
        assertEquals(30, r[5]);

        // empty
        assertEquals(0, createIntStream(new int[] {}).flatmap(i -> Arrays.asList((Integer) i)).count());
        assertEquals(0, createIntStream(1, 2).flatmap(i -> java.util.Collections.<Integer> emptyList()).count());
        assertEquals(0, createIntStream(1, 2).flatmap(i -> (java.util.Collection<Integer>) null).count());

        // null elements -> 0
        int[] withNulls = createIntStream(1).flatmap(i -> Arrays.asList((Integer) null, 9)).toArray();
        assertHaveSameElements(new int[] { 0, 9 }, withNulls);
    }

    // flatMapToShort parallel path with large array
    @Test
    public void testFlatMapToShort_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToShort(i -> ShortStream.of((short) i)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // flatMapToFloat parallel path with large array
    @Test
    public void testFlatMapToFloat_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToFloat(i -> FloatStream.of((float) i)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // flatMapToChar parallel path with large array
    @Test
    public void testFlatMapToChar_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToChar(i -> CharStream.of((char) i)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    @DisplayName("Test flatMap method")
    public void testFlatMap() {
        IntStream flattened = parallelStream.flatMap(i -> IntStream.of(i, i + 10));
        int[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createIntStream(new int[] { 1, 2, 3 });
        flattened = parallelStream.flatMap(i -> i % 2 == 0 ? IntStream.of(i) : IntStream.empty());
        assertArrayEquals(new int[] { 2 }, flattened.toArray());
    }

    @Test
    public void testFlatMapToChar() {
        IntStream stream = createIntStream(new int[] { 97, 98 });
        IntFunction<CharStream> mapper = i -> CharStream.of((char) i, (char) (i + 1));
        List<Character> result = stream.flatMapToChar(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
        assertTrue(result.contains('c'));
    }

    @Test
    public void testFlatMapToShort() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<ShortStream> mapper = i -> ShortStream.of((short) i, (short) (i + 1));
        List<Short> result = stream.flatMapToShort(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains((short) 1));
        assertTrue(result.contains((short) 2));
        assertTrue(result.contains((short) 3));
    }

    @Test
    public void testFlatMapToFloat() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<FloatStream> mapper = i -> FloatStream.of(i, (float) (i + 0.5));
        List<Float> result = stream.flatMapToFloat(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
        assertTrue(result.contains(2.0f));
        assertTrue(result.contains(2.5f));
    }

    @Test
    public void testFlatMapToObjStream() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<Stream<String>> mapper = i -> Stream.of("A" + i, "B" + i);
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B1"));
        assertTrue(result.contains("A2"));
        assertTrue(result.contains("B2"));
    }

    @Test
    @DisplayName("Test flatMapToObj method")
    public void testFlatMapToObj() {
        Stream<String> flattened = parallelStream.flatMapToObj(i -> Stream.of("A" + i, "B" + i));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B10"));
    }

    @Test
    public void testFlatmapToObj() {
        List<String> result = createIntStream(1, 2, 3).flatmapToObj(i -> java.util.Arrays.asList("val" + i, "extra" + i)).toList();
        assertEquals(6, result.size());
        assertTrue(result.contains("val1"));
    }

    @Test
    public void testFlatMapToObj_largeArray() {
        // flatMapToObj parallel path with large array
        List<String> result = createIntStream(TEST_ARRAY).flatMapToObj(i -> Stream.of(new String[] { "v" + i })).toList();
        assertEquals(26, result.size());
        assertTrue(result.contains("v1"));
        assertTrue(result.contains("v26"));
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        // flatmapToObj parallel path with large array
        List<String> result = createIntStream(TEST_ARRAY).flatmapToObj(i -> Arrays.asList("a" + i, "b" + i)).toList();
        assertEquals(52, result.size());
        assertTrue(result.contains("a1"));
        assertTrue(result.contains("b26"));
    }

    // onEach parallel path with large array
    @Test
    public void testOnEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createIntStream(TEST_ARRAY).onEach(i -> count.incrementAndGet()).forEach(i -> {
        });
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testOnEach() {
        IntStream stream = createIntStream(TEST_ARRAY);
        List<Integer> consumed = new ArrayList<>();
        IntConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(i -> {
        });
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    // forEach parallel path with large array
    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger sum = new AtomicInteger(0);
        createIntStream(TEST_ARRAY).forEach(i -> sum.addAndGet(i));
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, sum.get());
    }

    @Test
    public void testForEachWithException() {
        IntStream stream = createIntStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(i -> {
                if (count.incrementAndGet() > 5) {
                    throw new RuntimeException("Test Exception");
                }
            });
        });
    }

    // toMap parallel path with large array
    @Test
    public void testToMap_ParallelPath() {
        Map<Integer, Integer> result = createIntStream(TEST_ARRAY).toMap(i -> i, i -> i * 2, (v1, v2) -> v1, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
        assertEquals(2, (int) result.get(1));
    }

    @Test
    public void testToMap_WithMergeAndSupplier() {
        Map<Integer, Integer> result = createIntStream(1, 2, 3, 1).toMap(n -> n, n -> n * 10, Integer::sum, java.util.HashMap::new);
        assertFalse(result.isEmpty());
        assertEquals(20, (int) result.get(1)); // 1*10 + 1*10 = 20
        assertEquals(20, (int) result.get(2));
    }

    @Test
    public void testGroupTo() {
        IntStream stream = createIntStream(new int[] { 1, 2, 1, 3, 2 });
        Map<String, List<Integer>> result = stream.groupTo(i -> String.valueOf(i), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of(1, 1), result.get("1"));
        assertEquals(List.of(2, 2), result.get("2"));
        assertEquals(List.of(3), result.get("3"));
    }

    // groupTo parallel path with large array
    @Test
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Integer>> result = createIntStream(TEST_ARRAY).groupTo(i -> i % 2 == 0, java.util.stream.Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
        assertEquals(13, result.get(true).size());
        assertEquals(13, result.get(false).size());
    }

    // Covers uncovered iterator-stream terminal branches without falling back to the array-backed implementation.
    @Test
    public void testReduceWithoutIdentityAndFindAny_IteratorBranch() {
        assertEquals(15, createIntStream(4, 2, 1, 3, 5).reduce(0, Integer::sum));

        OptionalInt reduced = createIntStream(4, 2, 1, 3, 5).reduce(Integer::sum);
        assertTrue(reduced.isPresent());
        assertEquals(15, reduced.get());

        OptionalInt anyOdd = createIntStream(4, 2, 1, 3, 5).findAny(i -> (i & 1) == 1);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == 1 || anyOdd.get() == 3 || anyOdd.get() == 5);

        OptionalInt notFound = createIntStream(4, 2, 1, 3, 5).findAny(i -> i > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        // Use TEST_ARRAY (26 elements) to ensure parallel path is exercised
        int sum = createIntStream(TEST_ARRAY).reduce(0, Integer::sum);
        assertEquals(351, sum); // sum of 1..26 = 351

        // reduce without identity - parallel branch
        OptionalInt opt = createIntStream(TEST_ARRAY).reduce(Integer::sum);
        assertTrue(opt.isPresent());
        assertEquals(351, opt.get());
    }

    @Test
    public void testReduceWithIdentity() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntBinaryOperator op = (i1, i2) -> i1 + i2;
        int result = stream.reduce(0, op);
        assertEquals(6, result);

        IntStream emptyStream = createIntStream(new int[] {});
        int emptyResult = emptyStream.reduce(0, op);
        assertEquals(0, emptyResult);
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        // Empty stream in parallel path: result is identity accumulated across threads
        // The implementation may return identity * maxThreadNum for the identity-based reduce
        int result = createIntStream(new int[0]).reduce(0, Integer::sum);
        assertEquals(0, result);

        OptionalInt opt = createIntStream(new int[0]).reduce(Integer::sum);
        assertFalse(opt.isPresent());
    }

    @Test
    public void testConstructor_withDefaultValues() {
        // Using parallel() with no explicit ParallelSettings triggers constructor with null/0 values
        IntStream stream = IntStream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20).parallel();
        int sum = stream.reduce(0, Integer::sum);
        assertEquals(210, sum);
    }

    @Test
    public void testReduceWithIdentity_SequentialFallback() {
        int result = IntStream.of(1, 2, 3)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .reduce(10, Integer::sum);

        assertEquals(16, result);
    }

    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals(72, createIntStream(21, 2, 4, 7, 6, 11, 8, 13).reduce(0, Integer::sum));

        OptionalInt reduced = createIntStream(21, 2, 4).reduce(Integer::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27, reduced.get());

        OptionalInt firstMatch = createIntStream(21, 2, 4, 7, 6, 11, 8, 13).findFirst(i -> {
            if (i == 21) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return i > 5 && (i & 1) == 1;
        });
        assertTrue(firstMatch.isPresent());
        assertEquals(21, firstMatch.get());

        OptionalInt anyMatch = createIntStream(21, 2, 4, 7, 6, 11, 8, 13).findAny(i -> i > 5 && (i & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        OptionalInt lastMatch = createIntStream(21, 2, 4, 7, 6, 11, 8, 13).findLast(i -> {
            if (i == 13) {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }

            return i > 5 && (i & 1) == 1;
        });
        assertTrue(lastMatch.isPresent());
        assertEquals(13, lastMatch.get());
    }

    @Test
    public void testCollect() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        List<Integer> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1, 2, 3), collectedList);
    }

    // collect parallel path with large array
    @Test
    public void testCollect_ParallelPath() {
        List<Integer> result = createIntStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
        assertHaveSameElements(N.toList(TEST_ARRAY), result);
    }

    @Test
    public void testAllMatch() {
        assertTrue(createIntStream(TEST_ARRAY).allMatch(i -> i >= 1 && i <= 26));
        assertFalse(createIntStream(TEST_ARRAY).allMatch(i -> i < 26));
        assertTrue(createIntStream(new int[] {}).allMatch(i -> false));
    }

    // anyMatch/noneMatch are uncovered in parallel iterator path
    @Test
    public void testAnyMatch() {
        assertTrue(createIntStream(1, 2, 3, 4, 5).anyMatch(i -> i > 4));
        assertFalse(createIntStream(1, 2, 3, 4, 5).anyMatch(i -> i > 10));
        assertFalse(createIntStream(new int[0]).anyMatch(i -> true));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createIntStream(1, 2, 3, 4, 5).noneMatch(i -> i > 10));
        assertFalse(createIntStream(1, 2, 3, 4, 5).noneMatch(i -> i > 4));
        assertTrue(createIntStream(new int[0]).noneMatch(i -> false));
    }

    // anyMatch/allMatch/noneMatch parallel path with large array
    @Test
    public void testMatchOperations_ParallelPath() {
        assertTrue(createIntStream(TEST_ARRAY).anyMatch(i -> i > 25));
        assertFalse(createIntStream(TEST_ARRAY).anyMatch(i -> i > 100));
        assertTrue(createIntStream(TEST_ARRAY).allMatch(i -> i >= 1 && i <= 26));
        assertFalse(createIntStream(TEST_ARRAY).allMatch(i -> i < 26));
        assertTrue(createIntStream(TEST_ARRAY).noneMatch(i -> i > 100));
        assertFalse(createIntStream(TEST_ARRAY).noneMatch(i -> i == 1));
    }

    @Test
    public void testFindFirst() {
        IntStream stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt result = stream.findFirst(i -> i == 1);
        assertTrue(result.isPresent());
        assertEquals(1, result.get());

        stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt notFound = stream.findFirst(i -> i == 10);
        assertFalse(notFound.isPresent());

        OptionalInt empty = createIntStream(new int[] {}).findFirst(i -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findFirst with predicate method")
    public void testFindFirstWithPredicate() throws Exception {
        OptionalInt result = parallelStream.findFirst(i -> i > 5);

        assertTrue(result.isPresent());
        assertEquals(6, result.getAsInt());

        parallelStream = createIntStream(TEST_ARRAY);
        result = parallelStream.findFirst(i -> i > 30);
        assertFalse(result.isPresent());

        parallelStream = createIntStream(TEST_ARRAY);
        result = parallelStream.findFirst(i -> i == 1);
        assertTrue(result.isPresent());
        assertEquals(1, result.getAsInt());
    }

    // findFirst/findAny/findLast parallel path with large array
    @Test
    public void testFindOperations_ParallelPath() {
        OptionalInt first = createIntStream(TEST_ARRAY).findFirst(i -> i > 20);
        assertTrue(first.isPresent());
        assertEquals(21, first.getAsInt());

        OptionalInt any = createIntStream(TEST_ARRAY).findAny(i -> i > 20);
        assertTrue(any.isPresent());
        assertTrue(any.getAsInt() > 20);

        OptionalInt last = createIntStream(TEST_ARRAY).findLast(i -> i < 5);
        assertTrue(last.isPresent());
        assertEquals(4, last.getAsInt());
    }

    @Test
    public void testFindLast() {
        IntStream stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt result = stream.findLast(i -> i == 1);
        assertTrue(result.isPresent());
        assertEquals(1, result.get());

        stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt notFound = stream.findLast(i -> i == 10);
        assertFalse(notFound.isPresent());

        OptionalInt empty = createIntStream(new int[] {}).findLast(i -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findLast with predicate method")
    public void testFindLastWithPredicate() throws Exception {
        OptionalInt result = parallelStream.findLast(i -> i < 5);

        assertTrue(result.isPresent());
        assertEquals(4, result.getAsInt());

        parallelStream = createIntStream(TEST_ARRAY);
        result = parallelStream.findLast(i -> i > 30);
        assertFalse(result.isPresent());

        parallelStream = createIntStream(TEST_ARRAY);
        result = parallelStream.findLast(i -> i == 10);
        assertTrue(result.isPresent());
        assertEquals(10, result.getAsInt());
    }

    @Test
    public void testZipWithTernaryOperator() {
        IntStream streamA = createIntStream(new int[] { 1, 2 });
        IntStream streamB = IntStream.of(10, 20);
        IntStream streamC = IntStream.of(100, 101);
        IntTernaryOperator zipper = (i1, i2, i3) -> i1 + i2 + i3;
        List<Integer> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals(1 + 10 + 100, result.get(0));
        assertEquals(2 + 20 + 101, result.get(1));
    }

    @Test
    @DisplayName("Test zipWith three streams with default values")
    public void testZipWithTernaryDefaults() {
        IntStream stream2 = createIntStream(new int[] { 10, 20 });
        IntStream stream3 = createIntStream(new int[] { 1, 2, 3, 4 });
        int[] result = parallelStream.zipWith(stream2, stream3, 0, 0, 1, (a, b, c) -> a + b + c).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(6, result[0]);
        assertEquals(6, result[1]);
        assertEquals(24, result[9]);
    }

    // zipWith(IntStream, IntBinaryOperator) is uncovered
    @Test
    public void testZipWith_TwoStreams() {
        List<Integer> result = createIntStream(1, 2, 3).zipWith(IntStream.of(10, 20, 30), Integer::sum).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11, result.get(0));
        assertEquals(22, result.get(1));
        assertEquals(33, result.get(2));
    }

    // zipWith(IntStream, int, int, IntBinaryOperator) is uncovered
    @Test
    public void testZipWith_TwoStreams_DefaultValues() {
        List<Integer> result = createIntStream(1, 2, 3).zipWith(IntStream.of(10, 20), 0, 0, Integer::sum).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(3, result.get(0)); // 3+0
        assertEquals(11, result.get(1));
        assertEquals(22, result.get(2));
    }

    // zipWith two streams parallel path with large array
    @Test
    public void testZipWithBinary_ParallelPath() {
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(TEST_ARRAY);
        List<Integer> result = a.zipWith(b, Integer::sum).sorted().toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertEquals(TEST_ARRAY[0] * 2, (int) result.get(0));
    }

    // zipWith three streams parallel path with large array
    @Test
    public void testZipWithTernary_ParallelPath() {
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(TEST_ARRAY);
        IntStream c = IntStream.of(TEST_ARRAY);
        long count = a.zipWith(b, c, (x, y, z) -> x + y + z).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    // zipWith two streams with defaults parallel path
    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        int[] shorter = Arrays.copyOf(TEST_ARRAY, 10);
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(shorter);
        List<Integer> result = a.zipWith(b, 0, -1, Integer::sum).toList();
        assertEquals(TEST_ARRAY.length, result.size());
    }

    // zipWith three streams with defaults parallel path
    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        int[] shorter = Arrays.copyOf(TEST_ARRAY, 10);
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(shorter);
        IntStream c = IntStream.of(shorter);
        long count = a.zipWith(b, c, 0, -1, -2, (x, y, z) -> x + y + z).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        IntStream streamA = createIntStream(new int[] { 1 });
        IntStream streamB = IntStream.of(10, 20);
        IntStream streamC = IntStream.of(100, 101, 102);
        int valA = 0;
        int valB = -1;
        int valC = -2;
        IntTernaryOperator zipper = (i1, i2, i3) -> {
            return i1 + i2 + i3;
        };
        List<Integer> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(1 + 10 + 100, result.get(1));
        assertEquals(0 + 20 + 101, result.get(2));
        assertEquals(0 + -1 + 102, result.get(0));
    }

    @Test
    @DisplayName("Test zipWith three streams with ternary operator")
    public void testZipWithTernary() {
        IntStream stream2 = createIntStream(new int[] { 10, 20, 30, 40, 50 });
        IntStream stream3 = createIntStream(new int[] { 100, 100, 100, 100, 100 });
        int[] result = parallelStream.zipWith(stream2, stream3, (a, b, c) -> (a + b) * c / 100).toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new int[] { 11, 22, 33, 44, 55 }, result);
    }

    @Test
    public void testZipWithTernaryDefaults_SequentialFallback() {
        List<Integer> result = IntStream.of(1, 2)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(IntStream.of(10), IntStream.of(100, 200, 300), 0, -1, -2, (x, y, z) -> x + y + z)
                .toList();

        assertEquals(Arrays.asList(111, 201, 299), result);
    }

    // isParallel should return true for a parallel iterator stream
    @Test
    public void testIsParallel() {
        assertTrue(createIntStream(TEST_ARRAY).isParallel());
    }

    @Test
    public void testSequential() {
        IntStream parallelStream = createIntStream(TEST_ARRAY);
        IntStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Integer> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        for (int i = 0; i < TEST_ARRAY.length; i++) {
            assertEquals(TEST_ARRAY[i], result.get(i));
        }
        parallelStream.close();
        sequentialStream.close();
    }

    // sequential() caching - call sequential() twice to ensure cached instance is returned
    @Test
    public void testSequential_Cached() {
        ParallelIteratorIntStream s = (ParallelIteratorIntStream) createIntStream(TEST_ARRAY);
        IntStream seq1 = s.sequential();
        IntStream seq2 = s.sequential();
        assertSame(seq1, seq2);
        seq1.close();
    }

    // maxThreadNum=1 triggers canBeSequential=true, using sequential fallback for all operations
    @Test
    public void testFilter_SequentialFallback_maxThreadNum1() {
        List<Integer> result = IntStream.of(1, 2, 3, 4, 5)
                .map(e -> e + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .filter(i -> i > 3)
                .toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(4));
        assertTrue(result.contains(5));
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelIteratorIntStream) createIntStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testCancelUncompletedThreadsIsPreserved() {
        try (ParallelIteratorIntStream stream = new ParallelIteratorIntStream(IntStream.of(1, 2, 3), false, testMaxThreadNum, SplitStrategy.ITERATOR, null,
                true, null)) {
            assertTrue(stream.cancelUncompletedThreads());

            try (IntStream prepended = stream.prepend(IntStream.of(0))) {
                assertTrue(prepended.cancelUncompletedThreads());
            }
        }
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorIntStream) createIntStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelIteratorIntStream) createIntStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    @DisplayName("Test method chaining")
    public void testMethodChaining() {
        List<String> result = parallelStream.filter(i -> i > 3)
                .map(i -> i * 2)
                .flatMapToObj(i -> Stream.of("Value: " + i, "Half: " + (i / 2)))
                .sorted()
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.contains("Value: 8"));
        assertTrue(result.contains("Half: 4"));
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        IntStream stream = createIntStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        IntStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    // onClose with single handler
    @Test
    public void testOnClose_SingleHandler() {
        IntStream stream = createIntStream(TEST_ARRAY);
        AtomicBoolean closed = new AtomicBoolean(false);
        IntStream withClose = stream.onClose(() -> closed.set(true));
        assertFalse(closed.get());
        withClose.close();
        assertTrue(closed.get());
    }

    // onClose with null handler is rejected
    @Test
    public void testOnClose_NullHandler() {
        IntStream stream = createIntStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testToMapAndGroupTo_SequentialFallback() {
        final Map<Integer, Integer> merged = IntStream.of(1, 2, 1)
                .map(i -> i + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .toMap(i -> i, i -> i * 10, Integer::sum, java.util.LinkedHashMap::new);

        assertEquals(2, merged.size());
        assertEquals(20, merged.get(1));
        assertEquals(20, merged.get(2));

        final Map<Boolean, List<Integer>> grouped = IntStream.of(1, 2, 3, 4)
                .map(i -> i + 0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .groupTo(i -> i % 2 == 0, Collectors.toList(), java.util.LinkedHashMap::new);

        assertEquals(Arrays.asList(1, 3), grouped.get(false));
        assertEquals(Arrays.asList(2, 4), grouped.get(true));
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final IntStream source = IntStream.of(com.landawn.abacus.util.IntIterator.of(new int[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testCollectWorkerContainersReceiveInterleavedElements() {
        final CountDownLatch secondTaken = new CountDownLatch(1);
        final CountDownLatch thirdTaken = new CountDownLatch(1);
        final CountDownLatch fourthTaken = new CountDownLatch(1);

        final com.landawn.abacus.util.IntList result = IntStream.of(com.landawn.abacus.util.IntIterator.of(0, 1, 2, 3))
                .parallel(2)
                .collect(com.landawn.abacus.util.IntList::new, (container, e) -> {
                    container.add(e);

                    try {
                        if (e == 0) {
                            assertTrue(secondTaken.await(5, TimeUnit.SECONDS));
                        } else if (e == 1) {
                            secondTaken.countDown();
                            assertTrue(thirdTaken.await(5, TimeUnit.SECONDS));
                            // Keep holding 1 until 3 was taken as well: otherwise this worker and its sibling race for
                            // the last element and the result depends on scheduling.
                            assertTrue(fourthTaken.await(5, TimeUnit.SECONDS));
                        } else if (e == 2) {
                            thirdTaken.countDown();
                        } else if (e == 3) {
                            fourthTaken.countDown();
                        }
                    } catch (final InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(ex);
                    }
                }, com.landawn.abacus.util.IntList::addAll);

        // The worker that took 0 also took 2 and 3 while its sibling was still holding 1.
        assertTrue(result.equals(com.landawn.abacus.util.IntList.of(0, 2, 3, 1)) || result.equals(com.landawn.abacus.util.IntList.of(1, 0, 2, 3)),
                result.toString());
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorIntStream g103Parallel(final int... values) {
        return new ParallelIteratorIntStream(com.landawn.abacus.util.IntIterator.of(values), false, 4, null, null, false, null);
    }

    private static int[] g103Values(final int size) {
        final int[] values = new int[size];

        for (int i = 0; i < size; i++) {
            values[i] = i;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final int[] values = g103Values(3000);
        final int threshold = values[1000];
        int firstMod7 = -1;

        for (int i = values.length - 1; i >= 0; i--) {
            if ((values[i]) % 7 == 5) {
                firstMod7 = i;
            }
        }

        for (int round = 0; round < 20; round++) {
            assertEquals(values[1000], g103Parallel(values).findFirst(v -> v >= threshold).get());
            assertEquals(values[firstMod7], g103Parallel(values).findFirst(v -> (v) % 7 == 5).get());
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
        final int[] values = g103Values(3000);
        final int threshold = values[1000];
        final int upper = values[10];
        int lastMod7 = -1;

        for (int i = 0; i < values.length; i++) {
            if ((values[i]) % 7 == 5) {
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
            assertEquals(values[lastMod7], g103Parallel(values).findLast(v -> (v) % 7 == 5).get());
        }

        assertFalse(g103Parallel(values).findLast(v -> false).isPresent());
        assertFalse(g103Parallel().findLast(v -> true).isPresent());
        assertEquals(values[7], g103Parallel(values[7]).findLast(v -> true).get());
    }

    // G103-01: a predicate failure is still rethrown from the parallel findFirst/findLast
    @Test
    public void testFindFirstFindLast_predicateFailurePropagates() {
        final int[] values = g103Values(3000);
        final int failAt = values[1500];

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
        final int[] source = new int[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = i % 26 + 3;
        }

        final java.util.function.IntFunction<int[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new int[0];
                case 2:
                    return new int[] { v };
                default:
                    return new int[] { v, (v + 100), -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final int[] expected = IntStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 38 : 32, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final int[] actual = new ParallelIteratorIntStream(com.landawn.abacus.util.IntIterator.of(source, from, to), false, threads, strategy, null,
                            false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final int[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorIntStream(com.landawn.abacus.util.IntIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new int[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 7, 7, 7, 7 },
                new ParallelIteratorIntStream(com.landawn.abacus.util.IntIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new int[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorIntStream(com.landawn.abacus.util.IntIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new int[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static IntStream seq12(final int... a) {
        return new ParallelIteratorIntStream(IntIterator.of(a), false, 1, null, null, false, null);
    }

    private static IntStream par(final int... a) {
        return new ParallelIteratorIntStream(IntIterator.of(a), false, 4, null, null, false, null);
    }

    @Test
    public void testZeroThreadNumUsesDefault() {
        final IntStream s = new ParallelIteratorIntStream(IntIterator.of(1, 2, 3), false, 0, null, null, false, null);
        assertEquals(6, s.sum());
    }

    @Test
    public void testSequentialFallbacks() {
        final IntList seen = new IntList();
        assertArrayEquals(new int[] { 1, 2 }, seq12(1, 2).onEach(seen::add).toArray());
        assertArrayEquals(new int[] { 1, 2 }, seen.toArray());

        final List<Integer> out = new ArrayList<>();
        seq12(3, 4).forEach(out::add);
        assertEquals(Arrays.asList(3, 4), out);

        assertEquals(6, seq12(1, 2, 3).reduce(Integer::sum).getAsInt());
        assertEquals(Arrays.asList(1, 2), seq12(1, 2).collect(ArrayList<Integer>::new, ArrayList::add, ArrayList::addAll));
        assertTrue(seq12(1, 2).anyMatch(x -> x == 2));
        assertTrue(seq12(1, 2).allMatch(x -> x > 0));
        assertTrue(seq12(1, 2).noneMatch(x -> x > 2));
        assertEquals(2, seq12(1, 2, 3).findFirst(x -> x > 1).getAsInt());
        assertEquals(3, seq12(3).findAny(x -> x > 1).getAsInt());
        assertEquals(3, seq12(1, 2, 3).findLast(x -> x > 1).getAsInt());
        assertFalse(seq12(1).findLast(x -> x > 1).isPresent());

        assertArrayEquals(new int[] { 11, 22 }, seq12(1, 2).zipWith(IntStream.of(10, 20), Integer::sum).toArray());
        assertArrayEquals(new int[] { 111, 222 }, seq12(1, 2).zipWith(IntStream.of(10, 20), IntStream.of(100, 200), (a, b, c) -> a + b + c).toArray());
        assertArrayEquals(new int[] { 11, 2 + 99 }, seq12(1, 2).zipWith(IntStream.of(10), 0, 99, Integer::sum).toArray());
    }

    @Test
    public void testParallelFlatMapWithNullMappedStreams() {
        final int[] r = par(1, 2, 3).flatMap(x -> x == 2 ? null : IntStream.of(x, x)).sorted().toArray();
        assertArrayEquals(new int[] { 1, 1, 3, 3 }, r);
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final int[] source = new int[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1;
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final IntStream stream = new ParallelIteratorIntStream(IntIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final int[] arr = new int[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final IntIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextInt();
            stream.close();

            while (iter.hasNext()) {
                iter.nextInt();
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

        final IntStream a = new ParallelIteratorIntStream(IntIterator.of(1, 2), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final IntStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(IntStream.of(10, 20), (x, y) -> blockOnSecondInt(x, x + y, workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(IntStream.of(10, 20), IntStream.of(100, 200),
                    (x, y, z) -> blockOnSecondInt(x, x + y + z, workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(IntStream.of(10), 0, 99, (x, y) -> blockOnSecondInt(x, x + y, workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(IntStream.of(10), IntStream.of(100), 0, 99, 999,
                    (x, y, z) -> blockOnSecondInt(x, x + y + z, workerBlocked, release, workerInterrupted));
        }

        try {
            final IntIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextInt();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static int blockOnSecondInt(final int x, final int result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == 2) {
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
        final Throwables.IntFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 3) {
                throw new IOException("key io failure");
            }
            return "k" + v;
        };
        final IOException keyEx = assertThrows(IOException.class,
                () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnKeyEx.set(true)).toMap(failingKeyMapper, v -> v, Integer::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.IntFunction<Integer, IOException> failingValueMapper = v -> {
            if (v == 2) {
                throw new IOException("value io failure");
            }
            return v;
        };
        final IOException valueEx = assertThrows(IOException.class,
                () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnValueEx.set(true)).toMap(v -> "k" + v, failingValueMapper, Integer::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + v, v -> v, Integer::sum, () -> (HashMap<String, Integer>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPathsAndNullableContainer() {
        // Downstream collector accessor throwing closes source stream before workers start.
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Integer, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Integer> accumulator() {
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
                () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnAccessor.set(true)).groupTo(v -> "k" + v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        // Null mapFactory result closes source stream.
        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + v, Collectors.toList(), () -> (HashMap<String, List<Integer>>) null));
        assertTrue(closedOnNullMap.get());

        // Null keyMapper result in parallel mode groups under the null key and closes source stream.
        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Integer>> nullKeyGroups = createIntStream(1, 2, 3, 4).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 2 ? null : "k" + v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList(2), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        // Checked exception from keyMapper propagates and closes source stream.
        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.IntFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 3) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + v;
        };
        final IOException checkedEx = assertThrows(IOException.class,
                () -> createIntStream(1, 2, 3, 4).onClose(() -> closedOnCheckedEx.set(true)).groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());

        // Nullable downstream container with non-IDENTITY_FINISH finisher works across parallel workers.
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accumulatedCount = new AtomicInteger();
        final Collector<Integer, Object, String> nullableContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (acc, val) -> accumulatedCount.incrementAndGet(), (left, right) -> null, acc -> "count=" + accumulatedCount.get());

        final int[] many = new int[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = i + 1;
        }
        final Map<String, String> grouped = createIntStream(many).groupTo(v -> "all", nullableContainerCollector, HashMap::new);
        assertEquals("count=40", grouped.get("all"));
        // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
        assertEquals(many.length, supplierCalls.get(), "Supplier is invoked again for every element while it returns null");
    }

    // mode 0: mapped.iteratorEx() throws; mode 1: the mapped iterator's hasNext() throws; mode 2: its nextXxx() throws.
    // In every case the worker must close the mapped stream at once instead of leaving it to the outer close().
    @Test
    public void testFlatMapAndFlatMapToLongObjCloseMappedStreamOnFailure() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMap boom mode=" + mode);
                final IntStream outer = new ParallelIteratorIntStream(IntIterator.of(1, 2), false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
                    if (v != 1) {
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

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final IntIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextInt();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToLong boom mode=" + mode);
                final LongStream outer = new ParallelIteratorIntStream(IntIterator.of(1, 2), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToLong(v -> {
                            if (v != 1) {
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

                assertMappedStreamClosedOnFailure("flatMapToLong mode=" + mode, primary, innerClosed, () -> {
                    final LongIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextLong();
                    }
                }, outer::close);
            }

            if (mode != 0) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorIntStream(IntIterator.of(1, 2), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToObj(v -> {
                            if (v != 1) {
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
            assertSame(primary, thrown, label);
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
        final IntIterator source = new IntIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 1000;
            }

            @Override
            public int nextInt() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch mappersBlocked = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch lateClosed = new CountDownLatch(2);
        final AtomicInteger lateOpened = new AtomicInteger();

        final IntStream outer = new ParallelIteratorIntStream(source, false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
            if (v == 1) {
                return IntStream.of(100);
            }

            mappersBlocked.countDown();

            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            lateOpened.incrementAndGet();
            return IntStream.of(v).onClose(lateClosed::countDown);
        });

        try {
            final IntIterator iter = outer.iterator();
            assertTrue(iter.hasNext());
            assertEquals(100, iter.nextInt());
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
     * Parallel takeWhile re-checks {@code hasMore} after it gets the source monitor. Worker B passes the unsynchronized
     * check and then blocks on the monitor (held by this test) while worker A's predicate rejects element 1 and ends the
     * stream. When B gets the monitor it must stop without pulling (and emitting) another source element.
     */
    @Test
    @Timeout(30)
    public void testTakeWhileWorkerBlockedOnSourceDoesNotPullAfterBoundary() throws Exception {
        final AtomicInteger pulled = new AtomicInteger();
        final IntIteratorEx source = new IntIteratorEx() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 10;
            }

            @Override
            public int nextInt() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch aInPredicate = new CountDownLatch(1);
        final CountDownLatch bInPredicate = new CountDownLatch(1);
        final CountDownLatch releaseA = new CountDownLatch(1);
        final CountDownLatch releaseB = new CountDownLatch(1);
        final AtomicReference<Thread> threadA = new AtomicReference<>();
        final AtomicReference<Thread> threadB = new AtomicReference<>();
        final AtomicBoolean aPredicateReturned = new AtomicBoolean();
        final ExecutorService workerPool = Executors.newFixedThreadPool(2);
        final ExecutorService consumerPool = Executors.newSingleThreadExecutor();

        try {
            final IntStream taken = new ParallelIteratorIntStream(source, false, 2, SplitStrategy.ITERATOR, new AsyncExecutor(workerPool), false, null)
                    .takeWhile(v -> {
                        if (v == 1) {
                            threadA.set(Thread.currentThread());
                            aInPredicate.countDown();
                            awaitLatch(releaseA);
                            aPredicateReturned.set(true);
                            return false;
                        } else if (v == 2) {
                            threadB.set(Thread.currentThread());
                            bInPredicate.countDown();
                            awaitLatch(releaseB);
                        }

                        return true;
                    });

            final Future<int[]> result = consumerPool.submit(() -> taken.toArray());

            assertTrue(aInPredicate.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker that takes element 1");
            assertTrue(bInPredicate.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker that takes element 2");
            assertEquals(2, pulled.get());

            synchronized (source) {
                // B emits 2 and comes back for another element: it passes the hasMore check and blocks on this monitor.
                releaseB.countDown();
                waitUntil(() -> threadB.get().getState() == Thread.State.BLOCKED, "worker B blocked on the source monitor");

                // A rejects 1, which ends the stream; A's task has finished once its pool thread is idle again.
                releaseA.countDown();
                waitUntil(
                        () -> aPredicateReturned.get()
                                && (threadA.get().getState() == Thread.State.WAITING || threadA.get().getState() == Thread.State.TIMED_WAITING),
                        "worker A finished after rejecting element 1");
            }

            final int[] values = result.get(10, TimeUnit.SECONDS);

            assertEquals(2, pulled.get(), "A worker that waited for the source monitor while the boundary was found must not pull another element");
            assertArrayEquals(new int[] { 2 }, values);
        } finally {
            releaseA.countDown();
            releaseB.countDown();
            workerPool.shutdownNow();
            consumerPool.shutdownNow();
        }
    }

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for the test to release the worker");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for the test to release the worker", e);
        }
    }

    private static void waitUntil(final BooleanSupplier condition, final String what) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }

            Thread.sleep(1);
        }
    }

    @Test
    public void testWave7Fixes_infiniteWorkersStopOnCloseAndFailureAndZipWithInlineExecutor() throws Exception {
        // All 4 zipWith overloads complete without deadlocking on Runnable::run inline executor when > queue capacity
        final int n = 250;
        final int[] data = new int[n];
        for (int i = 0; i < n; i++) {
            data[i] = i;
        }
        assertEquals(n, IntStream.of(IntIterator.of(data)).parallel(2, Runnable::run).zipWith(IntStream.of(IntIterator.of(data)), Integer::sum).count());
        assertEquals(n,
                IntStream.of(IntIterator.of(data))
                        .parallel(2, Runnable::run)
                        .zipWith(IntStream.of(IntIterator.of(data)), IntStream.of(IntIterator.of(data)), (a, b, c) -> a + b + c)
                        .count());
        assertEquals(n,
                IntStream.of(IntIterator.of(new int[] { 1 }))
                        .parallel(2, Runnable::run)
                        .zipWith(IntStream.of(IntIterator.of(data)), 0, 0, Integer::sum)
                        .count());
        assertEquals(n,
                IntStream.of(IntIterator.of(new int[] { 1 }))
                        .parallel(2, Runnable::run)
                        .zipWith(IntStream.of(IntIterator.of(new int[] { 2, 3 })), IntStream.of(IntIterator.of(data)), 0, 0, 0, (a, b, c) -> a + b + c)
                        .count());

        // Infinite filter / flatMapArray / flatMap terminate workers promptly on early first() close (no leaked spinning thread!)
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            final java.util.concurrent.atomic.AtomicBoolean once = new java.util.concurrent.atomic.AtomicBoolean(true);
            assertEquals(1, IntStream.generate(() -> once.compareAndSet(true, false) ? 1 : 0).parallel(2, pool).filter(v -> v == 1).first().get());

            final java.util.concurrent.atomic.AtomicBoolean onceArr = new java.util.concurrent.atomic.AtomicBoolean(true);
            assertEquals(7,
                    IntStream.generate(() -> onceArr.compareAndSet(true, false) ? 7 : 0)
                            .parallel(2, pool)
                            .flatMapArray(v -> v == 7 ? new int[] { 7 } : com.landawn.abacus.util.N.EMPTY_INT_ARRAY)
                            .first()
                            .get());

            final java.util.concurrent.atomic.AtomicBoolean onceFail = new java.util.concurrent.atomic.AtomicBoolean(true);
            final IntStream failingFlatMap = IntStream.generate(() -> 1).parallel(2, pool).flatMap(v -> {
                if (onceFail.compareAndSet(true, false)) {
                    throw new RuntimeException("worker boom");
                }
                return IntStream.empty();
            });
            assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testDropWhileFailureAndFlatMapCloseAndCollectionFailureStopWorkers() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            // 1. dropWhile predicate failure stops sibling workers; early first() stops workers on infinite source
            final java.util.concurrent.atomic.AtomicInteger laterTests = new java.util.concurrent.atomic.AtomicInteger();
            final IntStream sDrop = IntStream.of(com.landawn.abacus.util.IntIterator.of(1, 2, 3, 4, 5, 6, 7, 8)).parallel(4, pool);
            assertThrows(RuntimeException.class, () -> sDrop.dropWhile(x -> {
                if (x == 1) {
                    throw new RuntimeException("dropWhile boom");
                }
                laterTests.incrementAndGet();
                return x < 3;
            }).first());
            assertEquals(0, laterTests.get());

            final java.util.concurrent.atomic.AtomicInteger genCount = new java.util.concurrent.atomic.AtomicInteger();
            assertEquals(5, IntStream.generate(genCount::incrementAndGet).parallel(2, pool).dropWhile(x -> x < 5).first().get());

            // 2. Exhausted mapped sub-stream onClose failure stops workers on infinite generate(...)
            final java.util.concurrent.atomic.AtomicBoolean onceCloseFail = new java.util.concurrent.atomic.AtomicBoolean(true);
            final IntStream closeFailStream = IntStream.generate(() -> 1).parallel(2, pool).flatMap(v -> {
                if (onceCloseFail.compareAndSet(true, false)) {
                    return IntStream.of(10).onClose(() -> {
                        throw new IllegalStateException("sub-stream close boom");
                    });
                }
                return IntStream.empty();
            });
            assertThrows(IllegalStateException.class, closeFailStream::toArray);

            // 3. Rejected adoption (!mappedStream.adopt(mapped)) when mapped.close() throws leaves worker iterator exhausted
            final java.util.concurrent.atomic.AtomicReference<IntStream> outerRef = new java.util.concurrent.atomic.AtomicReference<>();
            final IllegalStateException closeEx = new IllegalStateException("rejected close boom");
            final IntStream rejectedStream = IntStream.of(com.landawn.abacus.util.IntIterator.of(1, 2, 3)).parallel(1, Runnable::run).flatMap(v -> {
                outerRef.get().close();
                return IntStream.of(v).onClose(() -> {
                    throw closeEx;
                });
            });
            outerRef.set(rejectedStream);
            final IntIteratorEx workerIter = rejectedStream.iteratorEx();
            org.junit.jupiter.api.Assertions.assertSame(closeEx, assertThrows(IllegalStateException.class, workerIter::hasNext));
            assertFalse(workerIter.hasNext());

            // 4. flatmap / flatmapToObj failing Collection.iterator().next() stops sibling workers on infinite source
            final java.util.concurrent.atomic.AtomicBoolean onceCollFail = new java.util.concurrent.atomic.AtomicBoolean(true);
            final IntStream failingFlatmap = IntStream.generate(() -> 1).parallel(2, pool).flatmap(v -> {
                if (onceCollFail.compareAndSet(true, false)) {
                    return new java.util.AbstractCollection<Integer>() {
                        @Override
                        public int size() {
                            return 1;
                        }

                        @Override
                        public java.util.Iterator<Integer> iterator() {
                            return new java.util.Iterator<Integer>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public Integer next() {
                                    throw new IllegalStateException("coll next boom");
                                }
                            };
                        }
                    };
                }
                return java.util.Collections.<Integer> emptyList();
            });
            assertThrows(IllegalStateException.class, () -> failingFlatmap.iterator().hasNext());

            final java.util.concurrent.atomic.AtomicBoolean onceObjCollFail = new java.util.concurrent.atomic.AtomicBoolean(true);
            final Stream<String> failingFlatmapToObj = IntStream.generate(() -> 1).parallel(2, pool).<String> flatmapToObj(v -> {
                if (onceObjCollFail.compareAndSet(true, false)) {
                    return new java.util.AbstractCollection<String>() {
                        @Override
                        public int size() {
                            return 1;
                        }

                        @Override
                        public java.util.Iterator<String> iterator() {
                            return new java.util.Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public String next() {
                                    throw new IllegalStateException("obj coll next boom");
                                }
                            };
                        }
                    };
                }
                return java.util.Collections.<String> emptyList();
            });
            assertThrows(IllegalStateException.class, () -> failingFlatmapToObj.iterator().hasNext());

            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.List<String> res = IntStream.of(com.landawn.abacus.util.IntIterator.of(1, 2, 3, 4))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(v -> v == 2 ? null : (v == 3 ? new String[0] : new String[] { "a" + v, "b" + v }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("a1", "a4", "b1", "b4"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> IntStream.generate(seq::incrementAndGet).limit(1_000_000).parallel(3).flatMapArrayToObj(v -> {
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
