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
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorByteStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final byte[] TEST_ARRAY = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 1, 2, 3 };

    private ByteStream createStream(byte... elements) {
        return ByteStream.of(elements)
                .map(e -> (byte) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final ByteStream testStream = createStream((byte) 1, (byte) 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce((byte) 0, (left, right) -> {
            if (right == 2) {
                slowWorkerStarted.countDown();
                sleepForWorkerOverlap();
                slowWorkerFinished.set(true);
                return (byte) (left + right);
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
    }

    // ---- Sequential-fallback path: 1-thread iterator stream => canBeSequential(maxThreadNum) == true ----

    private ByteStream createSingleThreadStream(byte... elements) {
        return ByteStream.of(elements)
                .map(e -> (byte) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
    }

    @Test
    public void testFilter() {
        ByteStream stream = createStream(TEST_ARRAY);
        byte[] result = stream.filter(b -> b > 5).toArray();
        for (byte b : result) {
            assertTrue(b > 5);
        }

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3, 4, 5 });
        byte[] result2 = stream2.filter(b -> b % 2 == 0).toArray();
        assertHaveSameElements(new byte[] { 2, 4 }, result2);

        ByteStream stream3 = createStream(new byte[] {});
        byte[] result3 = stream3.filter(b -> true).toArray();
        assertEquals(0, result3.length);
    }

    @Test
    public void testFilter_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).filter(b -> b % 2 == 0).toArray();
        assertHaveSameElements(new byte[] { 2, 4 }, result);
    }

    @Test
    public void testTakeWhile() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte[] result1 = stream1.takeWhile(b -> b < 4).toArray();
        assertHaveSameElements(new byte[] { 1, 2, 3 }, result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte[] result2 = stream2.takeWhile(b -> b < 4).toArray();
        assertHaveSameElements(new byte[] { 1, 2, 3 }, result2);

        ByteStream stream3 = createStream(TEST_ARRAY);
        byte[] result3 = stream3.takeWhile(b -> true).toArray();
        assertHaveSameElements(N.toList(TEST_ARRAY), N.toList(result3));

        ByteStream stream4 = createStream(TEST_ARRAY);
        byte[] result4 = stream4.takeWhile(b -> false).toArray();
        assertArrayEquals(new byte[] {}, result4);
        stream4.close();
    }

    @Test
    public void testTakeWhile_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).takeWhile(b -> b < 3).toArray();
        assertHaveSameElements(new byte[] { 1, 2 }, result);
    }

    @Test
    public void testDropWhile() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte[] result1 = stream1.dropWhile(b -> b < 4).toArray();
        assertHaveSameElements(new byte[] { 4, 5, 6 }, result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3 });
        byte[] result2 = stream2.dropWhile(b -> true).toArray();
        assertEquals(0, result2.length);

        ByteStream stream3 = createStream(new byte[] { 1, 2, 3 });
        byte[] result3 = stream3.dropWhile(b -> false).toArray();
        assertHaveSameElements(new byte[] { 1, 2, 3 }, result3);
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).dropWhile(b -> b < 3).toArray();
        assertHaveSameElements(new byte[] { 3, 4 }, result);
    }

    @Test
    public void testMap() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        byte[] result1 = stream1.map(b -> (byte) (b * 2)).toArray();
        assertHaveSameElements(new byte[] { 2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 2, 4, 6 }, result1);

        ByteStream stream2 = createStream(TEST_ARRAY);
        byte[] result2 = stream2.map(b -> (byte) (b + 1)).toArray();
        assertHaveSameElements(new byte[] { 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 2, 3, 4 }, result2);

        ByteStream stream3 = createStream(new byte[] {});
        byte[] result3 = stream3.map(b -> (byte) (b + 1)).toArray();
        assertHaveSameElements(new byte[] {}, result3);
    }

    @Test
    public void testMap_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).map(b -> (byte) (b * 2)).toArray();
        assertHaveSameElements(new byte[] { 2, 4, 6 }, result);
    }

    @Test
    public void testMapToInt() {
        ByteStream stream = createStream(new byte[] { 1, 2, 3 });
        List<Integer> result = stream.mapToInt(b -> b * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);

        ByteStream stream2 = createStream(new byte[] {});
        List<Integer> result2 = stream2.mapToInt(b -> b * 10).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).mapToInt(b -> b * 10).toList();
        assertHaveSameElements(Arrays.asList(10, 20, 30), result);
    }

    @Test
    public void testMapToObj() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        List<String> result1 = stream1.mapToObj(b -> "Byte_" + b).toList();
        assertHaveSameElements(Arrays.asList("Byte_1", "Byte_2", "Byte_3", "Byte_4", "Byte_5", "Byte_6", "Byte_7", "Byte_8", "Byte_9", "Byte_10", "Byte_1",
                "Byte_2", "Byte_3"), result1);

        ByteStream stream2 = createStream(TEST_ARRAY);
        List<Integer> result2 = stream2.mapToObj(b -> (int) b).toList();
        assertHaveSameElements(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 1, 2, 3), result2);
    }

    @Test
    public void testMapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream((byte) 1, (byte) 2).mapToObj(b -> "v" + b).toList();
        assertHaveSameElements(Arrays.asList("v1", "v2"), result);
    }

    @Test
    public void testFlatMap() {
        ByteStream stream = createStream(new byte[] { 1, 2, 3 });
        byte[] result = stream.flatMap(b -> ByteStream.of(b, (byte) (b + 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12, 3, 13 }, result);
    }

    @Test
    public void testFlatmapByteArray() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3 });
        byte[] result1 = stream1.flatMapArray(b -> new byte[] { b, (byte) (b + 10) }).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12, 3, 13 }, result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3 });
        byte[] result2 = stream2.flatMapArray(b -> new byte[] { b, (byte) (b * 2) }).toArray();
        assertHaveSameElements(new byte[] { 1, 2, 2, 4, 3, 6 }, result2);
    }

    @Test
    public void testFlatMap_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2).flatMap(b -> ByteStream.of(b, (byte) (b + 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12 }, result);
    }

    @Test
    public void testFlatmap_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2).flatMapArray(b -> new byte[] { b, (byte) (b + 10) }).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12 }, result);
    }

    @Test
    public void testFlatmapCollection() {
        // parallel path
        byte[] r = createStream(new byte[] { 1, 2, 3 }).flatmap(b -> Arrays.asList((Byte) b, (byte) (b + 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12, 3, 13 }, r);

        // empty stream
        assertEquals(0, createStream(new byte[] {}).flatmap(b -> Arrays.asList((Byte) b)).count());

        // empty collection from mapper
        assertEquals(0, createStream(new byte[] { 1, 2, 3 }).flatmap(b -> java.util.Collections.<Byte> emptyList()).count());

        // null collection from mapper
        assertEquals(0, createStream(new byte[] { 1, 2 }).flatmap(b -> (java.util.Collection<Byte>) null).count());

        // null elements -> (byte) 0
        byte[] withNulls = createStream(new byte[] { 1, 2 }).flatmap(b -> Arrays.asList((Byte) null, b)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new byte[] { 0, 0, 1, 2 }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        byte[] result = createSingleThreadStream((byte) 1, (byte) 2).flatmap(b -> Arrays.asList((Byte) b, (byte) (b + 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12 }, result);

        // null elements -> (byte) 0
        byte[] withNulls = createSingleThreadStream((byte) 1).flatmap(b -> Arrays.asList((Byte) null, b)).toArray();
        assertHaveSameElements(new byte[] { 0, 1 }, withNulls);
    }

    @Test
    public void testFlatMapToInt() {
        ByteStream stream = createStream(new byte[] { 1, 2, 3 });
        List<Integer> result = stream.flatMapToInt(b -> IntStream.of(b, b * 10)).toList();
        assertHaveSameElements(Arrays.asList(1, 10, 2, 20, 3, 30), result);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream((byte) 1, (byte) 2).flatMapToInt(b -> IntStream.of(b, b * 10)).toList();
        assertHaveSameElements(Arrays.asList(1, 10, 2, 20), result);
    }

    @Test
    public void testFlatMapToObj_largeArray() {
        List<String> result = createStream(TEST_ARRAY).flatMapToObj(b -> Stream.of(new String[] { "v" + b })).toList();
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createStream(TEST_ARRAY).flatmapToObj(b -> Arrays.asList("a" + b, "b" + b)).toList();
        assertEquals(TEST_ARRAY.length * 2, result.size());
    }

    @Test
    public void testFlatMapToObj() {
        ByteStream stream1 = createStream(new byte[] { 1, 2 });
        List<String> result1 = stream1.flatMapToObj(b -> Stream.of("A" + b, "B" + b)).toList();
        assertHaveSameElements(Arrays.asList("A1", "B1", "A2", "B2"), result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2 });
        List<Integer> result2 = stream2.flatMapToObj(b -> Stream.of((int) b, b * 10)).toList();
        assertHaveSameElements(Arrays.asList(1, 10, 2, 20), result2);
    }

    @Test
    public void testFlatmapToObj() {
        ByteStream stream = createStream(new byte[] { 1, 2 });
        List<String> result = stream.flatmapToObj(b -> Arrays.asList("X" + b, "Y" + b)).toList();
        assertHaveSameElements(Arrays.asList("X1", "Y1", "X2", "Y2"), result);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream((byte) 1, (byte) 2).flatMapToObj(b -> Stream.of("A" + b, "B" + b)).toList();
        assertHaveSameElements(Arrays.asList("A1", "B1", "A2", "B2"), result);
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream((byte) 1, (byte) 2).flatmapToObj(b -> Arrays.asList("X" + b, "Y" + b)).toList();
        assertHaveSameElements(Arrays.asList("X1", "Y1", "X2", "Y2"), result);
    }

    @Test
    public void testOnEach() {
        List<Byte> consumedElements = new CopyOnWriteArrayList<>();

        ByteStream stream1 = createStream(TEST_ARRAY);
        stream1.peek(consumedElements::add).count();
        assertEquals(TEST_ARRAY.length, consumedElements.size());
        assertTrue(consumedElements.containsAll(N.toList(TEST_ARRAY)));

        consumedElements.clear();

        ByteStream stream2 = createStream(TEST_ARRAY);
        stream2.peek(consumedElements::add).count();
        assertEquals(TEST_ARRAY.length, consumedElements.size());
        assertTrue(consumedElements.containsAll(N.toList(TEST_ARRAY)));
    }

    @Test
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).peek(b -> count.incrementAndGet()).count();
        assertEquals(3, count.get());
    }

    @Test
    public void testOnEach_SequentialFallback_parallel() {
        // Verify onEach with 1 thread uses sequential path (covers onEach sequential branch)
        List<Byte> peeked = new java.util.concurrent.CopyOnWriteArrayList<>();
        createSingleThreadStream(TEST_ARRAY).peek(peeked::add).forEach(b -> {
        });
        assertEquals(TEST_ARRAY.length, peeked.size());
    }

    @Test
    public void testForEach() {
        List<Byte> consumed = new CopyOnWriteArrayList<>();
        ByteStream stream = createStream(TEST_ARRAY);
        stream.forEach(consumed::add);
        assertEquals(TEST_ARRAY.length, consumed.size());
        assertTrue(consumed.containsAll(N.toList(TEST_ARRAY)));
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).forEach(b -> count.incrementAndGet());
        assertEquals(3, count.get());
    }

    @Test
    public void testToMap() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3, 1, 4 });
        Map<String, Integer> map1 = stream1.toMap(b -> "Key_" + b, b -> (int) b, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        Map<String, Integer> expectedMap1 = new ConcurrentHashMap<>();
        expectedMap1.put("Key_1", 1 + 1);
        expectedMap1.put("Key_2", 2);
        expectedMap1.put("Key_3", 3);
        expectedMap1.put("Key_4", 4);
        assertEquals(expectedMap1, map1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3, 1, 4 });
        Map<String, Integer> map2 = stream2.toMap(b -> "Key_" + b, b -> (int) b, (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(expectedMap1, map2);
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Integer> result = createSingleThreadStream((byte) 1, (byte) 2).toMap(b -> "k" + b, b -> (int) b, (v1, v2) -> v1, ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(1, (int) result.get("k1"));
    }

    @Test
    public void testGroupTo() {
        ByteStream stream = createStream(new byte[] { 1, 2, 1, 3, 2 });
        Map<String, List<Byte>> result = stream.groupTo(b -> String.valueOf(b), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(2, result.get("1").size());
        assertEquals(2, result.get("2").size());
        assertEquals(1, result.get("3").size());
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Byte>> result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).groupTo(b -> b % 2 == 0,
                java.util.stream.Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get(true).size());
        assertEquals(2, result.get(false).size());
    }

    @Test
    public void testReduceWithIdentity() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        byte result1 = stream1.reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals(N.sum(TEST_ARRAY), result1);

        ByteStream stream2 = createStream(TEST_ARRAY);
        byte result2 = stream2.reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals(N.sum(TEST_ARRAY), result2);
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        // sum of 1..10,1..3 = 55+6 = 61 as byte (fits in byte range)
        byte sum = createStream(TEST_ARRAY).reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals((byte) 61, sum);

        OptionalByte opt = createStream(TEST_ARRAY).reduce((a, b) -> (byte) (a + b));
        assertTrue(opt.isPresent());
        assertEquals((byte) 61, opt.get());
    }

    @Test
    public void testReduceWithoutIdentity() {
        ByteStream stream = createStream(new byte[] { 1, 2, 3, 4, 5 });
        OptionalByte result = stream.reduce((a, b) -> (byte) (a + b));
        assertTrue(result.isPresent());
        assertEquals(15, result.get());

        ByteStream emptyStream = createStream(new byte[] {});
        OptionalByte emptyResult = emptyStream.reduce((a, b) -> (byte) (a + b));
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        byte result = createStream(new byte[0]).reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals((byte) 0, result);

        OptionalByte opt = createStream(new byte[0]).reduce((a, b) -> (byte) (a + b));
        assertFalse(opt.isPresent());
    }

    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() throws Exception {
        ByteStream reduceWithIdentityStream = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte reducedWithIdentity = reduceWithIdentityStream.reduce((byte) 0, (left, right) -> (byte) (left + right));
        assertEquals(21, reducedWithIdentity);

        ByteStream reduceStream = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        OptionalByte reduced = reduceStream.reduce((left, right) -> (byte) (left + right));
        assertTrue(reduced.isPresent());
        assertEquals(21, reduced.get());

        ByteStream findFirstStream = createStream(new byte[] { 2, 4, 6, 8 });
        OptionalByte firstMatch = findFirstStream.findFirst(b -> {
            Thread.sleep(b == 2 ? 40L : 5L);
            return b == 2 || b % 4 == 0;
        });
        assertTrue(firstMatch.isPresent());
        assertEquals(2, firstMatch.get());

        ByteStream findAnyStream = createStream(new byte[] { 1, 3, 5, 7, 8 });
        OptionalByte anyMatch = findAnyStream.findAny(b -> b % 2 == 0);
        assertTrue(anyMatch.isPresent());
        assertEquals(8, anyMatch.get());

        ByteStream findLastStream = createStream(new byte[] { 2, 4, 6, 8 });
        OptionalByte lastMatch = findLastStream.findLast(b -> {
            Thread.sleep(b == 8 ? 40L : 5L);
            return b == 2 || b % 4 == 0;
        });
        assertTrue(lastMatch.isPresent());
        assertEquals(8, lastMatch.get());
    }

    @Test
    public void testConstructor_withDefaultValues() {
        ByteStream stream = ByteStream
                .of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9, (byte) 10, (byte) 11, (byte) 12, (byte) 13,
                        (byte) 14, (byte) 15, (byte) 16, (byte) 17, (byte) 18, (byte) 19, (byte) 20)
                .parallel();
        byte sum = stream.reduce((byte) 0, (a, b) -> (byte) (a + b));
        assertEquals((byte) -46, sum);
    }

    @Test
    public void testCollect() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        List<Byte> collected1 = stream1.collect(CopyOnWriteArrayList::new, CopyOnWriteArrayList::add, CopyOnWriteArrayList::addAll);
        assertEquals(TEST_ARRAY.length, collected1.size());
        assertTrue(collected1.containsAll(N.toList(TEST_ARRAY)));

        ByteStream stream2 = createStream(TEST_ARRAY);
        List<Byte> collected2 = stream2.collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, collected2.size());
        assertTrue(collected2.containsAll(N.toList(TEST_ARRAY)));
    }

    @Test
    public void testCollect_SequentialFallback() {
        List<Byte> result = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(N.toList(new byte[] { 1, 2, 3 }), result);
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).anyMatch(b -> b == 3));
        assertFalse(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).anyMatch(b -> b > 10));
    }

    @Test
    public void testAnyMatch() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        assertTrue(stream1.anyMatch(b -> b == 5));

        ByteStream stream2 = createStream(TEST_ARRAY);
        assertFalse(stream2.anyMatch(b -> b == 50));

        ByteStream stream3 = createStream(new byte[] {});
        assertFalse(stream3.anyMatch(b -> true));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b > 0));
        assertFalse(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b > 1));
    }

    @Test
    public void testAllMatch() throws Exception {
        ByteStream stream1 = createStream(new byte[] { 2, 4, 6 });
        assertTrue(stream1.allMatch(b -> b % 2 == 0));

        ByteStream stream2 = createStream(TEST_ARRAY);
        assertFalse(stream2.allMatch(b -> b < 5));

        ByteStream stream3 = createStream(new byte[] { 1, 3, 5 });
        assertTrue(stream3.allMatch(b -> b % 2 != 0));

        ByteStream stream4 = createStream(TEST_ARRAY);
        assertFalse(stream4.allMatch(b -> b < 5));
        stream4.close();

        ByteStream stream5 = createStream(new byte[] {});
        assertTrue(stream5.allMatch(b -> true));
        stream5.close();
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b > 10));
        assertFalse(createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b == 2));
    }

    @Test
    public void testNoneMatch() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        assertTrue(stream1.noneMatch(b -> b > 100));

        ByteStream stream2 = createStream(TEST_ARRAY);
        assertFalse(stream2.noneMatch(b -> b == 5));

        ByteStream stream3 = createStream(new byte[] {});
        assertTrue(stream3.noneMatch(b -> true));
    }

    @Test
    public void testFindFirst_SequentialFallback() {
        OptionalByte found = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).findFirst(b -> b == 2);
        assertTrue(found.isPresent());
        assertEquals(2, found.get());

        OptionalByte notFound = createSingleThreadStream((byte) 1, (byte) 2).findFirst(b -> b > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindFirst() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        OptionalByte result1 = stream1.findFirst(b -> b == 5);
        assertTrue(result1.isPresent());
        assertEquals(5, result1.get());

        ByteStream stream2 = createStream(TEST_ARRAY);
        OptionalByte result2 = stream2.findFirst(b -> b == 50);
        assertFalse(result2.isPresent());

        ByteStream stream3 = createStream(TEST_ARRAY);
        OptionalByte result3 = stream3.findFirst(b -> b % 2 == 0);
        assertTrue(result3.isPresent());
        assertEquals(2, result3.get());

        ByteStream stream4 = createStream(new byte[] {});
        OptionalByte result4 = stream4.findFirst(b -> true);
        assertFalse(result4.isPresent());
        stream4.close();
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalByte found = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3).findAny(b -> b == 2);
        assertTrue(found.isPresent());
        assertEquals(2, found.get());

        OptionalByte notFound = createSingleThreadStream((byte) 1, (byte) 2).findAny(b -> b > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindAny() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        OptionalByte result1 = stream1.findAny(b -> b == 5);
        assertTrue(result1.isPresent());
        assertEquals(5, result1.get());

        ByteStream stream2 = createStream(TEST_ARRAY);
        OptionalByte result2 = stream2.findAny(b -> b == 50);
        assertFalse(result2.isPresent());

        ByteStream stream3 = createStream(new byte[] {});
        OptionalByte result3 = stream3.findAny(b -> true);
        assertFalse(result3.isPresent());
    }

    @Test
    public void testFindLast_SequentialFallback() {
        OptionalByte found = createSingleThreadStream((byte) 1, (byte) 2, (byte) 3, (byte) 1).findLast(b -> b == 1);
        assertTrue(found.isPresent());
        assertEquals(1, found.get());

        OptionalByte notFound = createSingleThreadStream((byte) 1, (byte) 2).findLast(b -> b > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindLast() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        OptionalByte result1 = stream1.findLast(b -> b == 1);
        assertTrue(result1.isPresent());
        assertEquals(1, result1.get());

        ByteStream stream2 = createStream(TEST_ARRAY);
        OptionalByte result2 = stream2.findLast(b -> b == 50);
        assertFalse(result2.isPresent());

        ByteStream stream3 = createStream(TEST_ARRAY);
        OptionalByte result3 = stream3.findLast(b -> b % 2 == 0);
        assertTrue(result3.isPresent());
        assertEquals(2, result3.get());

        ByteStream stream4 = createStream(new byte[] {});
        OptionalByte result4 = stream4.findLast(b -> true);
        assertFalse(result4.isPresent());
        stream4.close();
    }

    @Test
    public void testZipWithTwoStreams() {
        ByteStream streamA = createStream(new byte[] { 1, 2, 3 });
        ByteStream streamB = ByteStream.of((byte) 10, (byte) 20, (byte) 30);
        byte[] result = streamA.zipWith(streamB, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] { 11, 22, 33 }, result);
    }

    @Test
    public void testZipWithThreeStreams() {
        byte[] dataA = { 1, 2, 3 };
        byte[] dataB = { 10, 20, 30, 40 };
        byte[] dataC = { 50, 60 };

        ByteStream stream1A = createStream(dataA);
        ByteStream stream1B = createStream(dataB);
        ByteStream stream1C = createStream(dataC);
        byte[] result1 = stream1A.zipWith(stream1B, stream1C, (a, b, c) -> (byte) (a + b + c)).toArray();
        assertHaveSameElements(new byte[] { (byte) (1 + 10 + 50), (byte) (2 + 20 + 60) }, result1);
        stream1A.close();
        stream1B.close();
        stream1C.close();

        ByteStream stream2A = createStream(dataA);
        ByteStream stream2B = createStream(dataB);
        ByteStream stream2C = createStream(dataC);
        byte[] result2 = stream2A.zipWith(stream2B, stream2C, (a, b, c) -> (byte) (a + b + c)).toArray();
        assertHaveSameElements(new byte[] { (byte) (1 + 10 + 50), (byte) (2 + 20 + 60) }, result2);
        stream2A.close();
        stream2B.close();
        stream2C.close();
    }

    @Test
    public void testZipWithTwoStreamsWithDefaultValues() {
        ByteStream streamA = createStream(new byte[] { 1, 2, 3 });
        ByteStream streamB = ByteStream.of((byte) 10);
        byte defaultA = (byte) -1;
        byte defaultB = (byte) -2;
        byte[] result = streamA.zipWith(streamB, defaultA, defaultB, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] { 11, (byte) (2 + (-2)), (byte) (3 + (-2)) }, result);
    }

    @Test
    public void testZipWithThreeStreamsWithDefaultValues() {
        byte[] dataA = { 1 };
        byte[] dataB = { 10, 20 };
        byte[] dataC = { 50, 60, 50 };
        byte defaultA = (byte) -1;
        byte defaultB = (byte) -2;
        byte defaultC = (byte) -3;

        ByteStream stream1A = createStream(dataA);
        ByteStream stream1B = createStream(dataB);
        ByteStream stream1C = createStream(dataC);
        byte[] result1 = stream1A.zipWith(stream1B, stream1C, defaultA, defaultB, defaultC, (a, b, c) -> (byte) (a + b + c)).toArray();
        assertHaveSameElements(N.toList(new byte[] { (byte) (1 + 10 + 50), (byte) (defaultA + 20 + 60), (byte) (defaultA + defaultB + 50) }),
                N.toList(result1));
        stream1A.close();
        stream1B.close();
        stream1C.close();

        ByteStream stream2A = createStream(dataA);
        ByteStream stream2B = createStream(dataB);
        ByteStream stream2C = createStream(dataC);
        byte[] result2 = stream2A.zipWith(stream2B, stream2C, defaultA, defaultB, defaultC, (a, b, c) -> (byte) (a + b + c)).toArray();
        assertHaveSameElements(N.toList(new byte[] { (byte) (1 + 10 + 50), (byte) (defaultA + 20 + 60), (byte) (defaultA + defaultB + 50) }),
                N.toList(result2));
        stream2A.close();
        stream2B.close();
        stream2C.close();
    }

    @Test
    public void testZipWithDefaultValues_SequentialFallback() {
        byte[] result = ByteStream.of((byte) 1, (byte) 2, (byte) 3)
                .map(e -> (byte) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(ByteStream.of((byte) 10), (byte) 0, (byte) -1, (a, b) -> (byte) (a + b))
                .toArray();

        assertArrayEquals(new byte[] { 11, 1, 2 }, result);
    }

    @Test
    public void testIsParallel() {
        ByteStream stream = createStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
    }

    @Test
    public void testSequential() {
        ByteStream parallelStream = createStream(TEST_ARRAY);
        ByteStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        byte[] result = sequentialStream.toArray();
        assertArrayEquals(TEST_ARRAY, result);
        parallelStream.close();
    }

    @Test
    public void testMaxThreadNum() {
        assertEquals(testMaxThreadNum, ((ParallelIteratorByteStream) createStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorByteStream) createStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() {
        assertTrue(((ParallelIteratorByteStream) createStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final ByteStream source = ByteStream.of(com.landawn.abacus.util.ByteIterator.of(new byte[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    // ---- perf review 2026-09-26 G102 begin ----
    // G102-01: findFirst/findLast track the candidate index in primitive locals; pins lowest/highest encounter-index results.
    @Test
    public void testFindFirstFindLast_primitiveCandidateTracking() {
        final byte[] source = new byte[600];

        for (int i = 0; i < source.length; i++) {
            source[i] = (byte) (i * 7);
        }

        final List<com.landawn.abacus.util.function.BytePredicate> predicates = Arrays.asList(value -> value % 5 == 0, value -> value > 120,
                value -> value < -120, value -> value == source[599], value -> value == source[0], value -> value == source[300], value -> true,
                value -> false);

        for (final int threadNum : new int[] { 2, 3, 4, 7 }) {
            for (final com.landawn.abacus.util.function.BytePredicate predicate : predicates) {
                int first = -1;
                int last = -1;

                for (int i = 0; i < source.length; i++) {
                    if (predicate.test(source[i])) {
                        if (first < 0) {
                            first = i;
                        }

                        last = i;
                    }
                }

                final OptionalByte expectedFirst = first < 0 ? OptionalByte.empty() : OptionalByte.of(source[first]);
                final OptionalByte expectedLast = last < 0 ? OptionalByte.empty() : OptionalByte.of(source[last]);

                assertEquals(expectedFirst, new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source), false, threadNum,
                        SplitStrategy.ITERATOR, null, false, null).findFirst(predicate::test));
                assertEquals(expectedLast, new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source), false, threadNum,
                        SplitStrategy.ITERATOR, null, false, null).findLast(predicate::test));
            }
        }

        for (final boolean last : new boolean[] { false, true }) {
            final AtomicInteger calls = new AtomicInteger();
            final ByteStream stream = new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source), false, 4, SplitStrategy.ITERATOR, null,
                    false, null);

            assertEquals(OptionalByte.empty(),
                    last ? stream.findLast(value -> calls.incrementAndGet() < 0) : stream.findFirst(value -> calls.incrementAndGet() < 0));
            assertEquals(source.length, calls.get());
        }

        final RuntimeException failure = new RuntimeException("find failure");

        org.junit.jupiter.api.Assertions.assertSame(failure, assertThrows(RuntimeException.class,
                () -> new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .findLast(value -> {
                            if (value == source[400]) {
                                throw failure;
                            }

                            return false;
                        })));
    }

    // ---- perf review 2026-09-26 G102 end ----
    // ---- deep review 2026-11-02 G120 begin ----
    // G120-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final byte[] source = new byte[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (byte) (i % 26 + 3);
        }

        final com.landawn.abacus.util.function.ByteFunction<byte[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new byte[0];
                case 2:
                    return new byte[] { v };
                default:
                    return new byte[] { v, (byte) (v + 100), (byte) -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final byte[] expected = ByteStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 38 : 32, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final byte[] actual = new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source, from, to), false, threads, strategy,
                            null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final byte[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new byte[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[] { (byte) 7, (byte) 7, (byte) 7, (byte) 7 },
                new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new byte[] { (byte) 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorByteStream(com.landawn.abacus.util.ByteIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new byte[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static ByteStream seq1(final byte... a) {
        return new ParallelIteratorByteStream(ByteIterator.of(a), false, 1, null, null, false, null);
    }

    @Test
    public void testReduceSequentialFallback() {
        assertEquals(6, seq1((byte) 1, (byte) 2, (byte) 3).reduce((byte) 0, (a, b) -> (byte) (a + b)));
        assertEquals(6, seq1((byte) 1, (byte) 2, (byte) 3).reduce((a, b) -> (byte) (a + b)).get());
        assertFalse(seq1().reduce((a, b) -> (byte) (a + b)).isPresent());
    }

    @Test
    public void testZipWithSequentialFallback() {
        assertArrayEquals(new byte[] { 11, 22 }, seq1((byte) 1, (byte) 2).zipWith(ByteStream.of((byte) 10, (byte) 20), (a, b) -> (byte) (a + b)).toArray());
        assertArrayEquals(new byte[] { 111, 122 },
                seq1((byte) 1, (byte) 2).zipWith(ByteStream.of((byte) 10, (byte) 20), ByteStream.of((byte) 100, (byte) 100), (a, b, c) -> (byte) (a + b + c))
                        .toArray());
        assertArrayEquals(new byte[] { 11, 2 + 5 },
                seq1((byte) 1, (byte) 2).zipWith(ByteStream.of((byte) 10), (byte) 0, (byte) 5, (a, b) -> (byte) (a + b)).toArray());
        assertArrayEquals(new byte[] { 1 + 10 + 100, 2 + 7 + 9 },
                seq1((byte) 1, (byte) 2)
                        .zipWith(ByteStream.of((byte) 10), ByteStream.of((byte) 100), (byte) 0, (byte) 7, (byte) 9, (a, b, c) -> (byte) (a + b + c))
                        .toArray());
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final byte[] source = new byte[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = (byte) (i + 1);
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final ByteStream stream = new ParallelIteratorByteStream(ByteIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final byte[] arr = new byte[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final ByteIterator iter = stream.iterator();
            assertTrue(iter.hasNext());
            iter.nextByte();
            stream.close();

            while (iter.hasNext()) {
                iter.nextByte();
            }

            assertTrue(closed.get());
        }
    }

    // A constructor that rejects its arguments must still run the close handlers it was given; nothing else ever would.
    @Test
    public void testConstructorFailuresRunCloseHandlers() {
        final AtomicInteger ctorClosed = new AtomicInteger();
        final Runnable onCtorClose = ctorClosed::incrementAndGet;

        final Deque<StreamBase.LocalRunnable> nullIteratorHandlers = new StreamBase.LocalArrayDeque<>(1);
        nullIteratorHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorByteStream((ByteIterator) null, false, 2, SplitStrategy.ITERATOR, null, false, nullIteratorHandlers));
        assertEquals(1, ctorClosed.get());

        final Deque<StreamBase.LocalRunnable> negativeThreadHandlers = new StreamBase.LocalArrayDeque<>(1);
        negativeThreadHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class, () -> new ParallelIteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), false, -1,
                SplitStrategy.ITERATOR, null, false, negativeThreadHandlers));
        assertEquals(2, ctorClosed.get());

        final ByteStream closedSource = ByteStream.of((byte) 1, (byte) 2);
        closedSource.close();
        final Deque<StreamBase.LocalRunnable> closedSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        closedSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalStateException.class,
                () -> new ParallelIteratorByteStream(closedSource, false, 2, SplitStrategy.ITERATOR, null, false, closedSourceHandlers));
        assertEquals(3, ctorClosed.get());

        final Stream<Byte> closedBoxedSource = Stream.of((byte) 1, (byte) 2);
        closedBoxedSource.close();
        final Deque<StreamBase.LocalRunnable> closedBoxedSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        closedBoxedSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalStateException.class,
                () -> new ParallelIteratorByteStream(closedBoxedSource, false, 2, SplitStrategy.ITERATOR, null, false, closedBoxedSourceHandlers));
        assertEquals(4, ctorClosed.get());

        // Negative maxThreadNum with a stream source: the handlers run and the (still open) source stream is closed too.
        final AtomicBoolean sourceClosed = new AtomicBoolean(false);
        final ByteStream openSource = ByteStream.of((byte) 1, (byte) 2).onClose(() -> sourceClosed.set(true));
        final Deque<StreamBase.LocalRunnable> openSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        openSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorByteStream(openSource, false, -1, SplitStrategy.ITERATOR, null, false, openSourceHandlers));
        assertEquals(5, ctorClosed.get());
        assertTrue(sourceClosed.get());
    }

    // mode 0: mapped.iteratorEx() throws; mode 1: the mapped iterator's hasNext() throws; mode 2: its nextXxx() throws.
    // In every case the worker must close the mapped stream at once instead of leaving it to the outer close().
    @Test
    public void testFlatMapAndFlatMapToIntObjCloseMappedStreamOnFailure() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("byte flatMap boom mode=" + mode);
                final ByteStream outer = new ParallelIteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), false, 2, SplitStrategy.ITERATOR, null, false,
                        null).flatMap(v -> {
                            if (v != 1) {
                                return ByteStream.empty();
                            }

                            final ByteStream child;
                            if (mode == 0) {
                                child = new IteratorByteStream(ByteIterator.of((byte) 10)) {
                                    @Override
                                    ByteIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = ByteStream.of(new ByteIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public byte nextByte() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final ByteIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextByte();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("byte flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToInt(v -> {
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
                final IllegalStateException primary = new IllegalStateException("byte flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), false, 2, SplitStrategy.ITERATOR, null, false,
                        null).flatMapToObj(v -> {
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

    /**
     * Closing the parallel stream also closes its cached {@code sequential()} view: a handler registered on that view runs
     * when a terminal operation closes the parallel stream, and the view rejects further use after an explicit
     * {@code close()} of the parallel stream.
     */
    @Test
    public void testCloseAlsoClosesCachedSequentialView() {
        final AtomicBoolean parallelHandler = new AtomicBoolean(false);
        final AtomicBoolean sequentialHandler = new AtomicBoolean(false);
        final ByteStream par = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)).parallel(2).onClose(() -> parallelHandler.set(true));
        final ByteStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final ByteStream par2 = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).parallel(2);
        final ByteStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.ByteFunction<String, IOException> failingKeyMapper = v -> {
            if (v == (byte) 3) {
                throw new IOException("key io failure");
            }
            return "k" + v;
        };
        final IOException keyEx = assertThrows(IOException.class,
                () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnKeyEx.set(true))
                        .toMap(failingKeyMapper, v -> (int) v, Integer::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.ByteFunction<Integer, IOException> failingValueMapper = v -> {
            if (v == (byte) 2) {
                throw new IOException("value io failure");
            }
            return (int) v;
        };
        final IOException valueEx = assertThrows(IOException.class,
                () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnValueEx.set(true))
                        .toMap(v -> "k" + v, failingValueMapper, Integer::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + v, v -> (int) v, Integer::sum, () -> (HashMap<String, Integer>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPaths() {
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Byte, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Byte> accumulator() {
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
                () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnAccessor.set(true))
                        .groupTo(v -> "k" + v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + v, Collectors.toList(), () -> (HashMap<String, List<Byte>>) null));
        assertTrue(closedOnNullMap.get());

        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Byte>> nullKeyGroups = createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == (byte) 2 ? null : "k" + v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList((byte) 2), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.ByteFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == (byte) 3) {
                throw new IOException("groupTo key io failure");
            }
            return "k" + v;
        };
        final IOException checkedEx = assertThrows(IOException.class,
                () -> createStream((byte) 1, (byte) 2, (byte) 3, (byte) 4).onClose(() -> closedOnCheckedEx.set(true))
                        .groupTo(checkedKeyMapper, Collectors.toList(), HashMap::new));
        assertEquals("groupTo key io failure", checkedEx.getMessage());
        assertTrue(closedOnCheckedEx.get());
    }

    /**
     * zipWith must hand this stream's cancelUncompletedThreads setting to parallelZip, so closing the zipped stream
     * interrupts a zip worker that is still inside the zip function (all four overloads).
     */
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

        final ByteStream a = new ParallelIteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final ByteStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(ByteStream.of((byte) 10, (byte) 20), (x, y) -> blockOnSecondByte(x, (byte) (x + y), workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(ByteStream.of((byte) 10, (byte) 20), ByteStream.of((byte) 30, (byte) 40),
                    (x, y, z) -> blockOnSecondByte(x, (byte) (x + y + z), workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(ByteStream.of((byte) 10), (byte) 0, (byte) 99,
                    (x, y) -> blockOnSecondByte(x, (byte) (x + y), workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(ByteStream.of((byte) 10), ByteStream.of((byte) 30), (byte) 0, (byte) 99, (byte) 98,
                    (x, y, z) -> blockOnSecondByte(x, (byte) (x + y + z), workerBlocked, release, workerInterrupted));
        }

        try {
            final ByteIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextByte();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static byte blockOnSecondByte(final byte x, final byte result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == (byte) 2) {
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
    public void testFlatMapArrayToObjDirectIndexingAndFailureStop() {
        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.List<String> res = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(b -> b == 2 ? null : (b == 3 ? new String[0] : new String[] { "a" + b, "b" + b }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("a1", "a4", "b1", "b4"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ByteStream.generate(() -> (byte) (seq.incrementAndGet() & 0x7F)).limit(1_000_000).parallel(3).flatMapArrayToObj(b -> {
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
