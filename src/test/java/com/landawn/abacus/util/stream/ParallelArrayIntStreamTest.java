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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntBinaryOperator;
import com.landawn.abacus.util.function.IntConsumer;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.function.IntPredicate;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToCharFunction;
import com.landawn.abacus.util.function.IntToDoubleFunction;
import com.landawn.abacus.util.function.IntToFloatFunction;
import com.landawn.abacus.util.function.IntToLongFunction;
import com.landawn.abacus.util.function.IntToShortFunction;
import com.landawn.abacus.util.function.IntUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayIntStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;

    private static final int[] TEST_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26 };
    private static final int[] DEFAULT_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

    private IntStream parallelStream;

    protected IntStream createIntStream(int... elements) {
        return IntStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected IntStream createIteratorSplitStrategyIntStream(int... elements) {
        return new ParallelArrayIntStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        parallelStream = createIntStream(DEFAULT_ARRAY);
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

    // Covers the iterator-based terminal-operation branch in ParallelArrayIntStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals(15, createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).reduce(0, Integer::sum));

        OptionalInt reduced = createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).reduce(Integer::sum);
        assertTrue(reduced.isPresent());
        assertEquals(15, reduced.get());

        OptionalInt firstOdd = createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).findFirst(i -> (i & 1) == 1);
        assertTrue(firstOdd.isPresent());
        assertEquals(1, firstOdd.get());

        OptionalInt anyOdd = createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).findAny(i -> (i & 1) == 1);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == 1 || anyOdd.get() == 3 || anyOdd.get() == 5);

        OptionalInt lastOdd = createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).findLast(i -> (i & 1) == 1);
        assertTrue(lastOdd.isPresent());
        assertEquals(5, lastOdd.get());

        OptionalInt notFound = createIteratorSplitStrategyIntStream(4, 2, 1, 3, 5).findAny(i -> i > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        IntStream stream = createIntStream(TEST_ARRAY);
        IntPredicate predicate = i -> i > 13;
        List<Integer> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains(14));
        assertFalse(result.contains(1));
    }

    @Test
    @DisplayName("Test complex parallel operations")
    public void testComplexParallelOperations() {
        int[] result = parallelStream.filter(i -> i % 2 == 0).map(i -> i * 2).sorted().toArray();

        assertArrayEquals(new int[] { 4, 8, 12, 16, 20 }, result);

        parallelStream = createIntStream(new int[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 });
        int sum = parallelStream.map(i -> i * 2).reduce(0, Integer::sum);

        assertEquals(110, sum);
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
    @DisplayName("Test parallel stream state after operations")
    public void testStreamStateAfterOperations() {
        parallelStream.count();

        assertThrows(IllegalStateException.class, () -> {
            parallelStream.filter(i -> i > 5).count();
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
    public void testDropWhile() {
        IntStream stream = createIntStream(TEST_ARRAY);
        IntPredicate predicate = i -> i < 4;
        List<Integer> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains(4));
        assertFalse(result.contains(3));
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

    @Test
    public void testMapToChar() {
        IntStream stream = createIntStream(new int[] { 97, 98, 99 });
        IntToCharFunction mapper = i -> (char) i;
        List<Character> result = stream.mapToChar(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
        assertTrue(result.contains('c'));
    }

    @Test
    public void testMapToChar_empty() {
        parallelStream = createIntStream(new int[] {});
        char[] result = parallelStream.mapToChar(i -> (char) i).toArray();
        assertEquals(0, result.length);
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
    public void testMapToByte_empty() {
        parallelStream = createIntStream(new int[] {});
        byte[] result = parallelStream.mapToByte(i -> (byte) i).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToShort() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntToShortFunction mapper = i -> (short) (i * 100);
        List<Short> result = stream.mapToShort(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains((short) 100));
        assertTrue(result.contains((short) 200));
        assertTrue(result.contains((short) 300));
    }

    @Test
    public void testMapToShort_empty() {
        parallelStream = createIntStream(new int[] {});
        short[] result = parallelStream.mapToShort(i -> (short) i).toArray();
        assertEquals(0, result.length);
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
    public void testMapToFloat() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntToFloatFunction mapper = i -> i / 2.0f;
        List<Float> result = stream.mapToFloat(mapper).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(0.5f));
        assertTrue(result.contains(1.0f));
        assertTrue(result.contains(1.5f));
    }

    @Test
    public void testMapToFloat_SequentialFallback_SingleElement() {
        List<Float> result = createIntStream(new int[] { 4 }).mapToFloat(i -> i * 0.5f).toList();
        assertEquals(1, result.size());
        assertEquals(2.0f, result.get(0), 0.001f);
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
    public void testMapToDouble_SequentialFallback_SingleElement() {
        List<Double> result = createIntStream(new int[] { 3 }).mapToDouble(i -> i * 1.5).toList();
        assertEquals(1, result.size());
        assertEquals(4.5, result.get(0), 0.001);
    }

    @Test
    public void testMapToObj() {
        IntStream stream = createIntStream(TEST_ARRAY);
        IntFunction<String> mapper = i -> "Int_" + i;
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("Int_1"));
        assertTrue(result.contains("Int_26"));
    }

    @Test
    public void testMapToObj_SequentialFallback_SingleElement() {
        List<String> result = createIntStream(new int[] { 42 }).mapToObj(i -> "val_" + i).toList();
        assertEquals(1, result.size());
        assertEquals("val_42", result.get(0));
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

    @Test
    public void testFlatMapIntArray() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<int[]> mapper = i -> new int[] { i, i + 10 };
        List<Integer> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(11));
        assertTrue(result.contains(2));
        assertTrue(result.contains(12));
    }

    @Test
    @DisplayName("Test flatmap with array method")
    public void testFlatmapArray() {
        IntStream flattened = parallelStream.flatMapArray(i -> new int[] { i, i * 2 });
        int[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createIntStream(new int[] { 1, 2, 3 });
        flattened = parallelStream.flatMapArray(i -> i % 2 == 0 ? new int[] { i } : new int[0]);
        assertArrayEquals(new int[] { 2 }, flattened.toArray());
    }

    // Tests covering parallel code paths with large array (to bypass canBeSequential)

    @Test
    public void testFlatMap_ParallelPath() {
        // Use TEST_ARRAY (26 elements) to force the parallel path
        long count = createIntStream(TEST_ARRAY).flatMap(i -> IntStream.of(i, i * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapArray(i -> new int[] { i, i * 10 }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatmap(i -> Arrays.asList(i, i * 10)).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback
        int[] r = createIntStream(new int[] { 1, 2 }).flatmap(i -> Arrays.asList(i, i * 10)).toArray();
        java.util.Arrays.sort(r);
        assertArrayEquals(new int[] { 1, 2, 10, 20 }, r);

        // empty
        assertEquals(0, createIntStream(new int[] {}).flatmap(i -> Arrays.asList((Integer) i)).count());
        assertEquals(0, createIntStream(TEST_ARRAY).flatmap(i -> java.util.Collections.<Integer> emptyList()).count());
        assertEquals(0, createIntStream(TEST_ARRAY).flatmap(i -> (java.util.Collection<Integer>) null).count());

        // null elements -> 0
        int[] withNulls = createIntStream(new int[] { 1, 2 }).flatmap(i -> Arrays.asList((Integer) null, i)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new int[] { 0, 0, 1, 2 }, withNulls);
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
    public void testFlatmap_SequentialFallback_SingleElement() {
        List<Integer> result = createIntStream(new int[] { 3 }).flatMapArray(i -> new int[] { i, i * 10 }).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(3));
        assertTrue(result.contains(30));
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
    public void testFlatMapToChar_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToChar(i -> CharStream.of((char) i)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToChar_SequentialFallback_SingleElement() {
        List<Character> result = createIntStream(new int[] { 65 }).flatMapToChar(i -> CharStream.of((char) i)).toList();
        assertEquals(1, result.size());
        assertEquals(Character.valueOf('A'), result.get(0));
    }

    @Test
    public void testFlatMapToByte() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<ByteStream> mapper = i -> ByteStream.of((byte) i, (byte) (i + 1));
        List<Byte> result = stream.flatMapToByte(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains((byte) 1));
        assertTrue(result.contains((byte) 2));
        assertTrue(result.contains((byte) 3));
    }

    @Test
    public void testFlatMapToByte_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToByte(i -> ByteStream.of((byte) i)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToByte_SequentialFallback_SingleElement() {
        List<Byte> result = createIntStream(new int[] { 5 }).flatMapToByte(i -> ByteStream.of((byte) i)).toList();
        assertEquals(1, result.size());
        assertEquals(Byte.valueOf((byte) 5), result.get(0));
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
    public void testFlatMapToShort_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToShort(i -> ShortStream.of((short) i)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToShort_SequentialFallback_SingleElement() {
        List<Short> result = createIntStream(new int[] { 10 }).flatMapToShort(i -> ShortStream.of((short) i)).toList();
        assertEquals(1, result.size());
        assertEquals(Short.valueOf((short) 10), result.get(0));
    }

    @Test
    public void testFlatMapToLong() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<LongStream> mapper = i -> LongStream.of(i, i + 1);
        List<Long> result = stream.flatMapToLong(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1L));
        assertTrue(result.contains(2L));
        assertTrue(result.contains(3L));
    }

    @Test
    public void testFlatMapToLong_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToLong(i -> LongStream.of((long) i)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToLong_SequentialFallback_SingleElement() {
        List<Long> result = createIntStream(new int[] { 9 }).flatMapToLong(i -> LongStream.of((long) i)).toList();
        assertEquals(1, result.size());
        assertEquals(Long.valueOf(9L), result.get(0));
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
    public void testFlatMapToFloat_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToFloat(i -> FloatStream.of((float) i)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToFloat_SequentialFallback_SingleElement() {
        List<Float> result = createIntStream(new int[] { 2 }).flatMapToFloat(i -> FloatStream.of((float) i)).toList();
        assertEquals(1, result.size());
        assertEquals(Float.valueOf(2.0f), result.get(0));
    }

    @Test
    public void testFlatMapToDouble() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<DoubleStream> mapper = i -> DoubleStream.of(i, i + 0.5);
        List<Double> result = stream.flatMapToDouble(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1.0));
        assertTrue(result.contains(1.5));
        assertTrue(result.contains(2.0));
        assertTrue(result.contains(2.5));
    }

    @Test
    public void testFlatMapToDouble_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToDouble(i -> DoubleStream.of((double) i)).count();
        assertEquals(26, count);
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
    public void testFlatMapToObjCollection() {
        IntStream stream = createIntStream(new int[] { 1, 2 });
        IntFunction<Collection<String>> mapper = i -> {
            List<String> list = new ArrayList<>();
            list.add("X" + i);
            list.add("Y" + i);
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
        Stream<String> flattened = parallelStream.flatMapToObj(i -> Stream.of("A" + i, "B" + i));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B10"));
    }

    @Test
    @DisplayName("Test flatmapToObj with collection method")
    public void testFlatmapToObjCollection() {
        Stream<Integer> flattened = parallelStream.flatmapToObj(i -> Arrays.asList(Integer.valueOf(i), Integer.valueOf(i * 10)));
        List<Integer> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertEquals(Integer.valueOf(1), result.get(0));
        assertEquals(Integer.valueOf(100), result.get(19));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatMapToObj(i -> Stream.of(i, i * 10)).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createIntStream(TEST_ARRAY).flatmapToObj(i -> java.util.Arrays.asList(i, i * 10)).count();
        assertEquals(52, count);
    }

    // onEach parallel path with large array via peek alias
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

    @Test
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger sum = new AtomicInteger(0);
        createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).forEach(i -> sum.addAndGet(i));
        assertEquals(15, sum.get());
    }

    @Test
    public void testForEach() {
        IntStream stream = createIntStream(TEST_ARRAY);
        List<Integer> consumed = new ArrayList<>();
        IntConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.forEach(action);
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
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

    @Test
    @DisplayName("Test thread safety")
    public void testThreadSafety() throws Exception {
        AtomicInteger counter = new AtomicInteger(0);

        parallelStream.forEach(i -> {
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
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        Map<String, String> result = stream.toMap(i -> String.valueOf(i), i -> "Value_" + i, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("Value_1", result.get("1"));
        assertEquals("Value_2", result.get("2"));
        assertEquals("Value_3", result.get("3"));
    }

    // toMap with large array forces parallel path
    @Test
    public void testToMap_ParallelPath() {
        Map<Integer, Integer> result = createIntStream(TEST_ARRAY).toMap(i -> i, i -> i * 2, (v1, v2) -> v1, ConcurrentHashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
        assertEquals(2, (int) result.get(1));
        assertEquals(TEST_ARRAY[TEST_ARRAY.length - 1] * 2, (int) result.get(TEST_ARRAY[TEST_ARRAY.length - 1]));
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

    // groupTo with large array forces parallel path
    @Test
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Integer>> result = createIntStream(TEST_ARRAY).groupTo(i -> i % 2 == 0, java.util.stream.Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(13, result.get(true).size());
        assertEquals(13, result.get(false).size());
    }

    @Test
    @DisplayName("Test with large arrays")
    public void testLargeArrays() {
        int[] largeArray = new int[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i + 1;
        }

        parallelStream = createIntStream(largeArray);

        int sum = parallelStream.reduce(0, Integer::sum);
        assertEquals(500500, sum);

        parallelStream = createIntStream(largeArray);
        long evenCount = parallelStream.filter(i -> i % 2 == 0).count();
        assertEquals(500, evenCount);
    }

    @Test
    public void testReduce_WithIdentity_ParallelPath() {
        int result = createIntStream(TEST_ARRAY).reduce(0, Integer::sum);
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        com.landawn.abacus.util.u.OptionalInt result = createIntStream(TEST_ARRAY).reduce(Integer::sum);
        assertTrue(result.isPresent());
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result.getAsInt());
    }

    @Test
    public void testReduceWithIdentity() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntBinaryOperator op = (i1, i2) -> i1 + i2;
        int result = stream.reduce(0, op);
        assertEquals(6, result);

        IntStream emptyStream = createIntStream(new int[] {});
        int emptyResult = emptyStream.reduce(100, op);
        assertEquals(100, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        IntStream stream = createIntStream(new int[] { 1, 2, 3 });
        IntBinaryOperator accumulator = (i1, i2) -> i1 + i2;
        OptionalInt result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals(6, result.get());

        IntStream emptyStream = createIntStream(new int[] {});
        OptionalInt emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    @DisplayName("Test overflow scenarios")
    public void testOverflowScenarios() {
        parallelStream = createIntStream(new int[] { Integer.MAX_VALUE - 1, 1, 1 });

        assertEquals(Integer.MIN_VALUE, parallelStream.reduce(0, Integer::sum));
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals(72, createIteratorSplitStrategyIntStream(21, 2, 4, 7, 6, 11, 8, 13).reduce(0, Integer::sum));

        OptionalInt reduced = createIteratorSplitStrategyIntStream(21, 2, 4).reduce(Integer::sum);
        assertTrue(reduced.isPresent());
        assertEquals(27, reduced.get());

        OptionalInt firstMatch = createIteratorSplitStrategyIntStream(21, 2, 4, 7, 6, 11, 8, 13).findFirst(i -> {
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

        OptionalInt anyMatch = createIteratorSplitStrategyIntStream(21, 2, 4, 7, 6, 11, 8, 13).findAny(i -> i > 5 && (i & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        OptionalInt lastMatch = createIteratorSplitStrategyIntStream(21, 2, 4, 7, 6, 11, 8, 13).findLast(i -> {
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

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Integer> result = createIteratorSplitStrategyIntStream(1, 2, 3).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of(1, 2, 3), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createIntStream(TEST_ARRAY).anyMatch(i -> i == 13));
        assertFalse(createIntStream(TEST_ARRAY).anyMatch(i -> i == 100));
        assertFalse(createIntStream(new int[] {}).anyMatch(i -> true));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createIntStream(TEST_ARRAY).allMatch(i -> i >= 1 && i <= 26));
        assertFalse(createIntStream(TEST_ARRAY).allMatch(i -> i < 26));
        assertTrue(createIntStream(new int[] {}).allMatch(i -> false));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createIntStream(TEST_ARRAY).noneMatch(i -> i == 100));
        assertFalse(createIntStream(TEST_ARRAY).noneMatch(i -> i == 1));
        assertTrue(createIntStream(new int[] {}).noneMatch(i -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).anyMatch(i -> i > 4));
        assertFalse(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).anyMatch(i -> i > 10));
        assertFalse(createIteratorSplitStrategyIntStream(new int[0]).anyMatch(i -> true));

        assertTrue(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).allMatch(i -> i >= 1 && i <= 5));
        assertFalse(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).allMatch(i -> i < 5));
        assertTrue(createIteratorSplitStrategyIntStream(new int[0]).allMatch(i -> false));

        assertTrue(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).noneMatch(i -> i > 10));
        assertFalse(createIteratorSplitStrategyIntStream(1, 2, 3, 4, 5).noneMatch(i -> i > 4));
        assertTrue(createIteratorSplitStrategyIntStream(new int[0]).noneMatch(i -> true));
    }

    // anyMatch/allMatch/noneMatch on ITERATOR splitStrategy with large array
    @Test
    public void testMatchOperations_IteratorSplitStrategy_LargeArray() {
        assertTrue(createIteratorSplitStrategyIntStream(TEST_ARRAY).anyMatch(i -> i > 20));
        assertFalse(createIteratorSplitStrategyIntStream(TEST_ARRAY).anyMatch(i -> i > 100));
        assertTrue(createIteratorSplitStrategyIntStream(TEST_ARRAY).allMatch(i -> i >= 1));
        assertFalse(createIteratorSplitStrategyIntStream(TEST_ARRAY).allMatch(i -> i < 20));
        assertTrue(createIteratorSplitStrategyIntStream(TEST_ARRAY).noneMatch(i -> i > 100));
        assertFalse(createIteratorSplitStrategyIntStream(TEST_ARRAY).noneMatch(i -> i == 1));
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

    @Test
    public void testFindAny() {
        IntStream stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt result = stream.findAny(i -> i == 1);
        assertTrue(result.isPresent());
        assertEquals(1, result.get());

        stream = createIntStream(new int[] { 4, 2, 1, 3, 1 });
        OptionalInt notFound = stream.findAny(i -> i == 10);
        assertFalse(notFound.isPresent());

        OptionalInt empty = createIntStream(new int[] {}).findAny(i -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findAny with predicate method")
    public void testFindAnyWithPredicate() throws Exception {
        OptionalInt result = parallelStream.findAny(i -> i > 5);

        assertTrue(result.isPresent());
        assertTrue(result.getAsInt() > 5);

        parallelStream = createIntStream(TEST_ARRAY);
        result = parallelStream.findAny(i -> i > 30);
        assertFalse(result.isPresent());

        parallelStream = createIntStream(new int[] { 5 });
        result = parallelStream.findAny(i -> i == 5);
        assertTrue(result.isPresent());
        assertEquals(5, result.getAsInt());
    }

    // findFirst/findAny/findLast on ITERATOR splitStrategy with large array
    @Test
    public void testFindOperations_IteratorSplitStrategy_LargeArray() {
        com.landawn.abacus.util.u.OptionalInt first = createIteratorSplitStrategyIntStream(TEST_ARRAY).findFirst(i -> i > 20);
        assertTrue(first.isPresent());
        assertEquals(21, first.get());

        com.landawn.abacus.util.u.OptionalInt any = createIteratorSplitStrategyIntStream(TEST_ARRAY).findAny(i -> i > 20);
        assertTrue(any.isPresent());
        assertTrue(any.get() > 20);

        com.landawn.abacus.util.u.OptionalInt last = createIteratorSplitStrategyIntStream(TEST_ARRAY).findLast(i -> i < 10);
        assertTrue(last.isPresent());
        assertEquals(9, last.get());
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
    public void testZipWithBinaryOperator() {
        IntStream streamA = createIntStream(new int[] { 1, 2, 3 });
        IntStream streamB = IntStream.of(10, 20, 30);
        IntBinaryOperator zipper = (i1, i2) -> i1 + i2;
        List<Integer> result = streamA.zipWith(streamB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11, result.get(0));
        assertEquals(22, result.get(1));
        assertEquals(33, result.get(2));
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
    @DisplayName("Test zipWith two streams with default values")
    public void testZipWithBinaryDefaults() {
        IntStream stream2 = createIntStream(new int[] { 10, 20, 30 });
        int[] result = parallelStream.zipWith(stream2, 0, 100, (a, b) -> a + b).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(11, result[0]);
        assertEquals(22, result[1]);
        assertEquals(33, result[2]);
        assertEquals(104, result[3]);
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

    @Test
    public void testZipWithBinary_ParallelPath() {
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(TEST_ARRAY);
        List<Integer> result = a.zipWith(b, (x, y) -> x + y).sorted().toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertEquals(TEST_ARRAY[0] * 2, (int) result.get(0));
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(TEST_ARRAY);
        IntStream c = IntStream.of(TEST_ARRAY);
        long count = a.zipWith(b, c, (x, y, z) -> x + y + z).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        int[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(shorter);
        List<Integer> result = a.zipWith(b, 0, -1, (x, y) -> x + y).toList();
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        int[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        IntStream a = createIntStream(TEST_ARRAY);
        IntStream b = IntStream.of(shorter);
        IntStream c = IntStream.of(shorter);
        long count = a.zipWith(b, c, 0, -1, -2, (x, y, z) -> x + y + z).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        IntStream streamA = createIntStream(new int[] { 1, 2 });
        IntStream streamB = IntStream.of(10, 20, 30);
        int valA = 0;
        int valB = -1;
        IntBinaryOperator zipper = (i1, i2) -> {
            if (i1 == valA) {
                return i2;
            }
            if (i2 == valB) {
                return i1;
            }
            return i1 + i2;
        };
        List<Integer> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals(11, result.get(0));
        assertEquals(22, result.get(1));
        assertEquals(30, result.get(2));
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
    @DisplayName("Test zipWith two streams with binary operator")
    public void testZipWithBinary() {
        IntStream stream2 = createIntStream(new int[] { 10, 20, 30, 40, 50 });
        IntStream zipped = parallelStream.zipWith(stream2, (a, b) -> a + b);
        int[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new int[] { 11, 22, 33, 44, 55 }, result);

        parallelStream = createIntStream(new int[] { 1, 2, 3 });
        stream2 = createIntStream(new int[] { 10, 20, 30, 40, 50 });
        zipped = parallelStream.zipWith(stream2, (a, b) -> a * b);
        assertEquals(3, zipped.count());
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
    public void testZipWithBinaryDefaults_SequentialFallback() {
        List<Integer> result = IntStream.of(1, 2, 3)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(IntStream.of(10), 0, -1, Integer::sum)
                .toList();

        assertEquals(Arrays.asList(11, 1, 2), result);
    }

    @Test
    public void testIsParallel() {
        IntStream stream = createIntStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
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

    @Test
    public void testSequential_ParallelPath() {
        IntStream parallelS = createIntStream(TEST_ARRAY);
        assertTrue(parallelS.isParallel());
        IntStream seqS = parallelS.sequential();
        assertFalse(seqS.isParallel());
        assertEquals(TEST_ARRAY.length, seqS.count());
    }

    // filter/map/mapToXxx in sequential fallback path (2-element array, 4 threads: canBeSequential = false since size > 1)
    @Test
    public void testFilter_ParallelPath_SmallEnoughToGoDirect() {
        // 2 elements, 4 threads: canBeSequential is false (size 2 > 1)
        List<Integer> result = createIntStream(new int[] { 10, 20 }).filter(i -> i > 15).toList();
        assertEquals(1, result.size());
        assertTrue(result.contains(20));
    }

    // sequential() caching - call sequential() twice to ensure cached instance is returned
    @Test
    public void testSequential_Cached() {
        ParallelArrayIntStream s = (ParallelArrayIntStream) createIntStream(TEST_ARRAY);
        IntStream seq1 = s.sequential();
        IntStream seq2 = s.sequential();
        assertSame(seq1, seq2);
        seq1.close();
    }

    // Single-element parallel streams trigger canBeSequential=true, hitting the sequential fallback paths
    @Test
    public void testMapToLong_SequentialFallback_SingleElement() {
        List<Long> result = createIntStream(new int[] { 7 }).mapToLong(i -> (long) i * 100).toList();
        assertEquals(1, result.size());
        assertEquals(700L, result.get(0).longValue());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayIntStream) createIntStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testCancelUncompletedThreadsIsPreserved() {
        try (ParallelArrayIntStream stream = new ParallelArrayIntStream(new int[] { 1, 2, 3 }, 0, 3, false, testMaxThreadNum, SplitStrategy.ARRAY, null, true,
                new ArrayList<>())) {
            assertTrue(stream.cancelUncompletedThreads());

            try (IntStream prepended = stream.prepend(IntStream.of(0))) {
                assertTrue(prepended.cancelUncompletedThreads());
            }
        }
    }

    // forEach with ITERATOR splitStrategy and large array
    @Test
    public void testForEach_IteratorSplitStrategy_LargeArray() {
        AtomicInteger sum = new AtomicInteger(0);
        createIteratorSplitStrategyIntStream(TEST_ARRAY).forEach(i -> sum.addAndGet(i));
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, sum.get());
    }

    // anyMatch with ARRAY splitStrategy and large array
    @Test
    public void testAnyMatch_ArraySplitStrategy_ParallelPath() {
        assertTrue(createIntStream(TEST_ARRAY).anyMatch(i -> i == 26));
        assertFalse(createIntStream(TEST_ARRAY).anyMatch(i -> i > 100));
    }

    // allMatch with ARRAY splitStrategy and large array
    @Test
    public void testAllMatch_ArraySplitStrategy_ParallelPath() {
        assertTrue(createIntStream(TEST_ARRAY).allMatch(i -> i >= 1 && i <= 26));
        assertFalse(createIntStream(TEST_ARRAY).allMatch(i -> i < 10));
    }

    // reduce with identity on ITERATOR splitStrategy with large array
    @Test
    public void testReduceWithIdentity_IteratorSplitStrategy_LargeArray() {
        int sum = createIteratorSplitStrategyIntStream(TEST_ARRAY).reduce(0, Integer::sum);
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, sum);
    }

    // reduce without identity on ITERATOR splitStrategy with large array
    @Test
    public void testReduceNoIdentity_IteratorSplitStrategy_LargeArray() {
        com.landawn.abacus.util.u.OptionalInt result = createIteratorSplitStrategyIntStream(TEST_ARRAY).reduce(Integer::sum);
        assertTrue(result.isPresent());
        int expected = 0;
        for (int v : TEST_ARRAY) {
            expected += v;
        }
        assertEquals(expected, result.getAsInt());
    }

    // noneMatch with ARRAY splitStrategy and large array
    @Test
    public void testNoneMatch_ArraySplitStrategy_ParallelPath() {
        assertTrue(createIntStream(TEST_ARRAY).noneMatch(i -> i > 100));
        assertFalse(createIntStream(TEST_ARRAY).noneMatch(i -> i == 1));
    }

    // collect with ITERATOR splitStrategy and large array
    @Test
    public void testCollect_IteratorSplitStrategy_LargeArray() {
        List<Integer> result = createIteratorSplitStrategyIntStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
        assertHaveSameElements(N.toList(TEST_ARRAY), result);
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayIntStream) createIntStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayIntStream) createIntStream(TEST_ARRAY)).asyncExecutor() != null);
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
    public void testOnClose() {
        IntStream stream = createIntStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        IntStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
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

    @Test
    public void testOnCloseEmptyHandler() {
        IntStream stream = createIntStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testBoundaryValues() {
        int[] boundaryArray = new int[] { Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1, 0, 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE };
        parallelStream = createIntStream(boundaryArray);
        int[] result = parallelStream.sorted().toArray();
        assertEquals(7, result.length);
        assertEquals(Integer.MIN_VALUE, result[0]);
        assertEquals(Integer.MAX_VALUE, result[6]);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final IntStream source = IntStream.of(new int[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final int[] source = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals(9, IntStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals(9, IntStream.of(source).parallel(ps).reduce(-1, (a, b) -> b));

        final List<Integer> collected = IntStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), collected);
    }

    // ---- perf review 2026-09-26 G101 begin ----
    // G101-01: findFirst/findLast return the lowest/highest matching index for both split strategies (also over a sub-range)
    @Test
    public void testFindFirstFindLast_manyElements_bothSplitStrategies() {
        final int[] source = new int[2000];

        for (int i = 0; i < source.length; i++) {
            source[i] = 1000 + i;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals(1300, IntStream.of(source).parallel(ps).findFirst(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(2900, IntStream.of(source).parallel(ps).findLast(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals(1000, IntStream.of(source).parallel(ps).findFirst(v -> v == 1000 || v == 2999).get());
            assertEquals(2999, IntStream.of(source).parallel(ps).findLast(v -> v == 1000 || v == 2999).get());
            assertEquals(1000, IntStream.of(source).parallel(ps).findFirst(v -> true).get());
            assertEquals(2999, IntStream.of(source).parallel(ps).findLast(v -> true).get());
            assertFalse(IntStream.of(source).parallel(ps).findFirst(v -> v < 0).isPresent());
            assertFalse(IntStream.of(source).parallel(ps).findLast(v -> v < 0).isPresent());

            assertEquals(1100,
                    new ParallelArrayIntStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> true)
                            .get());
            assertEquals(2899,
                    new ParallelArrayIntStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> true).get());
            assertFalse(
                    new ParallelArrayIntStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> v == 1000)
                            .isPresent());
            assertFalse(
                    new ParallelArrayIntStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> v == 2999)
                            .isPresent());
        }
    }

    // ---- perf review 2026-09-26 G101 end ----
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
                    final int[] actual = new ParallelArrayIntStream(source, from, to, false, threads, strategy, null, false, new ArrayList<>())
                            .flatMapArray(mapper)
                            .toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final int[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelArrayIntStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new int[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 7, 7, 7, 7 },
                new ParallelArrayIntStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>()).flatMapArray(v -> new int[] { 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelArrayIntStream(source, 0, source.length, false, 3, SplitStrategy.ITERATOR, null, false, new ArrayList<>()).flatMapArray(v -> {
                    if (v == source[10]) {
                        throw failure;
                    }

                    return new int[] { v };
                }).toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static IntStream singleParallel() {
        final IntStream s = IntStream.of(7).parallel(4);
        return s;
    }

    @Test
    public void testSingleElementFallsBackToSequential() {
        assertEquals(ParallelArrayIntStream.class, singleParallel().getClass());

        final List<Integer> seen = new ArrayList<>();
        assertArrayEquals(new int[] { 7 }, singleParallel().onEach(seen::add).toArray());
        assertEquals(List.of(7), seen);

        final List<Integer> seen2 = new ArrayList<>();
        singleParallel().forEach(seen2::add);
        assertEquals(List.of(7), seen2);

        final Map<Integer, Integer> m = singleParallel().toMap(x -> x, x -> x * 2, Integer::sum, java.util.HashMap::new);
        assertEquals(Map.of(7, 14), m);

        final Map<Integer, Long> g = singleParallel().groupTo(x -> x % 2, Collectors.counting(), java.util.HashMap::new);
        assertEquals(Map.of(1, 1L), g);

        assertArrayEquals(new int[] { 10 }, singleParallel().zipWith(IntStream.of(3, 4), Integer::sum).toArray());
        assertArrayEquals(new int[] { 12 }, singleParallel().zipWith(IntStream.of(3), IntStream.of(2), (a, b, c) -> a + b + c).toArray());
    }

    @Test
    public void testReduceArraySplitWithEmptySlice() {
        final IntStream s = IntStream.of(1, 2, 3, 4, 5).parallel(new ParallelSettings(4, SplitStrategy.ARRAY, null));
        assertEquals(15, s.reduce(Integer::sum).getAsInt());
    }

    private IntStream createParallelIntStream(final SplitStrategy strategy, final int threads, final int... elements) {
        return IntStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build());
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
    public void testFlatMapAndFlatMapToCharByteCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMap
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMap boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMap close err mode=" + mode);
                final IntStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMap(v -> {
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

            // flatMapToChar
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToChar boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToChar close err mode=" + mode);
                final CharStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToChar(v -> {
                    if (v != 1) {
                        return CharStream.empty();
                    }

                    final CharStream child;
                    if (mode == 0) {
                        child = new IteratorCharStream(CharIterator.of('a')) {
                            @Override
                            CharIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = CharStream.of(new CharIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public char nextChar() {
                                return 'a';
                            }
                        });
                    } else {
                        child = CharStream.of(new CharIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public char nextChar() {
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
                    final CharIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextChar();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToByte
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToByte boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToByte close err mode=" + mode);
                final ByteStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToByte(v -> {
                    if (v != 1) {
                        return ByteStream.empty();
                    }

                    final ByteStream child;
                    if (mode == 0) {
                        child = new IteratorByteStream(ByteIterator.of((byte) 1)) {
                            @Override
                            ByteIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = ByteStream.of(new ByteIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public byte nextByte() {
                                return 0;
                            }
                        });
                    } else {
                        child = ByteStream.of(new ByteIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public byte nextByte() {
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
                    final ByteIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextByte();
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
    public void testFlatMapToShortLongFloatDoubleObjCloseMappedStreamOnFailure() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMapToShort
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToShort boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToShort close err mode=" + mode);
                final ShortStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToShort(v -> {
                    if (v != 1) {
                        return ShortStream.empty();
                    }

                    final ShortStream child;
                    if (mode == 0) {
                        child = new IteratorShortStream(ShortIterator.of((short) 1)) {
                            @Override
                            ShortIteratorEx iteratorEx() {
                                throw primary;
                            }
                        };
                    } else if (mode == 1) {
                        child = ShortStream.of(new ShortIterator() {
                            @Override
                            public boolean hasNext() {
                                throw primary;
                            }

                            @Override
                            public short nextShort() {
                                return 0;
                            }
                        });
                    } else {
                        child = ShortStream.of(new ShortIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public short nextShort() {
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
                    final ShortIterator it = outer.iterator();
                    final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            it.nextShort();
                        }
                    });
                    assertSame(primary, thrown);
                    assertTrue(innerClosed.get());
                    assertContainsSuppressed(thrown, closeErr);
                } finally {
                    outer.close();
                }
            }

            // flatMapToLong
            for (final int mode : new int[] { 0, 1, 2 }) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("int flatMapToLong boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToLong close err mode=" + mode);
                final LongStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToLong(v -> {
                    if (v != 1) {
                        return LongStream.empty();
                    }

                    final LongStream child;
                    if (mode == 0) {
                        child = new IteratorLongStream(LongIterator.of(1L)) {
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
                final IllegalStateException primary = new IllegalStateException("int flatMapToFloat boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToFloat close err mode=" + mode);
                final FloatStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToFloat(v -> {
                    if (v != 1) {
                        return FloatStream.empty();
                    }

                    final FloatStream child;
                    if (mode == 0) {
                        child = new IteratorFloatStream(FloatIterator.of(1.0f)) {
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
                final IllegalStateException primary = new IllegalStateException("int flatMapToDouble boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToDouble close err mode=" + mode);
                final DoubleStream outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToDouble(v -> {
                    if (v != 1) {
                        return DoubleStream.empty();
                    }

                    final DoubleStream child;
                    if (mode == 0) {
                        child = new IteratorDoubleStream(DoubleIterator.of(1.0)) {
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
                final IllegalStateException primary = new IllegalStateException("int flatMapToObj boom mode=" + mode);
                final RuntimeException closeErr = new RuntimeException("int flatMapToObj close err mode=" + mode);
                final Stream<String> outer = createParallelIntStream(strategy, 2, 1, 2).flatMapToObj(v -> {
                    if (v != 1) {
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
        final int[] source = new int[200];
        for (int i = 0; i < source.length; i++) {
            source[i] = i + 1;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 15; iter++) {
                final IntStream s1 = createParallelIntStream(strategy, 4, source).flatMap(v -> IntStream.of(v, v + 1, v + 2, v + 3));
                final IntIterator it1 = s1.iterator();
                assertTrue(it1.hasNext());
                it1.nextInt();
                s1.close();
                while (it1.hasNext()) {
                    it1.nextInt();
                }

                final CharStream s2 = createParallelIntStream(strategy, 4, source).flatMapToChar(v -> CharStream.of((char) v, (char) (v + 1)));
                final CharIterator it2 = s2.iterator();
                assertTrue(it2.hasNext());
                it2.nextChar();
                s2.close();
                while (it2.hasNext()) {
                    it2.nextChar();
                }

                final ByteStream s3 = createParallelIntStream(strategy, 4, source).flatMapToByte(v -> ByteStream.of((byte) v, (byte) (v + 1)));
                final ByteIterator it3 = s3.iterator();
                assertTrue(it3.hasNext());
                it3.nextByte();
                s3.close();
                while (it3.hasNext()) {
                    it3.nextByte();
                }

                final ShortStream s4 = createParallelIntStream(strategy, 4, source).flatMapToShort(v -> ShortStream.of((short) v, (short) (v + 1)));
                final ShortIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextShort();
                s4.close();
                while (it4.hasNext()) {
                    it4.nextShort();
                }

                final LongStream s5 = createParallelIntStream(strategy, 4, source).flatMapToLong(v -> LongStream.of(v, v + 1L));
                final LongIterator it5 = s5.iterator();
                assertTrue(it5.hasNext());
                it5.nextLong();
                s5.close();
                while (it5.hasNext()) {
                    it5.nextLong();
                }

                final FloatStream s6 = createParallelIntStream(strategy, 4, source).flatMapToFloat(v -> FloatStream.of(v, v + 0.5f));
                final FloatIterator it6 = s6.iterator();
                assertTrue(it6.hasNext());
                it6.nextFloat();
                s6.close();
                while (it6.hasNext()) {
                    it6.nextFloat();
                }

                final DoubleStream s7 = createParallelIntStream(strategy, 4, source).flatMapToDouble(v -> DoubleStream.of(v, v + 0.5));
                final DoubleIterator it7 = s7.iterator();
                assertTrue(it7.hasNext());
                it7.nextDouble();
                s7.close();
                while (it7.hasNext()) {
                    it7.nextDouble();
                }

                final Stream<Integer> s8 = createParallelIntStream(strategy, 4, source).flatMapToObj(v -> Stream.of(v, v + 1));
                final Iterator<Integer> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                it8.next();
                s8.close();
                while (it8.hasNext()) {
                    it8.next();
                }

                // flatMapArray concurrent early close + draining buffered items (regression for closeResource cur=null NPE race)
                final IntStream s9 = createParallelIntStream(strategy, 4, source).flatMapArray(v -> {
                    final int[] arr = new int[32];
                    Arrays.fill(arr, v);
                    return arr;
                });
                final IntIterator it9 = s9.iterator();
                assertTrue(it9.hasNext());
                it9.nextInt();
                s9.close();
                while (it9.hasNext()) {
                    it9.nextInt();
                }
            }

            assertEquals(5, createParallelIntStream(strategy, 4, source).flatMapArray(v -> new int[] { v, v + 1 }).limit(5).toArray().length);
        }
    }

    @Test
    public void testToMapNullKeyBehaviorMatchesContract() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final Map<String, Integer> withNullKey = createParallelIntStream(strategy, 4, 1, 2, 3, 4).toMap(v -> v <= 2 ? null : "non-null", v -> v,
                    Integer::sum, HashMap::new);
            assertEquals(3, withNullKey.get(null));
            assertEquals(7, withNullKey.get("non-null"));

            assertThrows(NullPointerException.class,
                    () -> createParallelIntStream(strategy, 4, 1, 2, 3, 4).toMap(v -> (String) null, v -> v, Integer::sum, ConcurrentHashMap::new));
        }
    }

    // groupTo: shared-cursor (ITERATOR) branch and a non-identity-finish downstream on a multi-element stream.
    @Test
    public void testGroupToIteratorSplitStrategyAndNonIdentityFinishDownstream() {
        // TEST_ARRAY is 1..26: 8 multiples of 3, 9 values with remainder 1, 9 values with remainder 2.
        final Map<Integer, List<Integer>> lists = createIteratorSplitStrategyIntStream(TEST_ARRAY).groupTo(i -> i % 3, Collectors.toList(), HashMap::new);
        assertEquals(3, lists.size());
        assertEquals(8, lists.get(0).size());
        assertEquals(9, lists.get(1).size());
        assertEquals(9, lists.get(2).size());
        assertTrue(lists.get(0).containsAll(List.of(3, 6, 9, 12, 15, 18, 21, 24)));

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // counting() has a finisher, so the merged partial containers must be finished exactly once per key.
            final Map<Integer, Long> counts = createParallelIntStream(strategy, 4, TEST_ARRAY).groupTo(i -> i % 3, Collectors.counting(), HashMap::new);
            assertEquals(3, counts.size());
            assertEquals(Long.valueOf(8), counts.get(0));
            assertEquals(Long.valueOf(9), counts.get(1));
            assertEquals(Long.valueOf(9), counts.get(2));

            final Map<Boolean, String> joined = createParallelIntStream(strategy, 4, 1, 1, 1, 1, 2, 2, 2, 2).groupTo(i -> i == 1,
                    Collectors.mapping(String::valueOf, Collectors.joining()), HashMap::new);
            assertEquals("1111", joined.get(true));
            assertEquals("2222", joined.get(false));
        }
    }

    @Test
    public void testGroupToNullKeyAndFailurePropagation() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // keyMapper returning null (for every element, or for a single one): (round 12, D1) the null key is an ordinary
            // key now (it was a NullPointerException from the worker)
            assertEquals(java.util.Collections.singletonMap(null, (long) TEST_ARRAY.length),
                    createParallelIntStream(strategy, 4, TEST_ARRAY).groupTo(i -> (String) null, Collectors.counting(), HashMap::new));
            final Map<String, List<Integer>> oneNullKey = createParallelIntStream(strategy, 4, TEST_ARRAY).groupTo(i -> i == 13 ? null : "k",
                    Collectors.toList(), HashMap::new);
            assertEquals(Arrays.asList(13), oneNullKey.get(null));
            assertEquals(TEST_ARRAY.length - 1, oneNullKey.get("k").size());
            assertEquals(2, oneNullKey.size());

            // keyMapper failure is propagated to the caller as-is and closes the stream
            final IllegalStateException keyFailure = new IllegalStateException("key boom");
            final AtomicBoolean closedAfterKeyFailure = new AtomicBoolean(false);
            final IllegalStateException thrownByKeyMapper = assertThrows(IllegalStateException.class,
                    () -> createParallelIntStream(strategy, 4, TEST_ARRAY).onClose(() -> closedAfterKeyFailure.set(true)).groupTo(i -> {
                        if (i == 7) {
                            throw keyFailure;
                        }

                        return i % 3;
                    }, Collectors.counting(), HashMap::new));
            assertSame(keyFailure, thrownByKeyMapper);
            assertTrue(closedAfterKeyFailure.get());

            // downstream accumulator failure is propagated the same way
            final UnsupportedOperationException accumulatorFailure = new UnsupportedOperationException("accumulator boom");
            final java.util.stream.Collector<Integer, List<Integer>, Integer> failingCollector = java.util.stream.Collector.of(ArrayList::new, (list, v) -> {
                if (v == 7) {
                    throw accumulatorFailure;
                }

                list.add(v);
            }, (a, b) -> {
                a.addAll(b);
                return a;
            }, List::size);
            final AtomicBoolean closedAfterAccumulatorFailure = new AtomicBoolean(false);
            final UnsupportedOperationException thrownByAccumulator = assertThrows(UnsupportedOperationException.class,
                    () -> createParallelIntStream(strategy, 4, TEST_ARRAY).onClose(() -> closedAfterAccumulatorFailure.set(true))
                            .groupTo(i -> i % 3, failingCollector, HashMap::new));
            assertSame(accumulatorFailure, thrownByAccumulator);
            assertTrue(closedAfterAccumulatorFailure.get());
        }
    }

    @Test
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertIntZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(IntStream.of(10, 20), (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith
        assertIntZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(IntStream.of(10, 20), IntStream.of(100, 101), (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));

        // 2-arg zipWith with defaults
        assertIntZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(IntStream.of(10, 20), 0, 0, (a, b) -> {
            blocker.blockIfSlowElement(a);
            return a + b;
        }));

        // 3-arg zipWith with defaults
        assertIntZipCancelsOnEarlyClose((s, blocker) -> s.zipWith(IntStream.of(10, 20), IntStream.of(100, 101), 0, 0, 0, (a, b, c) -> {
            blocker.blockIfSlowElement(a);
            return a + b + c;
        }));
    }

    // Blocks the zip worker that handles the element 2 until it is released or interrupted.
    private static final class IntZipBlocker {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);

        void blockIfSlowElement(final int a) {
            if (a == 2) {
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
    private interface IntZipFactory {
        IntStream create(IntStream source, IntZipBlocker blocker);
    }

    private static void assertIntZipCancelsOnEarlyClose(final IntZipFactory factory) throws InterruptedException {
        final IntZipBlocker blocker = new IntZipBlocker();
        final int[] elements = { 1, 2 };
        // cancelUncompletedThreads = true
        final IntStream source = new ParallelArrayIntStream(elements, 0, elements.length, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (IntStream zipped = factory.create(source, blocker)) {
                final IntIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextInt();
                assertTrue(blocker.slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(blocker.interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
        } finally {
            blocker.releaseLatch.countDown();
        }
    }

    /**
     * Closing the parallel stream (explicitly or through one of its parallel terminal operations) must also close the
     * cached {@code sequential()} view: the view becomes unusable and the handlers registered on the view run. A close
     * failure of the view is suppressed into the parallel stream's own close failure.
     */
    @Test
    public void testClosePropagatesToSequentialViewAndSuppressesExceptions() {
        // 1. Happy-path close propagation from parallel stream to cached sequential view
        final AtomicBoolean parClosed = new AtomicBoolean(false);
        final AtomicBoolean seqClosed = new AtomicBoolean(false);
        final IntStream par = createParallelIntStream(SplitStrategy.ARRAY, 2, 1, 2, 3).onClose(() -> parClosed.set(true));
        final IntStream seq = par.sequential().onClose(() -> seqClosed.set(true));
        par.close();
        assertTrue(parClosed.get());
        assertTrue(seqClosed.get(), "closing the parallel stream must run the handler registered on its sequential() view");
        assertThrows(IllegalStateException.class, seq::count);
        assertThrows(IllegalStateException.class, par::sequential);

        // 2. Both super.close() and seq.close() throw distinct exceptions -> primary thrown with seq exception suppressed
        final AtomicBoolean parClosed2 = new AtomicBoolean(false);
        final AtomicBoolean seqClosed2 = new AtomicBoolean(false);
        final IllegalStateException primary = new IllegalStateException("parallel close failure");
        final RuntimeException secondary = new RuntimeException("sequential close failure");
        final IntStream par2 = createParallelIntStream(SplitStrategy.ARRAY, 2, 1, 2, 3).onClose(() -> {
            parClosed2.set(true);
            throw primary;
        });
        final IntStream seq2 = par2.sequential().onClose(() -> {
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
        final IntStream par3 = createParallelIntStream(SplitStrategy.ITERATOR, 2, 1, 2, 3);
        final IntStream seq3 = par3.sequential().onClose(() -> {
            throw seqOnlyErr;
        });
        final RuntimeException thrownSeqOnly = assertThrows(RuntimeException.class, par3::close);
        assertSame(seqOnlyErr, thrownSeqOnly);
        assertThrows(IllegalStateException.class, seq3::count);

        // 4. Both throw the same exception instance -> no self-suppression IllegalArgumentException
        final IllegalStateException sharedErr = new IllegalStateException("shared close failure");
        final IntStream par4 = createParallelIntStream(SplitStrategy.ARRAY, 2, 1, 2, 3).onClose(() -> {
            throw sharedErr;
        });
        final IntStream seq4 = par4.sequential().onClose(() -> {
            throw sharedErr;
        });
        final IllegalStateException thrownShared = assertThrows(IllegalStateException.class, par4::close);
        assertSame(sharedErr, thrownShared);
        assertEquals(0, thrownShared.getSuppressed().length);
        assertThrows(IllegalStateException.class, seq4::count);

        // 5. A parallel terminal operation closes the parallel stream, and with it the cached sequential view
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicInteger seqHandlerRuns = new AtomicInteger();
            final IntStream par5 = createParallelIntStream(strategy, 4, 1, 2, 3, 4);
            final IntStream seq5 = par5.sequential().onClose(seqHandlerRuns::incrementAndGet);
            assertEquals(10, par5.reduce(0, Integer::sum));
            assertEquals(1, seqHandlerRuns.get(), "parallel terminal operation must close the cached sequential view for " + strategy);
            assertThrows(IllegalStateException.class, seq5::sum);
        }
    }

    /**
     * With {@link SplitStrategy#ARRAY}, {@code toMap} merges the per-slice partial maps in slice order, so a
     * non-commutative merge function sees colliding values in encounter order and the key order of a
     * {@link LinkedHashMap} is the first-encounter order (the same result as the sequential stream).
     */
    @Test
    public void testToMapArraySplitPreservesEncounterOrder() {
        final int[] source = new int[1000];
        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        final Map<Integer, String> expected = IntStream.of(source).toMap(x -> x % 3, String::valueOf, (a, b) -> a + "," + b, LinkedHashMap::new);

        for (int round = 0; round < 10; round++) {
            final Map<Integer, String> actual = createParallelIntStream(SplitStrategy.ARRAY, 8, source).toMap(x -> x % 3, String::valueOf,
                    (a, b) -> a + "," + b, LinkedHashMap::new);
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(actual.keySet()), "key order, round " + round);
            assertEquals(expected, actual, "merge order, round " + round);
        }
    }

    /**
     * With {@link SplitStrategy#ARRAY}, {@code groupTo} combines the per-slice partial containers in slice order, so
     * an order-sensitive downstream ({@code toList()}) yields the encounter order of the sequential stream.
     */
    @Test
    public void testGroupToArraySplitPreservesEncounterOrder() {
        final int[] source = new int[1000];
        for (int i = 0; i < source.length; i++) {
            source[i] = i;
        }

        final Map<Integer, List<Integer>> expected = IntStream.of(source).groupTo(x -> x % 3, Collectors.toList(), LinkedHashMap::new);

        for (int round = 0; round < 10; round++) {
            final Map<Integer, List<Integer>> actual = createParallelIntStream(SplitStrategy.ARRAY, 8, source).groupTo(x -> x % 3, Collectors.toList(),
                    LinkedHashMap::new);
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(actual.keySet()), "key order, round " + round);
            assertEquals(expected, actual, "element order within groups, round " + round);
        }
    }

    /**
     * {@link SplitStrategy#ARRAY} slices: a sub-range starting after index 0, sizes that do not divide evenly by the
     * thread count (empty trailing slices) and more threads than elements must still process every element of the
     * range exactly once, for intermediate operations (compared as multisets) and for toMap/groupTo.
     */
    @Test
    public void testArraySplitUnevenSlicesAndSubRangesMatchSequential() {
        final int[] source = new int[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = i * 7 % 23;
        }

        final int[][] ranges = { { 0, 37 }, { 1, 37 }, { 5, 15 }, { 3, 6 }, { 2, 4 }, { 10, 11 }, { 4, 4 } };

        for (final int threads : new int[] { 2, 3, 4, 7, 9, 64 }) {
            for (final int[] range : ranges) {
                final int from = range[0];
                final int to = range[1];
                final String tag = "threads=" + threads + " range=[" + from + ", " + to + ")";
                final int[] ref = Arrays.copyOfRange(source, from, to);
                final java.util.function.Supplier<IntStream> par = () -> new ParallelArrayIntStream(source, from, to, false, threads, SplitStrategy.ARRAY, null,
                        false, null);

                assertArrayEquals(sortedCopy(IntStream.of(ref).filter(x -> x % 2 == 0).toArray()), sortedCopy(par.get().filter(x -> x % 2 == 0).toArray()),
                        "filter " + tag);
                assertArrayEquals(sortedCopy(IntStream.of(ref).map(x -> x * 3 + 1).toArray()), sortedCopy(par.get().map(x -> x * 3 + 1).toArray()),
                        "map " + tag);
                assertArrayEquals(sortedCopy(IntStream.of(ref).flatMap(x -> IntStream.of(x, -x)).toArray()),
                        sortedCopy(par.get().flatMap(x -> IntStream.of(x, -x)).toArray()), "flatMap " + tag);
                assertArrayEquals(sortedCopy(IntStream.of(ref).flatMapArray(x -> new int[x % 3]).toArray()),
                        sortedCopy(par.get().flatMapArray(x -> new int[x % 3]).toArray()), "flatMapArray " + tag);
                final Map<Integer, Integer> expectedSums = IntStream.of(ref).toMap(x -> x % 5, x -> x, Integer::sum, HashMap::new);
                final Map<Integer, Integer> actualSums = par.get().toMap(x -> x % 5, x -> x, Integer::sum, HashMap::new);
                assertEquals(expectedSums, actualSums, "toMap " + tag);
                final Map<Integer, Long> expectedCounts = IntStream.of(ref).groupTo(x -> x % 5, Collectors.counting(), HashMap::new);
                final Map<Integer, Long> actualCounts = par.get().groupTo(x -> x % 5, Collectors.counting(), HashMap::new);
                assertEquals(expectedCounts, actualCounts, "groupTo " + tag);
                final Map<Integer, List<Integer>> expectedLists = IntStream.of(ref).groupTo(x -> x % 5, Collectors.toList(), LinkedHashMap::new);
                final Map<Integer, List<Integer>> actualLists = par.get().groupTo(x -> x % 5, Collectors.toList(), LinkedHashMap::new);
                assertEquals(expectedLists, actualLists, "groupTo toList " + tag);
            }
        }
    }

    private static int[] sortedCopy(final int[] a) {
        final int[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    @Test
    public void testWave7Fixes_dropWhileExceptionPaddedZipSingleElementInlineExecutorAndGroupToNullContainer() {
        // dropWhile exception in predicate stops sibling workers from emitting trailing elements on first()
        for (int round = 0; round < 20; round++) {
            assertThrows(RuntimeException.class, () -> IntStream.of(1, 2, 3, 4, 5, 6, 7, 8).parallel(4).dropWhile(x -> {
                if (x == 1) {
                    throw new RuntimeException("prefix boom");
                }
                return x < 2;
            }).first());
        }

        // Padded zipWith on 0-element and 1-element parallel array stream runs in parallel and handles inline executor >200 elements
        final int[] big = new int[250];
        for (int i = 0; i < big.length; i++) {
            big[i] = i;
        }
        final int[] zippedInline = IntStream.of(10).parallel(2, Runnable::run).zipWith(IntStream.of(big), 0, 0, Integer::sum).sorted().toArray();
        assertEquals(250, zippedInline.length);
        assertEquals(1, zippedInline[0]);
        assertEquals(249, zippedInline[249]);

        final int[] zipped3Inline = IntStream.of(big)
                .parallel(2, Runnable::run)
                .zipWith(IntStream.of(big), IntStream.of(big), 0, 0, 0, (a, b, c) -> a + b + c)
                .sorted()
                .toArray();
        assertEquals(250, zipped3Inline.length);
        assertEquals(0, zipped3Inline[0]);
        assertEquals(249 * 3, zipped3Inline[249]);

        // groupTo with null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final java.util.concurrent.atomic.AtomicInteger supplierCalls = new java.util.concurrent.atomic.AtomicInteger();
        final Map<Integer, String> grouped = IntStream.of(1, 2, 3, 4, 5, 6, 7, 8)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .groupTo(v -> 0, java.util.stream.Collector.of(() -> {
                    supplierCalls.incrementAndGet();
                    return null;
                }, (a, v) -> {
                }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());

        // findLast ARRAY mode submits slices last-to-first: with an inline executor the last slice runs first,
        // finds 249, and every earlier slice is skipped, so the predicate never reaches x == 0.
        // (Submitting slice 0 first, as before, scans 31..0 first and throws at x == 0.)
        final OptionalInt last = IntStream.of(big)
                .parallel(ParallelSettings.builder()
                        .splitStrategy(SplitStrategy.ARRAY)
                        .maxThreadNum(8)
                        .executor((java.util.concurrent.Executor) Runnable::run)
                        .build())
                .findLast(x -> {
                    if (x == 0) {
                        throw new IllegalStateException("findLast scanned the first slice");
                    }
                    return x >= 200;
                });
        assertEquals(249, last.get());
    }

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayIntStream s = new ParallelArrayIntStream(new int[] { 1, 2 }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.List<String> res = new ParallelArrayIntStream(new int[] { 1, 2, 3, 4, 5 }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(v -> v == 2 ? null : (v == 4 ? new String[0] : new String[] { "a" + v, "b" + v }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(java.util.Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            org.junit.jupiter.api.Assertions.assertTrue(closed.get());
        }

        assertEquals(java.util.Arrays.asList("x7", "y7"), IntStream.of(7).parallel(4).flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3).parallel(2).flatMapArrayToObj(v -> {
            if (v == 2) {
                throw new IllegalStateException("boom");
            }
            return new String[] { String.valueOf(v) };
        }).toList());
    }

    @Test
    public void testFlatMapArrayToObjSubRangeEmptySlicesFailureStopAndSequentialClose() {
        final int[] values = { 100, 101, 1, 2, 3, 4, 5, 102, 103 };

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            // fromIndex > 0: only [2, 7) is mapped, whatever the split.
            final java.util.List<String> sub = new ParallelArrayIntStream(values, 2, 7, false, 3, strategy, null, false, null)
                    .flatMapArrayToObj(v -> new String[] { "v" + v })
                    .toList();
            java.util.Collections.sort(sub);
            assertEquals(java.util.Arrays.asList("v1", "v2", "v3", "v4", "v5"), sub);

            // 4 elements on 3 threads leaves an empty trailing slice under the ARRAY split.
            final java.util.List<String> four = new ParallelArrayIntStream(new int[] { 1, 2, 3, 4 }, 0, 4, false, 3, strategy, null, false, null)
                    .flatMapArrayToObj(v -> new String[] { "w" + v })
                    .toList();
            java.util.Collections.sort(four);
            assertEquals(java.util.Arrays.asList("w1", "w2", "w3", "w4"), four);
        }

        // A mapper failure under the ARRAY split propagates with its own message and stops the other workers early.
        final int n = 200_000;
        final int[] many = new int[n];
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        final IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> new ParallelArrayIntStream(many, 0, n, false, 4, BaseStream.SplitStrategy.ARRAY, null, false, null).flatMapArrayToObj(v -> {
                    if (calls.incrementAndGet() == 1) {
                        throw new IllegalStateException("boom");
                    }
                    return new String[] { "x" };
                }).count());
        assertEquals("boom", ex.getMessage());
        org.junit.jupiter.api.Assertions.assertTrue(calls.get() < n, String.valueOf(calls.get()));

        // The sequential fallback (one thread) stops after close().
        final Stream<String> seq = new ParallelArrayIntStream(new int[] { 1, 2, 3 }, 0, 3, false, 1, null, null, false, null)
                .flatMapArrayToObj(v -> new String[] { "a" + v, "b" + v });
        final java.util.Iterator<String> it = seq.iterator();
        assertEquals("a1", it.next());
        seq.close();
        org.junit.jupiter.api.Assertions.assertFalse(it.hasNext());
    }
}
