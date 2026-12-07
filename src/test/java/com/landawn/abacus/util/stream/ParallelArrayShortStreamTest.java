package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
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
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortTernaryOperator;
import com.landawn.abacus.util.function.ShortToIntFunction;
import com.landawn.abacus.util.function.ShortUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayShortStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final short[] TEST_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26 };
    private static final short[] DEFAULT_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
    private static final short[] SMALL_ARRAY = { 1, 2, 3, 4, 5 };

    private ShortStream parallelStream;
    private ShortStream emptyParallelStream;
    private short[] largeArray;
    private short[] smallArray;

    protected ShortStream createShortStream(short... elements) {
        return ShortStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected ShortStream createIteratorSplitStrategyShortStream(short... elements) {
        return new ParallelArrayShortStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        largeArray = DEFAULT_ARRAY.clone();
        smallArray = SMALL_ARRAY.clone();
        parallelStream = createShortStream(largeArray);
        emptyParallelStream = createShortStream();
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final ShortStream testStream = createShortStream((short) 1, (short) 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce((short) 0, (left, right) -> {
            if (right == 2) {
                slowWorkerStarted.countDown();
                sleepForWorkerOverlap();
                slowWorkerFinished.set(true);
                return (short) (left + right);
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

    // Covers the iterator-based terminal-operation branch in ParallelArrayShortStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals((short) 15, createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5).reduce((short) 0,
                (left, right) -> (short) (left + right)));

        OptionalShort reduced = createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5)
                .reduce((left, right) -> (short) (left + right));
        assertTrue(reduced.isPresent());
        assertEquals((short) 15, reduced.get());

        OptionalShort firstOdd = createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5).findFirst(s -> (s & 1) == 1);
        assertTrue(firstOdd.isPresent());
        assertEquals((short) 1, firstOdd.get());

        OptionalShort anyOdd = createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5).findAny(s -> (s & 1) == 1);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == (short) 1 || anyOdd.get() == (short) 3 || anyOdd.get() == (short) 5);

        OptionalShort lastOdd = createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5).findLast(s -> (s & 1) == 1);
        assertTrue(lastOdd.isPresent());
        assertEquals((short) 5, lastOdd.get());

        OptionalShort notFound = createIteratorSplitStrategyShortStream((short) 4, (short) 2, (short) 1, (short) 3, (short) 5).findAny(s -> s > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortPredicate predicate = s -> s > 13;
        List<Short> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains((short) 14));
        assertFalse(result.contains((short) 1));
    }

    @Test
    @DisplayName("Test complex parallel operations")
    public void testComplexParallelOperations() {
        short[] result = parallelStream.filter(s -> s % 2 == 0).map(s -> (short) (s * 2)).sorted().toArray();

        assertArrayEquals(new short[] { 4, 8, 12, 16, 20 }, result);

        parallelStream = createShortStream(new short[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 });
        int sum = parallelStream.mapToInt(s -> s).reduce(0, Integer::sum);

        assertEquals(55, sum);
    }

    @Test
    @DisplayName("Test with specific short patterns")
    public void testSpecificShortPatterns() {
        parallelStream = createShortStream(new short[] { 1, 2, 4, 8, 16, 32, 64, 128 });
        short[] powersOfTwo = parallelStream.filter(s -> (s & (s - 1)) == 0).toArray();
        assertEquals(8, powersOfTwo.length);

        parallelStream = createShortStream(new short[] { 3, 6, 9, 12, 15 });
        boolean allDivisibleBy3 = parallelStream.allMatch(s -> s % 3 == 0);
        assertTrue(allDivisibleBy3);
    }

    @Test
    @DisplayName("Test edge cases")
    public void testEdgeCases() {
        parallelStream = createShortStream(new short[0]);
        assertEquals(0, parallelStream.count());

        parallelStream = createShortStream(new short[] { 42 });
        assertEquals(42, parallelStream.first().get());

        parallelStream = createShortStream(new short[] { -5, -3, -1, 0, 1, 3, 5 });
        long positiveCount = parallelStream.filter(s -> s > 0).count();
        assertEquals(3, positiveCount);

        parallelStream = createShortStream(new short[] { Short.MIN_VALUE, -1, 0, 1, Short.MAX_VALUE });
        assertEquals(5, parallelStream.count());
    }

    @Test
    public void testFilter_empty() {
        parallelStream = createShortStream(new short[] {});
        short[] result = parallelStream.filter(s -> s > 0).toArray();
        assertEquals(0, result.length);
    }

    // ---- Sequential-fallback path tests (single-element array => canBeSequential == true) ----

    @Test
    public void testFilter_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 5 }).filter(s -> s == 5).toList();
        assertEquals(1, result.size());
        assertEquals((short) 5, result.get(0));

        List<Short> empty = createShortStream(new short[] { (short) 5 }).filter(s -> s > 10).toList();
        assertEquals(0, empty.size());
    }

    @Test
    @DisplayName("Test exception handling in parallel operations")
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            parallelStream.filter(s -> {
                if (s == 5) {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        parallelStream = createShortStream(TEST_ARRAY);
        assertThrows(RuntimeException.class, () -> {
            parallelStream.map(s -> {
                if (s == 7) {
                    throw new RuntimeException("Test exception in map");
                }
                return s;
            }).toArray();
        });
    }

    @Test
    @DisplayName("Test parallel stream state after operations")
    public void testStreamStateAfterOperations() {
        parallelStream.count();

        assertThrows(IllegalStateException.class, () -> {
            parallelStream.filter(s -> s > 5).count();
        });
    }

    @Test
    public void testTakeWhile() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortPredicate predicate = s -> s < 4;
        List<Short> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains((short) 1));
        assertTrue(result.contains((short) 2));
        assertTrue(result.contains((short) 3));
        assertFalse(result.contains((short) 4));
    }

    @Test
    public void testTakeWhile_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 1 }).takeWhile(s -> s < 10).toList();
        assertEquals(1, result.size());
        assertEquals((short) 1, result.get(0));

        List<Short> empty = createShortStream(new short[] { (short) 1 }).takeWhile(s -> s > 10).toList();
        assertEquals(0, empty.size());
    }

    @Test
    public void testDropWhile() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortPredicate predicate = s -> s < 4;
        List<Short> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains((short) 4));
        assertFalse(result.contains((short) 3));
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 1 }).dropWhile(s -> s > 10).toList();
        assertEquals(1, result.size());
        assertEquals((short) 1, result.get(0));

        List<Short> empty = createShortStream(new short[] { (short) 1 }).dropWhile(s -> s < 10).toList();
        assertEquals(0, empty.size());
    }

    @Test
    public void testMap() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortUnaryOperator mapper = s -> (short) (s + 1);
        List<Short> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains((short) 2));
        assertFalse(result.contains((short) 1));
    }

    @Test
    public void testMap_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 5 }).map(s -> (short) (s + 1)).toList();
        assertEquals(1, result.size());
        assertEquals((short) 6, result.get(0));
    }

    @Test
    public void testMapToInt() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortToIntFunction mapper = s -> s * 2;
        List<Integer> result = stream.mapToInt(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(2));
        assertTrue(result.contains(52));
    }

    @Test
    @DisplayName("Test with large arrays")
    public void testLargeArrays() {
        short[] largeArray = new short[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = (short) (i + 1);
        }

        parallelStream = createShortStream(largeArray);

        long sum = parallelStream.mapToInt(s -> s).sum();
        assertEquals(500500L, sum);

        parallelStream = createShortStream(largeArray);
        long evenCount = parallelStream.filter(s -> s % 2 == 0).count();
        assertEquals(500, evenCount);
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createShortStream(new short[] { (short) 5 }).mapToInt(s -> s * 2).toList();
        assertEquals(1, result.size());
        assertEquals(10, result.get(0));
    }

    @Test
    public void testMapToInt_empty() {
        parallelStream = createShortStream(new short[] {});
        int[] result = parallelStream.mapToInt(s -> s).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToObj() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        ShortFunction<String> mapper = s -> "Short_" + s;
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("Short_1"));
        assertTrue(result.contains("Short_26"));
    }

    @Test
    public void testMapToObj_SequentialFallback() {
        List<String> result = createShortStream(new short[] { (short) 5 }).mapToObj(s -> "v" + s).toList();
        assertEquals(1, result.size());
        assertEquals("v5", result.get(0));
    }

    @Test
    public void testMapToObj_empty() {
        parallelStream = createShortStream(new short[] {});
        List<String> result = parallelStream.mapToObj(s -> String.valueOf(s)).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testFlatMapShortStream() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        ShortFunction<ShortStream> mapper = s -> ShortStream.of(s, (short) (s + 1));
        List<Short> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains((short) 1));
        assertTrue(result.contains((short) 2));
        assertTrue(result.contains((short) 3));
    }

    @Test
    public void testFlatMapShortArray() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        ShortFunction<short[]> mapper = s -> new short[] { s, (short) (s + 1) };
        List<Short> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains((short) 1));
        assertTrue(result.contains((short) 2));
        assertTrue(result.contains((short) 3));
    }

    @Test
    public void testFlatMap() {
        long count = createShortStream((short) 1, (short) 2, (short) 3).parallel().flatMap(x -> createShortStream(x, x, x)).count();
        assertEquals(9, count);
    }

    @Test
    @DisplayName("Test flatmap with array method")
    public void testFlatmapArray() {
        ShortStream flattened = parallelStream.flatMapArray(s -> new short[] { s, (short) (s * 2) });
        short[] result = flattened.sorted().toArray();

        assertEquals(20, result.length);

        parallelStream = createShortStream(new short[] { 1, 2, 3 });
        flattened = parallelStream.flatMapArray(s -> s % 2 == 0 ? new short[] { s } : new short[0]);
        assertArrayEquals(new short[] { 2 }, flattened.toArray());
    }

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatMap(s -> ShortStream.of(s, (short) (s * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatMapArray(s -> new short[] { s, (short) (s * 2) }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatmap(s -> Arrays.asList((Short) s, (short) (s * 2))).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback
        short[] r = createShortStream(new short[] { 1, 2 }).flatmap(s -> Arrays.asList((Short) s, (short) (s * 10))).toArray();
        java.util.Arrays.sort(r);
        assertArrayEquals(new short[] { 1, 2, 10, 20 }, r);

        // empty
        assertEquals(0, createShortStream(new short[] {}).flatmap(s -> Arrays.asList((Short) s)).count());
        assertEquals(0, createShortStream(TEST_ARRAY).flatmap(s -> java.util.Collections.<Short> emptyList()).count());
        assertEquals(0, createShortStream(TEST_ARRAY).flatmap(s -> (java.util.Collection<Short>) null).count());

        // null elements -> (short) 0
        short[] withNulls = createShortStream(new short[] { 1, 2 }).flatmap(s -> Arrays.asList((Short) null, s)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new short[] { 0, 0, 1, 2 }, withNulls);
    }

    @Test
    public void testFlatMap_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 1 }).flatMap(s -> ShortStream.of(s, (short) (s + 10))).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains((short) 1));
        assertTrue(result.contains((short) 11));
    }

    @Test
    public void testFlatmap_SequentialFallback() {
        List<Short> result = createShortStream(new short[] { (short) 1 }).flatMapArray(s -> new short[] { s, (short) (s + 10) }).toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testFlatMapToInt() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        ShortFunction<IntStream> mapper = s -> IntStream.of(s, s * 2);
        List<Integer> result = stream.flatMapToInt(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(4));
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatMapToInt(s -> IntStream.of((int) s)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createShortStream(new short[] { (short) 1 }).flatMapToInt(s -> IntStream.of((int) s)).toList();
        assertEquals(1, result.size());
        assertEquals(1, result.get(0));
    }

    @Test
    public void testFlatMapToObjStream() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        ShortFunction<Stream<String>> mapper = s -> Stream.of(String.valueOf(s), String.valueOf(s + 1));
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("1"));
        assertTrue(result.contains("2"));
        assertTrue(result.contains("3"));
    }

    @Test
    public void testFlatMapToObjCollection() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        ShortFunction<Collection<String>> mapper = s -> {
            List<String> list = new ArrayList<>();
            list.add(String.valueOf(s));
            list.add(String.valueOf(s + 1));
            return list;
        };
        List<String> result = stream.flatmapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("1"));
        assertTrue(result.contains("2"));
        assertTrue(result.contains("3"));
    }

    @Test
    @DisplayName("Test flatMapToObj method")
    public void testFlatMapToObj() {
        Stream<String> flattened = parallelStream.flatMapToObj(s -> Stream.of("A" + s, "B" + s));
        List<String> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B10"));
    }

    @Test
    @DisplayName("Test flatmapToObj with collection method")
    public void testFlatmapToObjCollection() {
        Stream<Short> flattened = parallelStream.flatmapToObj(s -> Arrays.asList(Short.valueOf(s), Short.valueOf((short) (s * 10))));
        List<Short> result = flattened.sorted().toList();

        assertEquals(20, result.size());
        assertEquals(Short.valueOf((short) 1), result.get(0));
        assertEquals(Short.valueOf((short) 100), result.get(19));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatMapToObj(s -> Stream.of(s, (short) (s * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).flatmapToObj(s -> Arrays.asList(s, (short) (s * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createShortStream(new short[] { (short) 1 }).flatMapToObj(s -> Stream.of("v" + s)).toList();
        assertEquals(1, result.size());
        assertEquals("v1", result.get(0));
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createShortStream(new short[] { (short) 1 }).flatmapToObj(s -> Arrays.asList("a" + s, "b" + s)).toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        List<Short> result = createShortStream(new short[] { (short) 5 }).peek(s -> count.incrementAndGet()).toList();
        assertEquals(1, result.size());
        assertEquals(1, count.get());
    }

    @Test
    public void testOnEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        long total = createShortStream(TEST_ARRAY).peek(s -> count.incrementAndGet()).count();
        assertEquals(TEST_ARRAY.length, total);
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testOnEach() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        List<Short> consumed = new ArrayList<>();
        ShortConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(s -> {
        });

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger sum = new AtomicInteger(0);
        createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).forEach(s -> sum.addAndGet(s));
        assertEquals(15, sum.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createShortStream(TEST_ARRAY).forEach(s -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createShortStream(new short[] { (short) 5 }).forEach(s -> count.incrementAndGet());
        assertEquals(1, count.get());
    }

    @Test
    public void testForEach() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        List<Short> consumed = new ArrayList<>();
        ShortConsumer action = it -> {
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
        ShortStream stream = createShortStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(s -> {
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

        parallelStream.forEach(s -> {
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
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        Map<String, String> result = stream.toMap(s -> String.valueOf(s), s -> "Value_" + s, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("Value_1", result.get("1"));
        assertEquals("Value_2", result.get("2"));
        assertEquals("Value_3", result.get("3"));
    }

    @Test
    public void testToMap_ParallelPath() {
        Map<Short, Short> result = createShortStream(TEST_ARRAY).toMap(s -> s, s -> (short) (s * 2), (a, b) -> a, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Short> result = createShortStream(new short[] { (short) 5 }).toMap(s -> "k" + s, s -> s, (v1, v2) -> v1, java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals((short) 5, (short) result.get("k5"));
    }

    @Test
    public void testGroupTo() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 1, 3, 2 });
        Map<String, List<Short>> result = stream.groupTo(s -> String.valueOf(s), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of((short) 1, (short) 1), result.get("1"));
        assertEquals(List.of((short) 2, (short) 2), result.get("2"));
        assertEquals(List.of((short) 3), result.get("3"));
    }

    @Test
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Short>> result = createShortStream(TEST_ARRAY).groupTo(s -> s % 2 == 0, Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Short>> result = createShortStream(new short[] { (short) 5 }).groupTo(s -> s % 2 != 0, Collectors.toList(), java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals(1, result.get(true).size());
    }

    @Test
    public void testReduce_SequentialFallback() {
        short result = createShortStream(new short[] { (short) 5 }).reduce((short) 0, (s1, s2) -> (short) (s1 + s2));
        assertEquals((short) 5, result);

        OptionalShort opt = createShortStream(new short[] { (short) 7 }).reduce((s1, s2) -> (short) (s1 + s2));
        assertTrue(opt.isPresent());
        assertEquals((short) 7, opt.get());
    }

    @Test
    public void testReduceWithIdentity() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        ShortBinaryOperator op = (s1, s2) -> (short) (s1 + s2);
        short result = stream.reduce((short) 0, op);
        assertEquals((short) 6, result);

        ShortStream emptyStream = createShortStream(new short[] {});
        short emptyResult = emptyStream.reduce((short) 100, op);
        assertEquals((short) 100, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        ShortBinaryOperator accumulator = (s1, s2) -> (short) (s1 + s2);
        OptionalShort result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals((short) 6, result.get());

        ShortStream emptyStream = createShortStream(new short[] {});
        OptionalShort emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce() {
        short sum = parallelStream.reduce((a, b) -> (short) (a + b)).orElse((short) -1);
        short expectedSum = (short) N.sum(largeArray);
        assertEquals(expectedSum, sum);
        assertFalse(emptyParallelStream.reduce((a, b) -> (short) (a + b)).isPresent());
    }

    @Test
    public void testReduce_WithIdentity_ParallelPath() {
        short result = createShortStream(TEST_ARRAY).reduce((short) 0, (s1, s2) -> (short) Math.max(s1, s2));
        assertEquals((short) 26, result);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalShort result = createShortStream(TEST_ARRAY).reduce((s1, s2) -> (short) Math.max(s1, s2));
        assertTrue(result.isPresent());
        assertEquals((short) 26, result.get());
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals((short) 72,
                createIteratorSplitStrategyShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8, (short) 13)
                        .reduce((short) 0, (left, right) -> (short) (left + right)));

        OptionalShort reduced = createIteratorSplitStrategyShortStream((short) 21, (short) 2, (short) 4).reduce((left, right) -> (short) (left + right));
        assertTrue(reduced.isPresent());
        assertEquals((short) 27, reduced.get());

        OptionalShort firstMatch = createIteratorSplitStrategyShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8,
                (short) 13).findFirst(s -> {
                    if (s == 21) {
                        try {
                            Thread.sleep(10L);
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    return s > 5 && (s & 1) == 1;
                });
        assertTrue(firstMatch.isPresent());
        assertEquals((short) 21, firstMatch.get());

        OptionalShort anyMatch = createIteratorSplitStrategyShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8,
                (short) 13).findAny(s -> s > 5 && (s & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        OptionalShort lastMatch = createIteratorSplitStrategyShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8,
                (short) 13).findLast(s -> {
                    if (s == 13) {
                        try {
                            Thread.sleep(10L);
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    return s > 5 && (s & 1) == 1;
                });
        assertTrue(lastMatch.isPresent());
        assertEquals((short) 13, lastMatch.get());
    }

    @Test
    public void testCollect() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        List<Short> collectedList = stream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(List.of((short) 1, (short) 2, (short) 3), collectedList);
    }

    // Tests covering parallel code paths with large array

    @Test
    public void testCollect_ArraySplitStrategy_ParallelPath() {
        // Uses ARRAY splitStrategy (default), 26 elements, 4 threads - goes parallel
        List<Short> result = createShortStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect_IteratorSplitStrategy_ParallelPath() {
        // Uses ITERATOR splitStrategy, 26 elements, 4 threads - goes through iterator path
        List<Short> result = createIteratorSplitStrategyShortStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect_empty() {
        parallelStream = createShortStream(new short[] {});
        List<Short> collectedList = parallelStream.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertTrue(collectedList.isEmpty());
    }

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Short> result = createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of((short) 1, (short) 2, (short) 3), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createShortStream(TEST_ARRAY).anyMatch(s -> s == 13));
        assertFalse(createShortStream(TEST_ARRAY).anyMatch(s -> s == 100));
        assertFalse(createShortStream(new short[] {}).anyMatch(s -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createShortStream(new short[] { (short) 5 }).anyMatch(s -> s == 5));
        assertFalse(createShortStream(new short[] { (short) 5 }).anyMatch(s -> s > 10));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createShortStream(TEST_ARRAY).allMatch(s -> s >= 1 && s <= 26));
        assertFalse(createShortStream(TEST_ARRAY).allMatch(s -> s < 26));
        assertTrue(createShortStream(new short[] {}).allMatch(s -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createShortStream(new short[] { (short) 5 }).allMatch(s -> s > 0));
        assertFalse(createShortStream(new short[] { (short) 5 }).allMatch(s -> s > 10));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createShortStream(TEST_ARRAY).noneMatch(s -> s == 100));
        assertFalse(createShortStream(TEST_ARRAY).noneMatch(s -> s == 1));
        assertTrue(createShortStream(new short[] {}).noneMatch(s -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).anyMatch(s -> s > 4));
        assertFalse(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).anyMatch(s -> s > 10));

        assertTrue(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).allMatch(s -> s >= 1 && s <= 3));
        assertFalse(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).allMatch(s -> s < 3));

        assertTrue(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).noneMatch(s -> s > 10));
        assertFalse(createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3).noneMatch(s -> s > 2));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createShortStream(new short[] { (short) 5 }).noneMatch(s -> s > 10));
        assertFalse(createShortStream(new short[] { (short) 5 }).noneMatch(s -> s == 5));
    }

    @Test
    public void testFindFirst_SequentialFallback() {
        OptionalShort found = createShortStream(new short[] { (short) 5 }).findFirst(s -> s == 5);
        assertTrue(found.isPresent());
        assertEquals((short) 5, found.get());

        OptionalShort notFound = createShortStream(new short[] { (short) 5 }).findFirst(s -> s > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindFirst() {
        ShortStream stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort result = stream.findFirst(s -> s == 1);
        assertTrue(result.isPresent());
        assertEquals((short) 1, result.get());

        stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort notFound = stream.findFirst(s -> s == 10);
        assertFalse(notFound.isPresent());

        OptionalShort empty = createShortStream(new short[] {}).findFirst(s -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findFirst with predicate method")
    public void testFindFirstWithPredicate() throws Exception {
        OptionalShort result = parallelStream.findFirst(s -> s > 5);

        assertTrue(result.isPresent());
        assertEquals(6, result.get());

        parallelStream = createShortStream(TEST_ARRAY);
        result = parallelStream.findFirst(s -> s > 30);
        assertFalse(result.isPresent());

        parallelStream = createShortStream(TEST_ARRAY);
        result = parallelStream.findFirst(s -> s == 1);
        assertTrue(result.isPresent());
        assertEquals(1, result.get());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalShort found = createShortStream(new short[] { (short) 5 }).findAny(s -> s == 5);
        assertTrue(found.isPresent());
        assertEquals((short) 5, found.get());

        OptionalShort notFound = createShortStream(new short[] { (short) 5 }).findAny(s -> s > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindAny() {
        ShortStream stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort result = stream.findAny(s -> s == 1);
        assertTrue(result.isPresent());
        assertEquals((short) 1, result.get());

        stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort notFound = stream.findAny(s -> s == 10);
        assertFalse(notFound.isPresent());

        OptionalShort empty = createShortStream(new short[] {}).findAny(s -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findAny with predicate method")
    public void testFindAnyWithPredicate() throws Exception {
        OptionalShort result = parallelStream.findAny(s -> s > 5);

        assertTrue(result.isPresent());
        assertTrue(result.get() > 5);

        parallelStream = createShortStream(TEST_ARRAY);
        result = parallelStream.findAny(s -> s > 30);
        assertFalse(result.isPresent());

        parallelStream = createShortStream(new short[] { 5 });
        result = parallelStream.findAny(s -> s == 5);
        assertTrue(result.isPresent());
        assertEquals(5, result.get());
    }

    @Test
    public void testFindLast_SequentialFallback() {
        OptionalShort found = createShortStream(new short[] { (short) 5 }).findLast(s -> s == 5);
        assertTrue(found.isPresent());
        assertEquals((short) 5, found.get());

        OptionalShort notFound = createShortStream(new short[] { (short) 5 }).findLast(s -> s > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindLast() {
        ShortStream stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort result = stream.findLast(s -> s == 1);
        assertTrue(result.isPresent());
        assertEquals((short) 1, result.get());

        stream = createShortStream(new short[] { 4, 2, 1, 3, 1 });
        OptionalShort notFound = stream.findLast(s -> s == 10);
        assertFalse(notFound.isPresent());

        OptionalShort empty = createShortStream(new short[] {}).findLast(s -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    @DisplayName("Test findLast with predicate method")
    public void testFindLastWithPredicate() throws Exception {
        OptionalShort result = parallelStream.findLast(s -> s < 5);

        assertTrue(result.isPresent());
        assertEquals(4, result.get());

        parallelStream = createShortStream(TEST_ARRAY);
        result = parallelStream.findLast(s -> s > 30);
        assertFalse(result.isPresent());

        parallelStream = createShortStream(TEST_ARRAY);
        result = parallelStream.findLast(s -> s == 10);
        assertTrue(result.isPresent());
        assertEquals(10, result.get());
    }

    @Test
    public void testZipWithBinaryOperator() {
        ShortStream streamA = createShortStream(new short[] { 1, 2, 3 });
        ShortStream streamB = ShortStream.of((short) 10, (short) 20, (short) 30);
        ShortBinaryOperator zipper = (s1, s2) -> (short) (s1 + s2);
        List<Short> result = streamA.zipWith(streamB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals((short) 11, result.get(0));
        assertEquals((short) 22, result.get(1));
        assertEquals((short) 33, result.get(2));
    }

    @Test
    public void testZipWithTernaryOperator() {
        ShortStream streamA = createShortStream(new short[] { 1, 2 });
        ShortStream streamB = ShortStream.of((short) 10, (short) 20);
        ShortStream streamC = ShortStream.of((short) 100, (short) 101);
        ShortTernaryOperator zipper = (s1, s2, s3) -> (short) (s1 + s2 + s3);
        List<Short> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals((short) (1 + 10 + 100), result.get(0));
        assertEquals((short) (2 + 20 + 101), result.get(1));
    }

    @Test
    public void testZipWithTwoStreams() {
        ShortStream s1 = createShortStream(largeArray).parallel();
        ShortStream s2 = createShortStream(largeArray).parallel();
        long count = s1.zipWith(s2, (a, b) -> (short) (a + b)).count();
        assertEquals(largeArray.length, count);

        long sum = createShortStream(largeArray).parallel().zipWith(createShortStream(largeArray), (a, b) -> (short) (a + b)).sum();
        assertEquals(N.sum(largeArray) * 2, sum);
    }

    @Test
    public void testZipWithThreeStreams() {
        ShortStream s1 = createShortStream(largeArray).parallel();
        ShortStream s2 = createShortStream(largeArray).parallel();
        ShortStream s3 = createShortStream(largeArray).parallel();
        long sum = s1.zipWith(s2, s3, (a, b, c) -> (short) (a + b + c)).sum();
        assertEquals(N.sum(largeArray) * 3, sum);
    }

    @Test
    @DisplayName("Test zipWith two streams with default values")
    public void testZipWithBinaryDefaults() {
        ShortStream stream2 = createShortStream(new short[] { 10, 20, 30 });
        short[] result = parallelStream.zipWith(stream2, (short) 0, (short) 100, (a, b) -> (short) (a + b)).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(11, result[0]);
        assertEquals(22, result[1]);
        assertEquals(33, result[2]);
        assertEquals(104, result[3]);
    }

    @Test
    @DisplayName("Test zipWith three streams with default values")
    public void testZipWithTernaryDefaults() {
        ShortStream stream2 = createShortStream(new short[] { 10, 20 });
        ShortStream stream3 = createShortStream(new short[] { 1, 2, 3, 4 });
        short[] result = parallelStream.zipWith(stream2, stream3, (short) 0, (short) 0, (short) 1, (a, b, c) -> (short) (a + b + c)).sorted().toArray();

        assertEquals(10, result.length);
        assertEquals(6, result[0]);
        assertEquals(6, result[1]);
        assertEquals(24, result[9]);
    }

    @Test
    public void testZipWithBinary_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).zipWith(ShortStream.of(TEST_ARRAY), (a, b) -> (short) (a + b)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createShortStream(TEST_ARRAY).zipWith(ShortStream.of(TEST_ARRAY), ShortStream.of(TEST_ARRAY), (a, b, c) -> (short) (a + b + c)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        short[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createShortStream(TEST_ARRAY).zipWith(ShortStream.of(shorter), (short) 0, (short) -1, (a, b) -> (short) (a + b)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        short[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createShortStream(TEST_ARRAY)
                .zipWith(ShortStream.of(shorter), ShortStream.of(shorter), (short) 0, (short) -1, (short) -2, (a, b, c) -> (short) (a + b + c))
                .count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        ShortStream streamA = createShortStream(new short[] { 1, 2 });
        ShortStream streamB = ShortStream.of((short) 10, (short) 20, (short) 30);
        short valA = 0;
        short valB = -1;
        ShortBinaryOperator zipper = (s1, s2) -> {
            if (s1 == valA) {
                return s2;
            }
            if (s2 == valB) {
                return s1;
            }
            return (short) (s1 + s2);
        };
        List<Short> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals((short) 11, result.get(0));
        assertEquals((short) 22, result.get(1));
        assertEquals((short) 30, result.get(2));
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        ShortStream streamA = createShortStream(new short[] { 1 });
        ShortStream streamB = ShortStream.of((short) 10, (short) 20);
        ShortStream streamC = ShortStream.of((short) 100, (short) 101, (short) 102);
        short valA = 0;
        short valB = -1;
        short valC = -2;
        ShortTernaryOperator zipper = (s1, s2, s3) -> {
            return (short) (s1 + s2 + s3);
        };
        List<Short> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertEquals((short) (1 + 10 + 100), result.get(1));
        assertEquals((short) (0 + 20 + 101), result.get(2));
        assertEquals((short) (0 + -1 + 102), result.get(0));
    }

    @Test
    public void testZipWithDefaultValues() {
        short[] shortArr = { 10, 20 };
        ShortStream s1 = createShortStream(smallArray).parallel();
        ShortStream s2 = createShortStream(shortArr).parallel();

        ShortList result = s1.zipWith(s2, (short) 99, (short) 100, (a, b) -> (short) (a + b)).toShortList();

        ShortList expected = new ShortList();
        expected.add((short) (1 + 10));
        expected.add((short) (2 + 20));
        expected.add((short) (3 + 100));
        expected.add((short) (4 + 100));
        expected.add((short) (5 + 100));

        assertHaveSameElements(expected.boxed(), result.boxed());
    }

    @Test
    @DisplayName("Test zipWith two streams with binary operator")
    public void testZipWithBinary() {
        ShortStream stream2 = createShortStream(new short[] { 10, 20, 30, 40, 50 });
        ShortStream zipped = parallelStream.zipWith(stream2, (a, b) -> (short) (a + b));
        short[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new short[] { 11, 22, 33, 44, 55 }, result);

        parallelStream = createShortStream(new short[] { 1, 2, 3 });
        stream2 = createShortStream(new short[] { 10, 20, 30, 40, 50 });
        zipped = parallelStream.zipWith(stream2, (a, b) -> (short) (a * b));
        assertEquals(3, zipped.count());
    }

    @Test
    @DisplayName("Test zipWith three streams with ternary operator")
    public void testZipWithTernary() {
        ShortStream stream2 = createShortStream(new short[] { 10, 20, 30, 40, 50 });
        ShortStream stream3 = createShortStream(new short[] { 100, 100, 100, 100, 100 });
        ShortStream zipped = parallelStream.zipWith(stream2, stream3, (a, b, c) -> (short) ((a + b) * c / 100));
        short[] result = zipped.toArray();

        assertEquals(5, result.length);
        assertHaveSameElements(new short[] { 11, 22, 33, 44, 55 }, result);
    }

    @Test
    public void testZipWithDefaultValues_SequentialFallback() {
        List<Short> result = ShortStream.of((short) 1, (short) 2, (short) 3)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(ShortStream.of((short) 10), (short) 0, (short) -1, (a, b) -> (short) (a + b))
                .toList();

        assertEquals(Arrays.asList((short) 11, (short) 1, (short) 2), result);
    }

    @Test
    public void testIsParallel() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
    }

    @Test
    public void testSequential() {
        ShortStream parallelStream = createShortStream(TEST_ARRAY);
        ShortStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Short> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        for (int i = 0; i < TEST_ARRAY.length; i++) {
            assertEquals(TEST_ARRAY[i], result.get(i));
        }
        parallelStream.close();
        sequentialStream.close();
    }

    @Test
    public void testSequential_ParallelPath() {
        ShortStream parallel = createShortStream(TEST_ARRAY);
        assertTrue(parallel.isParallel());
        ShortStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(TEST_ARRAY.length, seq.count());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayShortStream) createShortStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayShortStream) createShortStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayShortStream) createShortStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    @DisplayName("Test method chaining")
    public void testMethodChaining() {
        List<String> result = parallelStream.filter(s -> s > 3)
                .map(s -> (short) (s * 2))
                .flatMapToObj(s -> Stream.of("Value: " + s, "Half: " + (s / 2)))
                .sorted()
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.contains("Value: 8"));
        assertTrue(result.contains("Half: 4"));
    }

    @Test
    public void testOnClose() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        ShortStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        ShortStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testOnCloseEmptyHandler() {
        ShortStream stream = createShortStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    @DisplayName("Test overflow scenarios")
    public void testOverflowScenarios() {
        parallelStream = createShortStream(new short[] { Short.MAX_VALUE, 1, 1 });

        // parallel map() re-wraps into an iterator-based stream, so encounter order is not guaranteed
        short[] result = parallelStream.map(s -> (short) (s * 2)).sorted().toArray();
        assertArrayEquals(new short[] { -2, 2, 2 }, result);
    }

    @Test
    @DisplayName("Test boundary values")
    public void testBoundaryValues() {
        short[] boundaryArray = new short[] { Short.MIN_VALUE, (short) (Short.MIN_VALUE + 1), -1, 0, 1, (short) (Short.MAX_VALUE - 1), Short.MAX_VALUE };

        parallelStream = createShortStream(boundaryArray);

        short[] result = parallelStream.sorted().toArray();
        assertEquals(7, result.length);
        assertEquals(Short.MIN_VALUE, result[0]);
        assertEquals(Short.MAX_VALUE, result[6]);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final ShortStream source = ShortStream.of(new short[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final short[] source = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals((short) 9, ShortStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals((short) 9, ShortStream.of(source).parallel(ps).reduce((short) -1, (a, b) -> b));

        final List<Short> collected = ShortStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList((short) 0, (short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6, (short) 7, (short) 8, (short) 9), collected);
    }

    // ---- perf review 2026-09-26 G102 begin ----
    // G102-01: findFirst/findLast track the candidate index in primitive locals; pins lowest/highest-index results on both split strategies.
    @Test
    public void testFindFirstFindLast_primitiveCandidateTracking() {
        final short[] source = new short[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = (short) (i * 3 - 1500);
        }

        final List<ShortPredicate> predicates = Arrays.asList(value -> value % 7 == 0, value -> value > 1400, value -> value < -1400, value -> value == 1497,
                value -> value == -1500, value -> value == 2, value -> true, value -> false);

        for (final SplitStrategy splitStrategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (final int threadNum : new int[] { 2, 3, 4, 7 }) {
                for (final int[] range : new int[][] { { 0, 1000 }, { 5, 997 }, { 10, 12 } }) {
                    for (final ShortPredicate predicate : predicates) {
                        int first = -1;
                        int last = -1;

                        for (int i = range[0]; i < range[1]; i++) {
                            if (predicate.test(source[i])) {
                                if (first < 0) {
                                    first = i;
                                }

                                last = i;
                            }
                        }

                        final OptionalShort expectedFirst = first < 0 ? OptionalShort.empty() : OptionalShort.of(source[first]);
                        final OptionalShort expectedLast = last < 0 ? OptionalShort.empty() : OptionalShort.of(source[last]);

                        assertEquals(expectedFirst,
                                new ParallelArrayShortStream(source, range[0], range[1], false, threadNum, splitStrategy, null, false, new ArrayList<>())
                                        .findFirst(predicate::test));
                        assertEquals(expectedLast,
                                new ParallelArrayShortStream(source, range[0], range[1], false, threadNum, splitStrategy, null, false, new ArrayList<>())
                                        .findLast(predicate::test));
                    }
                }
            }

            for (final boolean last : new boolean[] { false, true }) {
                final AtomicInteger calls = new AtomicInteger();
                final ShortStream stream = new ParallelArrayShortStream(source, 0, source.length, false, 4, splitStrategy, null, false, new ArrayList<>());

                assertEquals(OptionalShort.empty(),
                        last ? stream.findLast(value -> calls.incrementAndGet() < 0) : stream.findFirst(value -> calls.incrementAndGet() < 0));
                assertEquals(source.length, calls.get());
            }

            final RuntimeException failure = new RuntimeException("find failure");

            assertSame(failure, assertThrows(RuntimeException.class,
                    () -> new ParallelArrayShortStream(source, 0, source.length, false, 4, splitStrategy, null, false, new ArrayList<>()).findFirst(value -> {
                        if (value == 0) {
                            throw failure;
                        }

                        return false;
                    })));
            assertSame(failure, assertThrows(RuntimeException.class,
                    () -> new ParallelArrayShortStream(source, 0, source.length, false, 4, splitStrategy, null, false, new ArrayList<>()).findLast(value -> {
                        if (value == 0) {
                            throw failure;
                        }

                        return false;
                    })));
        }
    }

    // ---- perf review 2026-09-26 G102 end ----
    // ---- deep review 2026-11-02 G120 begin ----
    // G120-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final short[] source = new short[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (short) (i % 26 + 3);
        }

        final com.landawn.abacus.util.function.ShortFunction<short[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new short[0];
                case 2:
                    return new short[] { v };
                default:
                    return new short[] { v, (short) (v + 100), (short) -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final short[] expected = ShortStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 38 : 32, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final short[] actual = new ParallelArrayShortStream(source, from, to, false, threads, strategy, null, false, new ArrayList<>())
                            .flatMapArray(mapper)
                            .toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final short[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelArrayShortStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new short[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { (short) 7, (short) 7, (short) 7, (short) 7 },
                new ParallelArrayShortStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> new short[] { (short) 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelArrayShortStream(source, 0, source.length, false, 3, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new short[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static ShortStream arrayParallel(final int threads, final short... elements) {
        return ShortStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(threads).build());
    }

    @Test
    public void testConstructorDefaults() {
        try (ParallelArrayShortStream s = new ParallelArrayShortStream(new short[] { 3, 1, 2 }, 0, 3, false, 0, null, null, false, null)) {
            assertTrue(s.isParallel());
            assertTrue(s.maxThreadNum() > 0);
            assertEquals(StreamBase.DEFAULT_SPLIT_STRATEGY, s.splitStrategy());
            assertEquals(6, s.sum());
        }
    }

    @Test
    public void testReduceWithEmptyTrailingSlice() {
        // 5 elements over 4 threads: slice size 2, so the 4th slice is empty
        assertEquals((short) 15, arrayParallel(4, (short) 1, (short) 2, (short) 3, (short) 4, (short) 5).reduce((a, b) -> (short) (a + b)).get());
        assertEquals((short) 15, arrayParallel(4, (short) 1, (short) 2, (short) 3, (short) 4, (short) 5).reduce((short) 0, (a, b) -> (short) (a + b)));
    }

    @Test
    public void testZipWithSingleElementGoesSequential() {
        assertArrayEquals(new short[] { 3 }, arrayParallel(4, (short) 1).zipWith(ShortStream.of((short) 2, (short) 9), (a, b) -> (short) (a + b)).toArray());
        assertArrayEquals(new short[] { 6 },
                arrayParallel(4, (short) 1).zipWith(ShortStream.of((short) 2), ShortStream.of((short) 3, (short) 4), (a, b, c) -> (short) (a + b + c))
                        .toArray());
    }

    private static ShortStream createShortStreamWithStrategy(final SplitStrategy strategy, final int threads, final short... elements) {
        return new ParallelArrayShortStream(elements, 0, elements.length, false, threads, strategy, null, false, null);
    }

    private static void assertSuppressedContains(final Throwable thrown, final String expectedMessage) {
        for (final Throwable suppressed : thrown.getSuppressed()) {
            if (expectedMessage.equals(suppressed.getMessage())) {
                return;
            }
        }

        throw new AssertionError("Expected suppressed exception with message '" + expectedMessage + "', got: " + Arrays.toString(thrown.getSuppressed()),
                thrown);
    }

    /**
     * Drains {@code derived} through its iterator until the worker failure surfaces, then checks - while the outer
     * stream is still open - that the failing mapped stream has already been closed and its close failure suppressed
     * into the primary failure. A mapped stream that is only closed together with the outer stream fails here.
     *
     * @param mappedClosed set by the mapped stream's close handler
     * @param expectedSuppressedMessage the message of the mapped stream's close failure
     * @param derived the flat-mapped stream under test; closed by this method
     * @return the surfaced failure
     */
    private static IllegalStateException assertFailureSurfacesWithMappedStreamAlreadyClosed(final AtomicBoolean mappedClosed,
            final String expectedSuppressedMessage, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> derived) {
        Throwable primary = null;

        try {
            final Iterator<?> iter = derived.iterator();
            final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
                while (iter.hasNext()) {
                    iter.next();
                }
            });

            assertTrue(mappedClosed.get(), "the mapped stream must be closed when its failure surfaces, before the outer stream is closed");
            assertSuppressedContains(thrown, expectedSuppressedMessage);
            return thrown;
        } catch (final Throwable e) {
            primary = e;
            throw e;
        } finally {
            try {
                derived.close();
            } catch (final Throwable closeFailure) {
                if (primary == null) {
                    throw closeFailure;
                }

                primary.addSuppressed(closeFailure);
            }
        }
    }

    /**
     * A failure of the mapped stream's {@code iteratorEx()}, {@code hasNext()} or {@code next()} closes that mapped stream
     * at once (suppressing its close failure) - not only later, when the outer flat-mapped stream is closed.
     */
    @Test
    public void testFlatMapFailureCleanupAndSuppressedCloseException() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // flatMap: iteratorEx(), hasNext(), nextShort()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short iteratorEx close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMap(s -> {
                            if (s == 1) {
                                return ShortStream.empty();
                            }

                            return new ArrayShortStream(new short[] { s }) {
                                @Override
                                ShortIteratorEx iteratorEx() {
                                    throw new IllegalStateException("short iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short iteratorEx close boom");
                            });
                        }));

                assertEquals("short iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short hasNext close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMap(s -> {
                            if (s == 1) {
                                return ShortStream.empty();
                            }

                            return ShortStream.of(new ShortIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("short hasNext boom");
                                }

                                @Override
                                public short nextShort() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short hasNext close boom");
                            });
                        }));

                assertEquals("short hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short next close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMap(s -> {
                            if (s == 1) {
                                return ShortStream.empty();
                            }

                            return ShortStream.of(new ShortIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public short nextShort() {
                                    throw new IllegalStateException("short next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short next close boom");
                            });
                        }));

                assertEquals("short next boom", thrown.getMessage());
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->int iteratorEx close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToInt(s -> {
                            if (s == 1) {
                                return IntStream.empty();
                            }

                            return new ArrayIntStream(new int[] { s }) {
                                @Override
                                IntIteratorEx iteratorEx() {
                                    throw new IllegalStateException("short->int iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->int iteratorEx close boom");
                            });
                        }));

                assertEquals("short->int iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->int hasNext close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToInt(s -> {
                            if (s == 1) {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("short->int hasNext boom");
                                }

                                @Override
                                public int nextInt() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->int hasNext close boom");
                            });
                        }));

                assertEquals("short->int hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->int next close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToInt(s -> {
                            if (s == 1) {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public int nextInt() {
                                    throw new IllegalStateException("short->int next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->int next close boom");
                            });
                        }));

                assertEquals("short->int next boom", thrown.getMessage());
            }

            // flatMapToObj: iteratorEx(), hasNext(), next()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->obj iteratorEx close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToObj(s -> {
                            if (s == 1) {
                                return Stream.<String> empty();
                            }

                            return new ArrayStream<String>(new String[] { "s" + s }) {
                                @Override
                                ObjIteratorEx<String> iteratorEx() {
                                    throw new IllegalStateException("short->obj iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->obj iteratorEx close boom");
                            });
                        }));

                assertEquals("short->obj iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->obj hasNext close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToObj(s -> {
                            if (s == 1) {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("short->obj hasNext boom");
                                }

                                @Override
                                public String next() {
                                    return null;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->obj hasNext close boom");
                            });
                        }));

                assertEquals("short->obj hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "short->obj next close boom",
                        createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).flatMapToObj(s -> {
                            if (s == 1) {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public String next() {
                                    throw new IllegalStateException("short->obj next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("short->obj next close boom");
                            });
                        }));

                assertEquals("short->obj next boom", thrown.getMessage());
            }
        }
    }

    @Test
    public void testFlatMapAndFlatMapArrayEarlyCloseConcurrency() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 5; iter++) {
                try (ShortStream s = createShortStreamWithStrategy(strategy, 4, TEST_ARRAY)
                        .flatMapArray(v -> new short[] { v, (short) (v + 1), (short) (v + 2), (short) (v + 3) })) {
                    final ShortIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextShort();
                }

                try (ShortStream s = createShortStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMap(v -> ShortStream.of(v, (short) (v + 1), (short) (v + 2)))) {
                    final ShortIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextShort();
                }

                try (IntStream s = createShortStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMapToInt(v -> IntStream.of(v, v + 1, v + 2))) {
                    final IntIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextInt();
                }

                try (Stream<Short> s = createShortStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMapToObj(v -> Stream.of(v, v, v))) {
                    final Iterator<Short> it = s.iterator();
                    assertTrue(it.hasNext());
                    it.next();
                }
            }
        }
    }

    @Test
    public void testToMapAndGroupToRewrittenParallelPathsAndEdgeCases() {
        // 1. toMap happy path under SplitStrategy.ITERATOR
        final Map<Integer, Integer> iterMap = createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6)
                .toMap(s -> s % 2, s -> (int) s, Integer::sum, HashMap::new);
        assertEquals(9, iterMap.get(1));
        assertEquals(12, iterMap.get(0));

        // 2. toMap / groupTo merge partial results in slice order under SplitStrategy.ARRAY, so encounter order is kept for
        //    mergeFunction, LinkedHashMap key order and order-sensitive downstream collectors. 256 elements with a yield per
        //    element make the workers interleave, so handing out elements through a shared cursor (what the former boxed()
        //    delegation did whatever the split strategy) reliably breaks the orders checked here.
        final short[] ordered = new short[256];

        for (int i = 0; i < ordered.length; i++) {
            ordered[i] = (short) (i * 7 - 300);
        }

        final Map<String, String> expectedOrderMap = ShortStream.of(ordered)
                .toMap(s -> s % 2 == 0 ? "even" : "odd", String::valueOf, (a, b) -> a + "," + b, HashMap::new);
        final List<Short> expectedKeyOrder = ShortStream.of(ordered).boxed().toList();
        final Map<Integer, List<Short>> expectedGroups = ShortStream.of(ordered).groupTo(s -> s & 3, Collectors.toList(), HashMap::new);

        for (int round = 0; round < 5; round++) {
            final Map<String, String> orderMap = createShortStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).toMap(s -> {
                Thread.yield();
                return s % 2 == 0 ? "even" : "odd";
            }, String::valueOf, (a, b) -> a + "," + b, HashMap::new);
            assertEquals(expectedOrderMap, orderMap);

            final Map<Short, Short> keyOrderMap = createShortStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).toMap(s -> {
                Thread.yield();
                return s;
            }, s -> s, (a, b) -> a, java.util.LinkedHashMap::new);
            assertEquals(expectedKeyOrder, new ArrayList<>(keyOrderMap.keySet()));

            final Map<Integer, List<Short>> grouped = createShortStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).groupTo(s -> {
                Thread.yield();
                return s & 3;
            }, Collectors.toList(), HashMap::new);
            assertEquals(expectedGroups, grouped);
        }

        // 3. toMap permits null keys with HashMap, rejects null mapFactory result
        final Map<String, Integer> nullKeyMap = arrayParallel(2, (short) 1, (short) 2, (short) 3).toMap(s -> (String) null, s -> (int) s, Integer::sum,
                HashMap::new);
        assertEquals(6, nullKeyMap.get(null));

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            assertThrows(NullPointerException.class,
                    () -> createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2).toMap(s -> s, s -> s, (a, b) -> a, () -> (Map<Short, Short>) null));
        }

        // 4. groupTo happy path under SplitStrategy.ITERATOR
        final Map<Integer, Long> iterGrouped = createIteratorSplitStrategyShortStream((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6)
                .groupTo(s -> s % 2, Collectors.counting(), HashMap::new);
        assertEquals(3L, iterGrouped.get(0));
        assertEquals(3L, iterGrouped.get(1));

        // 5. groupTo closes source stream when downstream Collector accessor throws
        final AtomicBoolean closedOnAccessorFailure = new AtomicBoolean(false);
        final Collector<Short, List<Short>, List<Short>> failingAccessorCollector = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Short>> supplier() {
                throw new IllegalStateException("short supplier accessor boom");
            }

            @Override
            public java.util.function.BiConsumer<List<Short>, Short> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Short>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Short>, List<Short>> finisher() {
                return x -> x;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
        assertThrows(IllegalStateException.class, () -> arrayParallel(2, (short) 1, (short) 2, (short) 3).onClose(() -> closedOnAccessorFailure.set(true))
                .groupTo(s -> s, failingAccessorCollector, HashMap::new));
        assertTrue(closedOnAccessorFailure.get());

        // 6. groupTo null-key rejection, null containers, IDENTITY_FINISH skipping finisher, non-IDENTITY_FINISH replacement
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
            // (round 12, D1): a null key is permitted now (was NullPointerException); the stream is still closed.
            assertEquals(java.util.Collections.singletonMap(null, 3L),
                    createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2, (short) 3).onClose(() -> closedOnNullKey.set(true))
                            .groupTo(s -> (String) null, Collectors.counting(), HashMap::new));
            assertTrue(closedOnNullKey.get());

            final AtomicInteger nullSupplierCalls = new AtomicInteger(0);
            final AtomicInteger nullAccumCalls = new AtomicInteger(0);
            final Collector<Short, Object, Object> nullContainerCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<Object> supplier() {
                    return () -> {
                        nullSupplierCalls.incrementAndGet();
                        return null;
                    };
                }

                @Override
                public java.util.function.BiConsumer<Object, Short> accumulator() {
                    return (acc, val) -> {
                        assertNull(acc);
                        nullAccumCalls.incrementAndGet();
                    };
                }

                @Override
                public java.util.function.BinaryOperator<Object> combiner() {
                    return (a, b) -> {
                        assertNull(a);
                        assertNull(b);
                        return null;
                    };
                }

                @Override
                public java.util.function.Function<Object, Object> finisher() {
                    throw new AssertionError("IDENTITY_FINISH must skip finisher()");
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return EnumSet.of(Characteristics.IDENTITY_FINISH);
                }
            };
            final Map<String, Object> nullContainerMap = createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2, (short) 3, (short) 4)
                    .groupTo(s -> "same", nullContainerCollector, HashMap::new);
            assertTrue(nullContainerMap.containsKey("same"));
            assertNull(nullContainerMap.get("same"));
            assertEquals(4, nullAccumCalls.get());
            // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
            assertEquals(4, nullSupplierCalls.get());

            final Collector<Short, List<Short>, Integer> nonIdentityCollector = Collector.of(ArrayList::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            }, List::size);
            final Map<Integer, Integer> finishedMap = createShortStreamWithStrategy(strategy, 2, (short) 1, (short) 2, (short) 3, (short) 4).groupTo(s -> s % 2,
                    nonIdentityCollector, HashMap::new);
            assertEquals(2, finishedMap.get(0));
            assertEquals(2, finishedMap.get(1));
        }
    }

    @Test
    public void testClosePropagatesToSequentialViewAndSuppressesSecondaryException() {
        // Normal close propagation to cached sequential() view and its close handlers
        {
            final AtomicBoolean parallelClosed = new AtomicBoolean(false);
            final AtomicBoolean seqClosed = new AtomicBoolean(false);
            final ShortStream par = createShortStream((short) 1, (short) 2, (short) 3);
            final ShortStream seq = par.sequential();
            assertSame(seq, par.sequential());
            par.onClose(() -> parallelClosed.set(true));
            seq.onClose(() -> seqClosed.set(true));

            par.close();

            assertTrue(parallelClosed.get());
            assertTrue(seqClosed.get());
            assertThrows(IllegalStateException.class, par::sequential);
            assertThrows(IllegalStateException.class, seq::toArray);
        }

        // seq.close() throws when super.close() succeeds
        {
            final ShortStream par = createShortStream((short) 1, (short) 2, (short) 3);
            final ShortStream seq = par.sequential();
            seq.onClose(() -> {
                throw new IllegalArgumentException("short seq close failure");
            });

            final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, par::close);
            assertEquals("short seq close failure", thrown.getMessage());
        }

        // Both super.close() and seq.close() throw -> seq exception suppressed on primary
        {
            final ShortStream par = createShortStream((short) 1, (short) 2, (short) 3);
            final ShortStream seq = par.sequential();
            par.onClose(() -> {
                throw new IllegalStateException("short parallel close primary");
            });
            seq.onClose(() -> {
                throw new IllegalArgumentException("short seq close secondary");
            });

            final IllegalStateException thrown = assertThrows(IllegalStateException.class, par::close);
            assertEquals("short parallel close primary", thrown.getMessage());
            assertSuppressedContains(thrown, "short seq close secondary");
        }
    }

    /**
     * The ITERATOR-split terminal operations lock a per-operation cursor, never the caller-visible backing array: each of
     * them must complete while another thread holds the array's monitor. They used to synchronize on the array, so they
     * blocked here (and unrelated streams over the same array contended with each other).
     */
    @Test
    @org.junit.jupiter.api.Timeout(120)
    public void testIteratorSplitTerminalOpsDoNotLockBackingArray() throws Exception {
        final short[] backing = new short[64];

        for (int i = 0; i < backing.length; i++) {
            backing[i] = (short) (i + 1);
        }

        final short last = backing[backing.length - 1];
        final CountDownLatch locked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread monitorHolder = new Thread(() -> {
            synchronized (backing) {
                locked.countDown();

                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        monitorHolder.setDaemon(true);
        monitorHolder.start();

        final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();

        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));

            final Map<String, java.util.concurrent.Callable<Object>> ops = new java.util.LinkedHashMap<>();
            ops.put("forEach", () -> {
                final AtomicInteger count = new AtomicInteger();
                createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).forEach(s -> count.incrementAndGet());
                return count.get();
            });
            ops.put("toMap", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).toMap(s -> s, s -> s, (a, b) -> a, HashMap::new).size());
            ops.put("groupTo",
                    () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing)
                            .groupTo(s -> s & 1, java.util.stream.Collectors.counting(), HashMap::new)
                            .size());
            ops.put("reduce(identity)", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).reduce((short) 0, (a, b) -> (short) (a + b)));
            ops.put("reduce", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).reduce((a, b) -> (short) (a + b)).get());
            ops.put("collect",
                    () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing)
                            .collect(AtomicInteger::new, (acc, s) -> acc.incrementAndGet(), (a, b) -> a.addAndGet(b.get()))
                            .get());
            ops.put("anyMatch", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).anyMatch(s -> false));
            ops.put("allMatch", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).allMatch(s -> true));
            ops.put("noneMatch", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).noneMatch(s -> false));
            ops.put("findFirst", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findFirst(s -> s == last).get());
            ops.put("findAny", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findAny(s -> s == last).get());
            ops.put("findLast", () -> createShortStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findLast(s -> s == backing[0]).get());

            final Map<String, Object> expected = new java.util.LinkedHashMap<>();
            expected.put("forEach", backing.length);
            expected.put("toMap", backing.length);
            expected.put("groupTo", 2);
            expected.put("reduce(identity)", ShortStream.of(backing).reduce((short) 0, (a, b) -> (short) (a + b)));
            expected.put("reduce", ShortStream.of(backing).reduce((a, b) -> (short) (a + b)).get());
            expected.put("collect", backing.length);
            expected.put("anyMatch", false);
            expected.put("allMatch", true);
            expected.put("noneMatch", true);
            expected.put("findFirst", last);
            expected.put("findAny", last);
            expected.put("findLast", backing[0]);

            for (final Map.Entry<String, java.util.concurrent.Callable<Object>> op : ops.entrySet()) {
                final java.util.concurrent.Future<Object> result = executor.submit(op.getValue());

                try {
                    assertEquals(expected.get(op.getKey()), result.get(5, TimeUnit.SECONDS), op.getKey());
                } catch (final java.util.concurrent.TimeoutException e) {
                    throw new AssertionError(op.getKey() + " blocked while another thread held the backing array's monitor", e);
                }
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
            monitorHolder.join(5000);
        }
    }

    /**
     * Every zipWith overload forwards this stream's {@code cancelUncompletedThreads} to {@code Stream.parallelZip}, so
     * closing the zipped stream early interrupts a zip worker blocked in the zip function.
     */
    @Test
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertShortZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ShortStream.of((short) 10, (short) 20), (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (short) (a + b);
                }));

        // 3-arg zipWith
        assertShortZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ShortStream.of((short) 10, (short) 20),
                ShortStream.of((short) 100, (short) 101), (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (short) (a + b);
                }));

        // 2-arg zipWith with defaults
        assertShortZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ShortStream.of((short) 10, (short) 20),
                (short) 0, (short) 0, (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (short) (a + b);
                }));

        // 3-arg zipWith with defaults
        assertShortZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ShortStream.of((short) 10, (short) 20),
                ShortStream.of((short) 100, (short) 101), (short) 0, (short) 0, (short) 0, (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (short) (a + b);
                }));
    }

    @FunctionalInterface
    private interface ShortZipFactory {
        ShortStream create(ShortStream source, CountDownLatch slowStarted, CountDownLatch releaseLatch, AtomicBoolean interrupted,
                CountDownLatch interruptedLatch);
    }

    private static void assertShortZipCancelsOnEarlyClose(final ShortZipFactory factory) throws InterruptedException {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final ShortStream source = new ParallelArrayShortStream(new short[] { 1, 2 }, 0, 2, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (ShortStream zipped = factory.create(source, slowStarted, releaseLatch, interrupted, interruptedLatch)) {
                final ShortIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextShort();
                assertTrue(slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
            assertTrue(interrupted.get());
        } finally {
            releaseLatch.countDown();
        }
    }

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayShortStream s = new ParallelArrayShortStream(new short[] { 1, 2 }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { 5, 6 },
                ShortStream.of((short) 5).parallel(4).flatMapArray(v -> new short[] { v, (short) (v + 1) }).toArray());

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final AtomicBoolean closed = new AtomicBoolean();
            final java.util.List<String> res = new ParallelArrayShortStream(new short[] { 1, 2, 3, 4, 5 }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(v -> v == 2 ? null : (v == 4 ? new String[0] : new String[] { "a" + v, "b" + v }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(java.util.Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            assertTrue(closed.get());
        }

        assertEquals(java.util.Arrays.asList("x7", "y7"),
                ShortStream.of((short) 7).parallel(4).flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ShortStream.of((short) 1, (short) 2, (short) 3).parallel(2).flatMapArrayToObj(v -> {
                    if (v == 2) {
                        throw new IllegalStateException("boom");
                    }
                    return new String[] { String.valueOf(v) };
                }).toList());
    }
}
