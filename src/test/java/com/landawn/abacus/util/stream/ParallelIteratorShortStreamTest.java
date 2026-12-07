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
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortTernaryOperator;
import com.landawn.abacus.util.function.ShortUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorShortStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final short[] TEST_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26 };
    private static final short[] DEFAULT_ARRAY = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
    private static final short[] SMALL_ARRAY = { 1, 2, 3, 4, 5 };

    private ShortStream parallelStream;
    private ShortStream emptyParallelStream;
    private short[] largeArray;
    private short[] smallArray;

    protected ShortStream createShortStream(short... elements) {
        return ShortStream.of(elements)
                .map(e -> (short) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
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

    @BeforeEach
    public void setUp() {
        largeArray = DEFAULT_ARRAY.clone();
        smallArray = SMALL_ARRAY.clone();
        parallelStream = createShortStream(largeArray);
        emptyParallelStream = createShortStream();
    }

    // ---- Sequential-fallback path: 1-thread iterator stream => canBeSequential(maxThreadNum) == true ----

    private ShortStream createSingleThreadStream(short... elements) {
        return ShortStream.of(elements)
                .map(e -> (short) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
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
    public void testFilter() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        List<Short> result = stream.filter(s -> s > 20).toList();
        assertEquals(6, result.size());
        for (Short s : result) {
            assertTrue(s > 20);
        }

        ShortStream emptyStream = createShortStream(new short[] {});
        List<Short> emptyResult = emptyStream.filter(s -> true).toList();
        assertEquals(0, emptyResult.size());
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
    public void testFilter_SequentialFallback() {
        List<Short> result = createSingleThreadStream((short) 1, (short) 2, (short) 3, (short) 4).filter(s -> s % 2 == 0).toList();
        assertHaveSameElements(Arrays.asList((short) 2, (short) 4), result);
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
        List<Short> result = createSingleThreadStream((short) 1, (short) 2, (short) 3, (short) 4).takeWhile(s -> s < 3).toList();
        assertHaveSameElements(Arrays.asList((short) 1, (short) 2), result);
    }

    @Test
    public void testDropWhile() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3, 4, 5 });
        List<Short> result = stream.dropWhile(s -> s < 4).toList();
        assertHaveSameElements(Arrays.asList((short) 4, (short) 5), result);

        ShortStream stream2 = createShortStream(new short[] { 1, 2, 3 });
        List<Short> result2 = stream2.dropWhile(s -> true).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Short> result = createSingleThreadStream((short) 1, (short) 2, (short) 3, (short) 4).dropWhile(s -> s < 3).toList();
        assertHaveSameElements(Arrays.asList((short) 3, (short) 4), result);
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
        List<Short> result = createSingleThreadStream((short) 1, (short) 2, (short) 3).map(s -> (short) (s + 10)).toList();
        assertHaveSameElements(Arrays.asList((short) 11, (short) 12, (short) 13), result);
    }

    @Test
    public void testMapToInt() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        List<Integer> result = stream.mapToInt(s -> s * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream((short) 1, (short) 2, (short) 3).mapToInt(s -> s * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);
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
        List<String> result = createSingleThreadStream((short) 1, (short) 2).mapToObj(s -> "v" + s).toList();
        assertHaveSameElements(Arrays.asList("v1", "v2"), result);
    }

    @Test
    public void testFlatMap() {
        long count = createShortStream((short) 1, (short) 2, (short) 3).parallel().flatMap(x -> createShortStream(x, x, x)).count();
        assertEquals(9, count);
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
    public void testFlatMap_SequentialFallback() {
        List<Short> result = createSingleThreadStream((short) 1, (short) 2).flatMap(s -> ShortStream.of(s, (short) (s + 10))).toList();
        assertHaveSameElements(Arrays.asList((short) 1, (short) 11, (short) 2, (short) 12), result);
    }

    @Test
    public void testFlatmap_SequentialFallback() {
        List<Short> result = createSingleThreadStream((short) 1, (short) 2).flatMapArray(s -> new short[] { s, (short) (s + 10) }).toList();
        assertHaveSameElements(Arrays.asList((short) 1, (short) 11, (short) 2, (short) 12), result);
    }

    @Test
    public void testFlatmapCollection() {
        List<Short> r = createShortStream(new short[] { 1, 2 }).flatmap(s -> Arrays.asList((Short) s, (short) (s * 10))).boxed().toList();
        assertHaveSameElements(Arrays.asList((short) 1, (short) 10, (short) 2, (short) 20), r);

        // empty
        assertEquals(0, createShortStream(new short[] {}).flatmap(s -> Arrays.asList((Short) s)).count());
        assertEquals(0, createShortStream(new short[] { 1 }).flatmap(s -> java.util.Collections.<Short> emptyList()).count());
        assertEquals(0, createShortStream(new short[] { 1 }).flatmap(s -> (java.util.Collection<Short>) null).count());

        // null elements -> (short) 0
        short[] withNulls = createShortStream(new short[] { 1 }).flatmap(s -> Arrays.asList((Short) null, (short) 9)).toArray();
        assertHaveSameElements(new short[] { 0, 9 }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        List<Short> r = createSingleThreadStream((short) 1, (short) 2).flatmap(s -> Arrays.asList((Short) s, (short) (s + 10))).boxed().toList();
        assertHaveSameElements(Arrays.asList((short) 1, (short) 11, (short) 2, (short) 12), r);

        short[] withNulls = createSingleThreadStream((short) 1).flatmap(s -> Arrays.asList((Short) null, s)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals((short) 0, withNulls[0]);
        assertEquals((short) 1, withNulls[1]);
    }

    @Test
    public void testFlatMapToInt() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        List<Integer> result = stream.flatMapToInt(s -> IntStream.of(s, s * 10)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(10));
        assertTrue(result.contains(2));
        assertTrue(result.contains(20));
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream((short) 1, (short) 2).flatMapToInt(s -> IntStream.of(s, s * 10)).toList();
        assertHaveSameElements(Arrays.asList(1, 10, 2, 20), result);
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
    public void testFlatmapToObj() {
        ShortStream stream = createShortStream(new short[] { 1, 2 });
        List<String> result = stream.flatmapToObj(s -> Arrays.asList("X" + s, "Y" + s)).toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("X1", "Y1", "X2", "Y2")));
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
    public void testFlatMapToObj_largeArray() {
        List<String> result = createShortStream(TEST_ARRAY).flatMapToObj(s -> Stream.of(new String[] { "v" + s })).toList();
        assertEquals(26, result.size());
        assertTrue(result.contains("v1"));
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createShortStream(TEST_ARRAY).flatmapToObj(s -> Arrays.asList("a" + s, "b" + s)).toList();
        assertEquals(52, result.size());
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream((short) 1, (short) 2).flatMapToObj(s -> Stream.of("A" + s, "B" + s)).toList();
        assertHaveSameElements(Arrays.asList("A1", "B1", "A2", "B2"), result);
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream((short) 1, (short) 2).flatmapToObj(s -> Arrays.asList("X" + s, "Y" + s)).toList();
        assertHaveSameElements(Arrays.asList("X1", "Y1", "X2", "Y2"), result);
    }

    @Test
    public void testOnEach_ParallelPath_Iterator() {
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
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream((short) 1, (short) 2, (short) 3).peek(s -> count.incrementAndGet()).count();
        assertEquals(3, count.get());
    }

    @Test
    public void testForEach_ParallelPath_Iterator() {
        AtomicInteger count = new AtomicInteger(0);
        createShortStream(TEST_ARRAY).forEach(s -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach() {
        List<Short> consumed = new ArrayList<>();
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        stream.forEach(s -> {
            synchronized (consumed) {
                consumed.add(s);
            }
        });
        assertEquals(3, consumed.size());
        assertHaveSameElements(Arrays.asList((short) 1, (short) 2, (short) 3), consumed);
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream((short) 1, (short) 2, (short) 3).forEach(s -> count.incrementAndGet());
        assertEquals(3, count.get());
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
    public void testToMap() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3, 1 });
        Map<String, Integer> result = stream.toMap(s -> "Key_" + s, s -> (int) s, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(2, (int) result.get("Key_1"));
        assertEquals(2, (int) result.get("Key_2"));
        assertEquals(3, (int) result.get("Key_3"));
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Integer> result = createSingleThreadStream((short) 1, (short) 2).toMap(s -> "k" + s, s -> (int) s, (v1, v2) -> v1, ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(1, (int) result.get("k1"));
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
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Short>> result = createSingleThreadStream((short) 1, (short) 2, (short) 3, (short) 4).groupTo(s -> s % 2 == 0, Collectors.toList(),
                ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get(true).size());
        assertEquals(2, result.get(false).size());
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        short sum = createShortStream(TEST_ARRAY).reduce((short) 0, (a, b) -> (short) (a + b));
        assertEquals((short) 351, sum);

        OptionalShort opt = createShortStream(TEST_ARRAY).reduce((a, b) -> (short) (a + b));
        assertTrue(opt.isPresent());
        assertEquals((short) 351, opt.get());
    }

    @Test
    public void testConstructor_withDefaultValues() {
        ShortStream stream = ShortStream
                .of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6, (short) 7, (short) 8, (short) 9, (short) 10, (short) 11, (short) 12,
                        (short) 13, (short) 14, (short) 15, (short) 16, (short) 17, (short) 18, (short) 19, (short) 20)
                .parallel();
        short sum = stream.reduce((short) 0, (a, b) -> (short) (a + b));
        assertEquals((short) 210, sum);
    }

    @Test
    public void testReduceWithIdentity() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3 });
        ShortBinaryOperator op = (s1, s2) -> (short) (s1 + s2);
        short result = stream.reduce((short) 0, op);
        assertEquals((short) 6, result);

        ShortStream emptyStream = createShortStream(new short[] {});
        short emptyResult = emptyStream.reduce((short) 0, op);
        assertEquals((short) 0, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        ShortStream stream = createShortStream(new short[] { 1, 2, 3, 4, 5 });
        OptionalShort result = stream.reduce((s1, s2) -> (short) (s1 + s2));
        assertTrue(result.isPresent());
        assertEquals((short) 15, result.get());

        ShortStream emptyStream = createShortStream(new short[] {});
        OptionalShort emptyResult = emptyStream.reduce((s1, s2) -> (short) (s1 + s2));
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        short result = createShortStream(new short[0]).reduce((short) 0, (a, b) -> (short) (a + b));
        assertEquals((short) 0, result);

        OptionalShort opt = createShortStream(new short[0]).reduce((a, b) -> (short) (a + b));
        assertFalse(opt.isPresent());
    }

    @Test
    public void testReduceWithIdentity_SequentialFallback() {
        short result = createSingleThreadStream((short) 1, (short) 2, (short) 3).reduce((short) 0, (s1, s2) -> (short) (s1 + s2));
        assertEquals((short) 6, result);
    }

    @Test
    public void testReduceWithoutIdentity_SequentialFallback() {
        OptionalShort result = createSingleThreadStream((short) 1, (short) 2, (short) 3).reduce((s1, s2) -> (short) (s1 + s2));
        assertTrue(result.isPresent());
        assertEquals((short) 6, result.get());

        OptionalShort empty = createSingleThreadStream(new short[0]).reduce((s1, s2) -> (short) (s1 + s2));
        assertFalse(empty.isPresent());
    }

    // Covers delayed-match ordering for iterator-backed terminal operations.
    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals((short) 72, createShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8, (short) 13).reduce((short) 0,
                (left, right) -> (short) (left + right)));

        OptionalShort reduced = createShortStream((short) 21, (short) 2, (short) 4).reduce((left, right) -> (short) (left + right));
        assertTrue(reduced.isPresent());
        assertEquals((short) 27, reduced.get());

        OptionalShort firstMatch = createShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8, (short) 13).findFirst(s -> {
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

        OptionalShort anyMatch = createShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8, (short) 13)
                .findAny(s -> s > 5 && (s & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        OptionalShort lastMatch = createShortStream((short) 21, (short) 2, (short) 4, (short) 7, (short) 6, (short) 11, (short) 8, (short) 13).findLast(s -> {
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
        assertHaveSameElements(List.of((short) 1, (short) 2, (short) 3), collectedList);
    }

    @Test
    public void testCollect_SequentialFallback() {
        List<Short> result = createSingleThreadStream((short) 1, (short) 2, (short) 3).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(Arrays.asList((short) 1, (short) 2, (short) 3), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createShortStream(TEST_ARRAY).anyMatch(s -> s == 26));
        assertFalse(createShortStream(TEST_ARRAY).anyMatch(s -> s == 100));
        assertFalse(createShortStream(new short[] {}).anyMatch(s -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((short) 1, (short) 2, (short) 3).anyMatch(s -> s == 3));
        assertFalse(createSingleThreadStream((short) 1, (short) 2, (short) 3).anyMatch(s -> s > 10));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createShortStream(TEST_ARRAY).allMatch(s -> s >= 1 && s <= 26));
        assertFalse(createShortStream(TEST_ARRAY).allMatch(s -> s < 26));
        assertTrue(createShortStream(new short[] {}).allMatch(s -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((short) 1, (short) 2, (short) 3).allMatch(s -> s > 0));
        assertFalse(createSingleThreadStream((short) 1, (short) 2, (short) 3).allMatch(s -> s > 1));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createShortStream(TEST_ARRAY).noneMatch(s -> s > 100));
        assertFalse(createShortStream(TEST_ARRAY).noneMatch(s -> s == 1));
        assertTrue(createShortStream(new short[] {}).noneMatch(s -> true));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((short) 1, (short) 2, (short) 3).noneMatch(s -> s > 10));
        assertFalse(createSingleThreadStream((short) 1, (short) 2, (short) 3).noneMatch(s -> s == 2));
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
    public void testFindFirst_SequentialFallback() {
        OptionalShort found = createSingleThreadStream((short) 1, (short) 2, (short) 3).findFirst(s -> s == 2);
        assertTrue(found.isPresent());
        assertEquals((short) 2, found.get());

        OptionalShort notFound = createSingleThreadStream((short) 1, (short) 2).findFirst(s -> s > 10);
        assertFalse(notFound.isPresent());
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
    public void testFindAny() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        OptionalShort result = stream.findAny(s -> s == 13);
        assertTrue(result.isPresent());
        assertEquals((short) 13, result.get());

        ShortStream stream2 = createShortStream(TEST_ARRAY);
        OptionalShort notFound = stream2.findAny(s -> s == 100);
        assertFalse(notFound.isPresent());

        OptionalShort empty = createShortStream(new short[] {}).findAny(s -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalShort found = createSingleThreadStream((short) 1, (short) 2, (short) 3).findAny(s -> s == 2);
        assertTrue(found.isPresent());

        OptionalShort notFound = createSingleThreadStream((short) 1, (short) 2).findAny(s -> s > 10);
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
    public void testFindLast_SequentialFallback() {
        OptionalShort found = createSingleThreadStream((short) 1, (short) 2, (short) 1, (short) 3).findLast(s -> s == 1);
        assertTrue(found.isPresent());
        assertEquals((short) 1, found.get());

        OptionalShort notFound = createSingleThreadStream((short) 1, (short) 2).findLast(s -> s > 10);
        assertFalse(notFound.isPresent());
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
    public void testZipWithTwoStreams() {
        ShortStream s1 = createShortStream(largeArray).parallel();
        ShortStream s2 = createShortStream(largeArray).parallel();
        long count = s1.zipWith(s2, (a, b) -> (short) (a + b)).count();
        assertEquals(largeArray.length, count);

        long sum = createShortStream(largeArray).parallel().zipWith(createShortStream(largeArray), (a, b) -> (short) (a + b)).sum();
        assertEquals(N.sum(largeArray) * 2, sum);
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
    public void testZipWithDefaultValues_SequentialFallback_UnevenLengths() {
        List<Short> result = ShortStream.of((short) 1, (short) 2, (short) 3)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(ShortStream.of((short) 10), (short) 0, (short) -1, (a, b) -> (short) (a + b))
                .toList();

        assertEquals(Arrays.asList((short) 11, (short) 1, (short) 2), result);
    }

    @Test
    public void testIsParallel() {
        ShortStream stream = createShortStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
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
    public void testMaxThreadNum_SequentialFallback() {
        assertEquals(testMaxThreadNum, ((ParallelIteratorShortStream) createShortStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy_SequentialFallback() {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorShortStream) createShortStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor_SequentialFallback() {
        assertTrue(((ParallelIteratorShortStream) createShortStream(TEST_ARRAY)).asyncExecutor() != null);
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
        final ShortStream source = ShortStream.of(com.landawn.abacus.util.ShortIterator.of(new short[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceWithIdentityWorkerPartialsCoverInterleavedElements() {
        final CountDownLatch secondTaken = new CountDownLatch(1);
        final CountDownLatch thirdTaken = new CountDownLatch(1);

        final short result = ShortStream.of(com.landawn.abacus.util.ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4))
                .parallel(2)
                .reduce((short) 0, (a, b) -> {
                    try {
                        if (b == 1) {
                            assertTrue(secondTaken.await(5, TimeUnit.SECONDS));
                        } else if (b == 2) {
                            secondTaken.countDown();
                            assertTrue(thirdTaken.await(5, TimeUnit.SECONDS));
                        } else if (b == 3) {
                            thirdTaken.countDown();
                        }
                    } catch (final InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(ex);
                    }

                    return (short) (a * 10 + b);
                });

        // Sequentially this non-commutative accumulator yields 1234. In parallel one worker folds 1, 3, 4 (134)
        // while its sibling holds 2, and the two partials are combined in either order.
        assertTrue(result == 1342 || result == 154, String.valueOf(result));
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorShortStream g103Parallel(final short... values) {
        return new ParallelIteratorShortStream(com.landawn.abacus.util.ShortIterator.of(values), false, 4, null, null, false, null);
    }

    private static short[] g103Values(final int size) {
        final short[] values = new short[size];

        for (int i = 0; i < size; i++) {
            values[i] = (short) i;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final short[] values = g103Values(3000);
        final short threshold = values[1000];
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
        final short[] values = g103Values(3000);
        final short threshold = values[1000];
        final short upper = values[10];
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
        final short[] values = g103Values(3000);
        final short failAt = values[1500];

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
                    final short[] actual = new ParallelIteratorShortStream(com.landawn.abacus.util.ShortIterator.of(source, from, to), false, threads, strategy,
                            null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final short[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorShortStream(com.landawn.abacus.util.ShortIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new short[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { (short) 7, (short) 7, (short) 7, (short) 7 },
                new ParallelIteratorShortStream(com.landawn.abacus.util.ShortIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new short[] { (short) 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorShortStream(com.landawn.abacus.util.ShortIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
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

    private static ShortStream seq1(final short... a) {
        return new ParallelIteratorShortStream(ShortIterator.of(a), false, 1, null, null, false, null);
    }

    private static ShortStream par(final short... a) {
        return new ParallelIteratorShortStream(ShortIterator.of(a), false, 4, null, null, false, null);
    }

    @Test
    public void testSequentialZipWithFallbacks() {
        assertArrayEquals(new short[] { 11, 22 },
                seq1((short) 1, (short) 2).zipWith(ShortStream.of((short) 10, (short) 20), (a, b) -> (short) (a + b)).toArray());
        assertArrayEquals(new short[] { 111, 222 },
                seq1((short) 1, (short) 2)
                        .zipWith(ShortStream.of((short) 10, (short) 20), ShortStream.of((short) 100, (short) 200), (a, b, c) -> (short) (a + b + c))
                        .toArray());
        assertArrayEquals(new short[] { 11, 101 },
                seq1((short) 1, (short) 2).zipWith(ShortStream.of((short) 10), (short) 0, (short) 99, (a, b) -> (short) (a + b)).toArray());
        assertArrayEquals(new short[] { 111, 2002 }, seq1((short) 1, (short) 2)
                .zipWith(ShortStream.of((short) 10), ShortStream.of((short) 100), (short) 0, (short) 1000, (short) 1000, (a, b, c) -> (short) (a + b + c))
                .toArray());
    }

    @Test
    public void testParallelTakeWhileExhaustsSource() {
        final short[] r = par((short) 1, (short) 2, (short) 3).takeWhile(x -> x > 0).sorted().toArray();
        assertArrayEquals(new short[] { 1, 2, 3 }, r);
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final short[] source = new short[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = (short) (i + 1);
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final ShortStream stream = new ParallelIteratorShortStream(ShortIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final short[] arr = new short[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final ShortIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextShort();
            stream.close();

            while (iter.hasNext()) {
                iter.nextShort();
            }

            assertTrue(closed.get());
        }
    }

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.ShortFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 3) {
                throw new IOException("key io failure");
            }
            return "k" + v;
        };
        final IOException keyEx = assertThrows(IOException.class,
                () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnKeyEx.set(true))
                        .toMap(failingKeyMapper, v -> (int) v, Integer::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.ShortFunction<Integer, IOException> failingValueMapper = v -> {
            if (v == 2) {
                throw new IOException("value io failure");
            }
            return (int) v;
        };
        final IOException valueEx = assertThrows(IOException.class,
                () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnValueEx.set(true))
                        .toMap(v -> "k" + v, failingValueMapper, Integer::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + v, v -> (int) v, Integer::sum, () -> (HashMap<String, Integer>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPathsAndNullableContainer() {
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Short, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Short> accumulator() {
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
                () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnAccessor.set(true))
                        .groupTo(v -> "k" + v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + v, Collectors.toList(), () -> (HashMap<String, List<Short>>) null));
        assertTrue(closedOnNullMap.get());

        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Short>> nullKeyGroups = createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 2 ? null : "k" + v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList((short) 2), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.ShortFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 3) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + v;
        };
        final IOException checkedEx = assertThrows(IOException.class,
                () -> createShortStream((short) 1, (short) 2, (short) 3, (short) 4).onClose(() -> closedOnCheckedEx.set(true))
                        .groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());

        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accumulatedCount = new AtomicInteger();
        final Collector<Short, Object, String> nullableContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (acc, val) -> accumulatedCount.incrementAndGet(), (left, right) -> null, acc -> "count=" + accumulatedCount.get());

        final short[] many = new short[40];
        for (int i = 0; i < many.length; i++) {
            many[i] = (short) (i + 1);
        }
        final Map<String, String> grouped = createShortStream(many).groupTo(v -> "all", nullableContainerCollector, HashMap::new);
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

        final ShortStream a = new ParallelIteratorShortStream(ShortIterator.of((short) 1, (short) 2), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final ShortStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(ShortStream.of((short) 10, (short) 20),
                    (x, y) -> blockOnSecondShort(x, (short) (x + y), workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(ShortStream.of((short) 10, (short) 20), ShortStream.of((short) 100, (short) 200),
                    (x, y, z) -> blockOnSecondShort(x, (short) (x + y + z), workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(ShortStream.of((short) 10), (short) 0, (short) 99,
                    (x, y) -> blockOnSecondShort(x, (short) (x + y), workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(ShortStream.of((short) 10), ShortStream.of((short) 100), (short) 0, (short) 99, (short) 999,
                    (x, y, z) -> blockOnSecondShort(x, (short) (x + y + z), workerBlocked, release, workerInterrupted));
        }

        try {
            final ShortIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextShort();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static short blockOnSecondShort(final short x, final short result, final CountDownLatch workerBlocked, final CountDownLatch release,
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

    // mode 0: mapped.iteratorEx() throws; mode 1: the mapped iterator's hasNext() throws; mode 2: its nextXxx() throws.
    // In every case the worker must close the mapped stream at once instead of leaving it to the outer close().
    @Test
    public void testFlatMapAndFlatMapToIntObjCloseMappedStreamOnFailure() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("short flatMap boom mode=" + mode);
                final ShortStream outer = new ParallelIteratorShortStream(ShortIterator.of((short) 1, (short) 2), false, 2, SplitStrategy.ITERATOR, null, false,
                        null).flatMap(v -> {
                            if (v != 1) {
                                return ShortStream.empty();
                            }

                            final ShortStream child;
                            if (mode == 0) {
                                child = new IteratorShortStream(ShortIterator.of((short) 10)) {
                                    @Override
                                    ShortIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = ShortStream.of(new ShortIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public short nextShort() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final ShortIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextShort();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("short flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorShortStream(ShortIterator.of((short) 1, (short) 2), false, 2, SplitStrategy.ITERATOR, null, false,
                        null).flatMapToInt(v -> {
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

                assertMappedStreamClosedOnFailure("flatMapToInt mode=" + mode, primary, innerClosed, () -> {
                    final IntIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextInt();
                    }
                }, outer::close);
            }

            if (mode != 0) {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("short flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorShortStream(ShortIterator.of((short) 1, (short) 2), false, 2, SplitStrategy.ITERATOR, null,
                        false, null).flatMapToObj(v -> {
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
        final ShortIterator source = new ShortIterator() {
            private short cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 1000;
            }

            @Override
            public short nextShort() {
                pulled.incrementAndGet();
                return ++cursor;
            }
        };

        final CountDownLatch mappersBlocked = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch lateClosed = new CountDownLatch(2);
        final AtomicInteger lateOpened = new AtomicInteger();

        final ShortStream outer = new ParallelIteratorShortStream(source, false, 2, SplitStrategy.ITERATOR, null, false, null).flatMap(v -> {
            if (v == 1) {
                return ShortStream.of((short) 100);
            }

            mappersBlocked.countDown();

            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            lateOpened.incrementAndGet();
            return ShortStream.of(v).onClose(lateClosed::countDown);
        });

        try {
            final ShortIterator iter = outer.iterator();
            assertTrue(iter.hasNext());
            assertEquals((short) 100, iter.nextShort());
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
        final ShortStream par = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4))
                .parallel(2)
                .onClose(() -> parallelHandler.set(true));
        final ShortStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final ShortStream par2 = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).parallel(2);
        final ShortStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final AtomicBoolean closed = new AtomicBoolean();
        final java.util.List<String> res = ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4))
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
        assertThrows(IllegalStateException.class,
                () -> ShortStream.generate(() -> (short) seq.incrementAndGet()).limit(1_000_000).parallel(3).flatMapArrayToObj(v -> {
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
