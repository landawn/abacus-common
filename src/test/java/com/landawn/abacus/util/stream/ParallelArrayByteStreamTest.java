package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collector;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayByteStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final byte[] TEST_ARRAY = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 1, 2, 3 };

    private ByteStream createStream(byte... elements) {
        return ByteStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    private ByteStream createStreamWithIteratorSplitStrategy(byte... elements) {
        return new ParallelArrayByteStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
    }

    // Tests covering parallel code paths with large array (force parallel by using 26 elements)

    private static final byte[] LARGE_TEST_ARRAY = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26 };

    // Covers the iterator-based terminal-operation branch in ParallelArrayByteStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals((byte) 15,
                createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).reduce((byte) 0, (a, b) -> (byte) (a + b)));

        OptionalByte reduced = createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).reduce((a, b) -> (byte) (a + b));
        assertTrue(reduced.isPresent());
        assertEquals((byte) 15, reduced.get());

        OptionalByte firstOdd = createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).findFirst(b -> (b & 1) == 1);
        assertTrue(firstOdd.isPresent());
        assertEquals((byte) 1, firstOdd.get());

        OptionalByte anyOdd = createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).findAny(b -> (b & 1) == 1);
        assertTrue(anyOdd.isPresent());
        assertTrue(anyOdd.get() == (byte) 1 || anyOdd.get() == (byte) 3 || anyOdd.get() == (byte) 5);

        OptionalByte lastOdd = createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).findLast(b -> (b & 1) == 1);
        assertTrue(lastOdd.isPresent());
        assertEquals((byte) 5, lastOdd.get());

        OptionalByte notFound = createStreamWithIteratorSplitStrategy((byte) 4, (byte) 2, (byte) 1, (byte) 3, (byte) 5).findAny(b -> b > 10);
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        byte[] result1 = stream1.filter(b -> b % 2 == 0).toArray();
        assertHaveSameElements(new byte[] { 2, 4, 6, 8, 10, 2 }, result1);

        ByteStream stream2 = createStream(TEST_ARRAY);
        byte[] result2 = stream2.filter(b -> b > 5).toArray();
        assertHaveSameElements(new byte[] { 6, 7, 8, 9, 10 }, result2);

        ByteStream stream3 = createStream(new byte[] {});
        byte[] result3 = stream3.filter(b -> true).toArray();
        assertHaveSameElements(new byte[] {}, result3);

        ByteStream stream4 = createStream(TEST_ARRAY);
        byte[] result4 = stream4.filter(b -> b > 50).toArray();
        assertArrayEquals(new byte[] {}, result4);
        stream4.close();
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
    public void testDropWhile() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte[] result1 = stream1.dropWhile(b -> b < 3).toArray();
        assertHaveSameElements(new byte[] { 3, 4, 5, 6 }, result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3, 4, 5, 6 });
        byte[] result2 = stream2.dropWhile(b -> b < 3).toArray();
        assertHaveSameElements(new byte[] { 3, 4, 5, 6 }, result2);

        ByteStream stream3 = createStream(TEST_ARRAY);
        byte[] result3 = stream3.dropWhile(b -> true).toArray();
        assertHaveSameElements(new byte[] {}, result3);

        ByteStream stream4 = createStream(TEST_ARRAY);
        byte[] result4 = stream4.dropWhile(b -> false).toArray();
        assertHaveSameElements(N.toList(TEST_ARRAY), N.toList(result4));
        stream4.close();
    }

    @Test
    public void testDropWhile_SequentialFallback_SingleElement() {
        byte[] result = createStream(new byte[] { 3 }).dropWhile(b -> b < 2).toArray();
        assertArrayEquals(new byte[] { 3 }, result);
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
    public void testMapToInt() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        int[] result1 = stream1.mapToInt(b -> b * 10).toArray();
        assertHaveSameElements(new int[] { 10, 20, 30, 40, 50, 60, 70, 80, 90, 100, 10, 20, 30 }, result1);

        ByteStream stream2 = createStream(TEST_ARRAY);
        int[] result2 = stream2.mapToInt(b -> b + 100).toArray();
        assertHaveSameElements(new int[] { 101, 102, 103, 104, 105, 106, 107, 108, 109, 110, 101, 102, 103 }, result2);
    }

    @Test
    public void testMapToInt_SequentialFallback_SingleElement() {
        List<Integer> result = createStream(new byte[] { 7 }).mapToInt(b -> b * 10).toList();
        assertEquals(1, result.size());
        assertEquals(70, result.get(0).intValue());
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
    public void testMapToObj_SequentialFallback_SingleElement() {
        List<String> result = createStream(new byte[] { 42 }).mapToObj(b -> "b" + b).toList();
        assertEquals(1, result.size());
        assertEquals("b42", result.get(0));
    }

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatMap(b -> ByteStream.of(b, (byte) (b * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatMapArray(b -> new byte[] { b, (byte) (b * 2) }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatMap() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3 });
        byte[] result1 = stream1.flatMap(b -> ByteStream.of(b, (byte) (b + 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 11, 2, 12, 3, 13 }, result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3 });
        byte[] result2 = stream2.flatMap(b -> ByteStream.of(b, (byte) (b * 2))).toArray();
        assertHaveSameElements(new byte[] { 1, 2, 2, 4, 3, 6 }, result2);

        ByteStream stream3 = createStream(new byte[] {});
        byte[] result3 = stream3.flatMap(b -> ByteStream.of(b)).toArray();
        assertHaveSameElements(new byte[] {}, result3);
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
    public void testFlatmap_SequentialFallback_SingleElement() {
        byte[] result = createStream(new byte[] { 2 }).flatMapArray(b -> new byte[] { b, (byte) (b * 2) }).toArray();
        assertArrayEquals(new byte[] { 2, 4 }, result);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatmap(b -> Arrays.asList((Byte) b, (byte) (b * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection() {
        // multi-element parallel path
        byte[] r = createStream(LARGE_TEST_ARRAY).flatmap(b -> Arrays.asList((Byte) b, (byte) (b + 10))).toArray();
        assertEquals(LARGE_TEST_ARRAY.length * 2, r.length);

        // sequential fallback (small input forces canBeSequential branch)
        byte[] small = createStream(new byte[] { 1, 2 }).flatmap(b -> Arrays.asList((Byte) b, (byte) (b * 10))).toArray();
        assertHaveSameElements(new byte[] { 1, 10, 2, 20 }, small);

        // empty stream
        assertEquals(0, createStream(new byte[] {}).flatmap(b -> Arrays.asList((Byte) b)).count());

        // empty collection from mapper
        assertEquals(0, createStream(LARGE_TEST_ARRAY).flatmap(b -> java.util.Collections.<Byte> emptyList()).count());

        // null collection from mapper
        assertEquals(0, createStream(LARGE_TEST_ARRAY).flatmap(b -> (java.util.Collection<Byte>) null).count());

        // null elements -> (byte) 0
        byte[] withNulls = createStream(new byte[] { 1, 2 }).flatmap(b -> Arrays.asList((Byte) null, b)).toArray();
        assertEquals(4, withNulls.length);
        // sort to compare since parallel ordering is not guaranteed across stream chunks
        java.util.Arrays.sort(withNulls);
        assertArrayEquals(new byte[] { 0, 0, 1, 2 }, withNulls);
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatMapToInt(b -> IntStream.of((int) b)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3 });
        int[] result1 = stream1.flatMapToInt(b -> IntStream.of(b, b + 100)).toArray();
        assertHaveSameElements(N.toList(1, 101, 2, 102, 3, 103), N.toList(result1));

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3 });
        int[] result2 = stream2.flatMapToInt(b -> IntStream.of(b * 2)).toArray();
        assertHaveSameElements(N.toList(2, 4, 6), N.toList(result2));
    }

    @Test
    public void testFlatMapToInt_SequentialFallback_SingleElement() {
        List<Integer> result = createStream(new byte[] { 5 }).flatMapToInt(b -> IntStream.of(b, b + 1)).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains(5));
        assertTrue(result.contains(6));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatMapToObj(b -> Stream.of(b, (byte) (b * 2))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).flatmapToObj(b -> Arrays.asList(b, (byte) (b * 2))).count();
        assertEquals(52, count);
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
    public void testFlatmapToObjCollection() {
        ByteStream stream1 = createStream(new byte[] { 1, 2 });
        List<String> result1 = stream1.flatmapToObj(b -> Arrays.asList("A" + b, "B" + b)).toList();
        assertHaveSameElements(Arrays.asList("A1", "B1", "A2", "B2"), result1);

        ByteStream stream2 = createStream(new byte[] { 1, 2 });
        List<Integer> result2 = stream2.flatmapToObj(b -> Arrays.asList((int) b, b * 10)).toList();
        assertHaveSameElements(Arrays.asList(1, 10, 2, 20), result2);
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
    public void testOnEach_SequentialFallback_SingleElement() {
        List<Byte> collected = new ArrayList<>();
        createStream(new byte[] { 9 }).onEach(b -> collected.add(b)).forEach(b -> {
        });
        assertEquals(1, collected.size());
        assertEquals(Byte.valueOf((byte) 9), collected.get(0));
    }

    @Test
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger sum = new AtomicInteger(0);
        createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).forEach(b -> sum.addAndGet(b));
        assertEquals(15, sum.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createStream(LARGE_TEST_ARRAY).forEach(b -> count.incrementAndGet());
        assertEquals(LARGE_TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach() throws Exception {
        List<Byte> consumedElements = new CopyOnWriteArrayList<>();

        ByteStream stream1 = createStream(TEST_ARRAY);
        stream1.forEach(consumedElements::add);
        assertEquals(TEST_ARRAY.length, consumedElements.size());
        assertTrue(consumedElements.containsAll(N.toList(TEST_ARRAY)));

        consumedElements.clear();

        ByteStream stream2 = createStream(TEST_ARRAY);
        stream2.forEach(consumedElements::add);
        assertEquals(TEST_ARRAY.length, consumedElements.size());
        assertTrue(consumedElements.containsAll(N.toList(TEST_ARRAY)));

        ByteStream stream3 = createStream(TEST_ARRAY);
        AtomicInteger counter = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> stream3.forEach(b -> {
            if (counter.incrementAndGet() == 5) {
                throw new RuntimeException("Test Exception");
            }
        }));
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
    public void testToMap_ParallelPath() {
        Map<Byte, Byte> result = createStream(LARGE_TEST_ARRAY).toMap(b -> b, b -> (byte) (b * 2), (a, c) -> a, java.util.HashMap::new);
        assertEquals(LARGE_TEST_ARRAY.length, result.size());
    }

    @Test
    public void testGroupTo() {
        ByteStream stream1 = createStream(new byte[] { 1, 2, 3, 1, 4 });
        Map<Boolean, List<Byte>> map1 = stream1.groupTo(b -> b % 2 == 0, java.util.stream.Collectors.toList(), ConcurrentHashMap::new);
        Map<Boolean, List<Byte>> expectedMap1 = new ConcurrentHashMap<>();
        expectedMap1.put(true, Arrays.asList((byte) 2, (byte) 4));
        expectedMap1.put(false, Arrays.asList((byte) 1, (byte) 3, (byte) 1));
        assertEquals(expectedMap1.keySet(), map1.keySet());
        assertTrue(map1.get(true).containsAll(expectedMap1.get(true)) && expectedMap1.get(true).containsAll(map1.get(true)));
        assertTrue(map1.get(false).containsAll(expectedMap1.get(false)) && expectedMap1.get(false).containsAll(map1.get(false)));

        ByteStream stream2 = createStream(new byte[] { 1, 2, 3, 1, 4 });
        Map<Boolean, List<Byte>> map2 = stream2.groupTo(b -> b % 2 == 0, java.util.stream.Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(expectedMap1.keySet(), map2.keySet());
        assertTrue(map2.get(true).containsAll(expectedMap1.get(true)) && expectedMap1.get(true).containsAll(map2.get(true)));
        assertTrue(map2.get(false).containsAll(expectedMap1.get(false)) && expectedMap1.get(false).containsAll(map2.get(false)));
    }

    @Test
    public void testGroupTo_ParallelPath() {
        java.util.stream.Collector<Byte, ?, Long> counting = java.util.stream.Collectors.counting();
        Map<Boolean, Long> result = createStream(LARGE_TEST_ARRAY).groupTo(b -> b % 2 == 0, counting, java.util.HashMap::new);
        assertEquals(2, result.size());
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
    public void testReduce() {
        ByteStream stream1 = createStream(TEST_ARRAY);
        OptionalByte result1 = stream1.reduce((a, b) -> (byte) (a + b));
        assertTrue(result1.isPresent());
        assertEquals(N.sum(TEST_ARRAY), result1.get());

        ByteStream stream2 = createStream(TEST_ARRAY);
        OptionalByte result2 = stream2.reduce((a, b) -> (byte) (a + b));
        assertTrue(result2.isPresent());
        assertEquals(N.sum(TEST_ARRAY), result2.get());

        ByteStream stream3 = createStream(new byte[] {});
        OptionalByte result3 = stream3.reduce((a, b) -> (byte) (a + b));
        assertFalse(result3.isPresent());

        ByteStream stream4 = createStream(new byte[] { 10 });
        OptionalByte result4 = stream4.reduce((a, b) -> (byte) (a + b));
        assertTrue(result4.isPresent());
        assertEquals(10, result4.get());
        stream4.close();
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final ByteStream stream = createStream((byte) 1, (byte) 2).onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> stream.reduce((byte) 0, (left, right) -> {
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

    @Test
    public void testReduce_WithIdentity_ParallelPath() {
        byte result = createStream(LARGE_TEST_ARRAY).reduce((byte) 0, (b1, b2) -> (byte) Math.max(b1, b2));
        assertEquals((byte) 26, result);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalByte result = createStream(LARGE_TEST_ARRAY).reduce((b1, b2) -> (byte) Math.max(b1, b2));
        assertTrue(result.isPresent());
        assertEquals((byte) 26, result.get());
    }

    @Test
    public void testReduce_SequentialFallback() {
        byte result = ByteStream.of((byte) 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .reduce((byte) 0, (left, right) -> (byte) (left + right));
        assertEquals((byte) 5, result);

        OptionalByte optional = ByteStream.of((byte) 7)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .reduce((left, right) -> (byte) (left + right));
        assertTrue(optional.isPresent());
        assertEquals((byte) 7, optional.get());
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals((byte) 72, createStreamWithIteratorSplitStrategy((byte) 21, (byte) 2, (byte) 4, (byte) 7, (byte) 6, (byte) 11, (byte) 8, (byte) 13)
                .reduce((byte) 0, (left, right) -> (byte) (left + right)));

        OptionalByte reduced = createStreamWithIteratorSplitStrategy((byte) 21, (byte) 2, (byte) 4).reduce((left, right) -> (byte) (left + right));
        assertTrue(reduced.isPresent());
        assertEquals((byte) 27, reduced.get());

        OptionalByte firstMatch = createStreamWithIteratorSplitStrategy((byte) 21, (byte) 2, (byte) 4, (byte) 7, (byte) 6, (byte) 11, (byte) 8, (byte) 13)
                .findFirst(b -> {
                    if (b == 21) {
                        try {
                            Thread.sleep(10L);
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    return b > 5 && (b & 1) == 1;
                });
        assertTrue(firstMatch.isPresent());
        assertEquals((byte) 21, firstMatch.get());

        OptionalByte anyMatch = createStreamWithIteratorSplitStrategy((byte) 21, (byte) 2, (byte) 4, (byte) 7, (byte) 6, (byte) 11, (byte) 8, (byte) 13)
                .findAny(b -> b > 5 && (b & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        OptionalByte lastMatch = createStreamWithIteratorSplitStrategy((byte) 21, (byte) 2, (byte) 4, (byte) 7, (byte) 6, (byte) 11, (byte) 8, (byte) 13)
                .findLast(b -> {
                    if (b == 13) {
                        try {
                            Thread.sleep(10L);
                        } catch (InterruptedException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    return b > 5 && (b & 1) == 1;
                });
        assertTrue(lastMatch.isPresent());
        assertEquals((byte) 13, lastMatch.get());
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
    public void testCollect_ParallelPath() {
        List<Byte> result = createStream(LARGE_TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(LARGE_TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Byte> result = createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of((byte) 1, (byte) 2, (byte) 3), result);
    }

    @Test
    public void testAnyMatch() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        assertTrue(stream1.anyMatch(b -> b == 5));

        ByteStream stream2 = createStream(TEST_ARRAY);
        assertFalse(stream2.anyMatch(b -> b == 50));

        ByteStream stream3 = createStream(TEST_ARRAY);
        assertTrue(stream3.anyMatch(b -> b % 3 == 0));

        ByteStream stream4 = createStream(TEST_ARRAY);
        assertFalse(stream4.anyMatch(b -> b < 0));
        stream4.close();

        ByteStream stream5 = createStream(new byte[] {});
        assertFalse(stream5.anyMatch(b -> true));
        stream5.close();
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

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).anyMatch(b -> b > 4));
        assertFalse(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).anyMatch(b -> b > 10));

        assertTrue(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b >= 1 && b <= 3));
        assertFalse(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).allMatch(b -> b < 3));

        assertTrue(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b > 10));
        assertFalse(createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3).noneMatch(b -> b > 2));
    }

    @Test
    public void testNoneMatch() throws Exception {
        ByteStream stream1 = createStream(new byte[] { 2, 4, 6 });
        assertFalse(stream1.noneMatch(b -> b % 2 == 0));

        ByteStream stream2 = createStream(TEST_ARRAY);
        assertTrue(stream2.noneMatch(b -> b > 50));

        ByteStream stream3 = createStream(new byte[] { 1, 3, 5 });
        assertFalse(stream3.noneMatch(b -> b % 2 != 0));

        ByteStream stream4 = createStream(TEST_ARRAY);
        assertTrue(stream4.noneMatch(b -> b < 0));
        stream4.close();

        ByteStream stream5 = createStream(new byte[] {});
        assertTrue(stream5.noneMatch(b -> true));
        stream5.close();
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
    public void testFindAny() throws Exception {
        ByteStream stream1 = createStream(TEST_ARRAY);
        OptionalByte result1 = stream1.findAny(b -> b == 5);
        assertTrue(result1.isPresent());
        assertEquals(5, result1.get());

        ByteStream stream2 = createStream(TEST_ARRAY);
        OptionalByte result2 = stream2.findAny(b -> b == 50);
        assertFalse(result2.isPresent());

        ByteStream stream3 = createStream(TEST_ARRAY);
        OptionalByte result3 = stream3.findAny(b -> b % 3 == 0);
        assertTrue(result3.isPresent());
        assertTrue(Arrays.asList((byte) 3, (byte) 6, (byte) 9).contains(result3.get()));

        ByteStream stream4 = createStream(new byte[] {});
        OptionalByte result4 = stream4.findAny(b -> true);
        assertFalse(result4.isPresent());
        stream4.close();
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
    public void testZipWithBinary_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).zipWith(ByteStream.of(LARGE_TEST_ARRAY), (a, b) -> (byte) (a + b)).count();
        assertEquals(LARGE_TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createStream(LARGE_TEST_ARRAY).zipWith(ByteStream.of(LARGE_TEST_ARRAY), ByteStream.of(LARGE_TEST_ARRAY), (a, b, c) -> (byte) (a + b + c))
                .count();
        assertEquals(LARGE_TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        byte[] shorter = java.util.Arrays.copyOf(LARGE_TEST_ARRAY, 10);
        long count = createStream(LARGE_TEST_ARRAY).zipWith(ByteStream.of(shorter), (byte) 0, (byte) -1, (a, b) -> (byte) (a + b)).count();
        assertEquals(LARGE_TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        byte[] shorter = java.util.Arrays.copyOf(LARGE_TEST_ARRAY, 10);
        long count = createStream(LARGE_TEST_ARRAY)
                .zipWith(ByteStream.of(shorter), ByteStream.of(shorter), (byte) 0, (byte) -1, (byte) -2, (a, b, c) -> (byte) (a + b + c))
                .count();
        assertEquals(LARGE_TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTwoStreams() {
        byte[] dataA = { 1, 2, 3, 4 };
        byte[] dataB = { 10, 20, 30 };

        ByteStream stream1A = createStream(dataA);
        ByteStream stream1B = createStream(dataB);
        byte[] result1 = stream1A.zipWith(stream1B, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] { 11, 22, 33 }, result1);
        stream1A.close();
        stream1B.close();

        ByteStream stream2A = createStream(dataA);
        ByteStream stream2B = createStream(dataB);
        byte[] result2 = stream2A.zipWith(stream2B, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(N.toList((byte) 11, (byte) 22, (byte) 33), N.toList(result2));
        stream2A.close();
        stream2B.close();

        ByteStream stream3A = createStream(new byte[] {});
        ByteStream stream3B = createStream(dataB);
        byte[] result3 = stream3A.zipWith(stream3B, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] {}, result3);
        stream3A.close();
        stream3B.close();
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
        byte[] dataA = { 1, 2 };
        byte[] dataB = { 10, 20, 30 };
        byte defaultA = (byte) 50;
        byte defaultB = (byte) 60;

        ByteStream stream1A = createStream(dataA);
        ByteStream stream1B = createStream(dataB);
        byte[] result1 = stream1A.zipWith(stream1B, defaultA, defaultB, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] { (byte) (1 + 10), (byte) (2 + 20), (byte) (defaultA + 30) }, result1);
        stream1A.close();
        stream1B.close();

        ByteStream stream2A = createStream(dataA);
        ByteStream stream2B = createStream(dataB);
        byte[] result2 = stream2A.zipWith(stream2B, defaultA, defaultB, (a, b) -> (byte) (a + b)).toArray();
        assertHaveSameElements(new byte[] { (byte) (1 + 10), (byte) (2 + 20), (byte) (defaultA + 30) }, result2);
        stream2A.close();
        stream2B.close();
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
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(ByteStream.of((byte) 10), (byte) 0, (byte) -1, (left, right) -> (byte) (left + right))
                .toArray();

        assertArrayEquals(new byte[] { 11, 1, 2 }, result);
    }

    @Test
    public void testIsParallel() {
        ByteStream stream = createStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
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
    public void testSequential_ParallelPath() {
        ByteStream parallel = createStream(LARGE_TEST_ARRAY);
        assertTrue(parallel.isParallel());
        ByteStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(LARGE_TEST_ARRAY.length, seq.count());
    }

    // Single-element byte streams trigger canBeSequential=true, hitting the sequential fallback paths
    @Test
    public void testTakeWhile_SequentialFallback_SingleElement() {
        byte[] result = createStream(new byte[] { 5 }).takeWhile(b -> b < 10).toArray();
        assertArrayEquals(new byte[] { 5 }, result);
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayByteStream) createStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayByteStream) createStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayByteStream) createStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testOnClose() {
        AtomicReference<String> closeMessage = new AtomicReference<>();
        Runnable closeHandler = () -> closeMessage.set("Stream Closed");

        ByteStream stream = createStream(TEST_ARRAY);
        stream.onClose(closeHandler).count();
        assertEquals("Stream Closed", closeMessage.get());
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        ByteStream stream = createStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        ByteStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final ByteStream source = ByteStream.of(new byte[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final byte[] source = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals((byte) 9, ByteStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals((byte) 9, ByteStream.of(source).parallel(ps).reduce((byte) -1, (a, b) -> b));

        final List<Byte> collected = ByteStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList((byte) 0, (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9), collected);
    }

    // ---- perf review 2026-09-26 G100 begin ----
    // G100-02: findFirst/findLast over indices > 127 (index no longer boxed per element), both split strategies, full and sub ranges
    @Test
    public void testFindFirstFindLast_largeArrayBothSplitStrategies() {
        final byte[] source = new byte[3000];
        source[300] = 5;
        source[301] = 9;
        source[1700] = 7;
        source[2600] = 6;

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (final int threads : new int[] { 2, 3, 4, 7 }) {
                final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build();

                assertEquals(OptionalByte.of((byte) 5), ByteStream.of(source).parallel(ps).findFirst(b -> b != 0));
                assertEquals(OptionalByte.of((byte) 6), ByteStream.of(source).parallel(ps).findLast(b -> b != 0));
                assertEquals(OptionalByte.of((byte) 9), ByteStream.of(source, 301, 3000).parallel(ps).findFirst(b -> b != 0));
                assertEquals(OptionalByte.of((byte) 7), ByteStream.of(source, 0, 2600).parallel(ps).findLast(b -> b != 0));
                assertEquals(OptionalByte.of((byte) 0), ByteStream.of(source).parallel(ps).findFirst(b -> b == 0));
                assertEquals(OptionalByte.of((byte) 0), ByteStream.of(source).parallel(ps).findLast(b -> b == 0));
                assertEquals(OptionalByte.empty(), ByteStream.of(source).parallel(ps).findFirst(b -> b > 9));
                assertEquals(OptionalByte.empty(), ByteStream.of(source).parallel(ps).findLast(b -> b > 9));
                assertEquals(OptionalByte.empty(), ByteStream.of(source, 302, 1700).parallel(ps).findFirst(b -> b != 0));
                assertEquals(OptionalByte.empty(), ByteStream.of(source, 302, 1700).parallel(ps).findLast(b -> b != 0));
            }
        }
    }

    // G100-02: matches at the first and last positions and every element visited once when nothing matches
    @Test
    public void testFindFirstFindLast_boundaryMatchesAndVisitCount() {
        final byte[] source = new byte[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = (byte) (i % 100 + 1);
        }

        source[0] = -1;
        source[999] = -2;

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(4).build();

            assertEquals(OptionalByte.of((byte) -1), ByteStream.of(source).parallel(ps).findFirst(b -> b < 0));
            assertEquals(OptionalByte.of((byte) -2), ByteStream.of(source).parallel(ps).findLast(b -> b < 0));

            final AtomicInteger firstCalls = new AtomicInteger();
            final AtomicInteger lastCalls = new AtomicInteger();

            assertEquals(OptionalByte.empty(), ByteStream.of(source).parallel(ps).findFirst(b -> firstCalls.incrementAndGet() < 0));
            assertEquals(OptionalByte.empty(), ByteStream.of(source).parallel(ps).findLast(b -> lastCalls.incrementAndGet() < 0));
            assertEquals(source.length, firstCalls.get());
            assertEquals(source.length, lastCalls.get());
        }
    }

    // ---- perf review 2026-09-26 G100 end ----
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
                    final byte[] actual = new ParallelArrayByteStream(source, from, to, false, threads, strategy, null, false, new ArrayList<>())
                            .flatMapArray(mapper)
                            .toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final byte[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelArrayByteStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new byte[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new byte[] { (byte) 7, (byte) 7, (byte) 7, (byte) 7 },
                new ParallelArrayByteStream(four, 0, 4, false, 4, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
                        .flatMapArray(v -> new byte[] { (byte) 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelArrayByteStream(source, 0, source.length, false, 3, SplitStrategy.ITERATOR, null, false, new ArrayList<>())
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

    private static ByteStream arrayParallel(final int threads, final byte... elements) {
        return ByteStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(threads).build());
    }

    @Test
    public void testReduceWithEmptyTrailingSlice() {
        assertEquals((byte) 15, arrayParallel(4, (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).reduce((a, b) -> (byte) (a + b)).get());
        assertEquals((byte) 15, arrayParallel(4, (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).reduce((byte) 0, (a, b) -> (byte) (a + b)));
    }

    @Test
    public void testDropWhileAllMatching() {
        assertArrayEquals(new byte[0], arrayParallel(3, (byte) 1, (byte) 2, (byte) 3, (byte) 4).dropWhile(x -> true).toArray());
    }

    @Test
    public void testSingleElementTakesSequentialPaths() {
        final List<Byte> seen = new ArrayList<>();
        arrayParallel(4, (byte) 7).forEach(seen::add);
        assertEquals(1, seen.size());
        assertEquals((byte) 7, seen.get(0));

        final Map<Byte, Integer> map = arrayParallel(4, (byte) 7).toMap(b -> b, b -> b * 2, Integer::sum, HashMap::new);
        assertEquals(Integer.valueOf(14), map.get((byte) 7));

        final Map<Byte, Long> grouped = arrayParallel(4, (byte) 7).groupTo(b -> b, java.util.stream.Collectors.counting(), HashMap::new);
        assertEquals(Long.valueOf(1), grouped.get((byte) 7));

        final byte[] zipped = arrayParallel(4, (byte) 1).zipWith(ByteStream.of((byte) 2), ByteStream.of((byte) 3), (a, b, c) -> (byte) (a + b + c)).toArray();
        assertArrayEquals(new byte[] { 6 }, zipped);
    }

    private static ByteStream createByteStreamWithStrategy(final SplitStrategy strategy, final int threads, final boolean cancelUncompleted,
            final byte... elements) {
        return new ParallelArrayByteStream(elements, 0, elements.length, false, threads, strategy, null, cancelUncompleted, null);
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
            // flatMap: iteratorEx() failure
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "byte close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMap(b -> {
                            if (b == 1) {
                                return ByteStream.empty();
                            }

                            return new ArrayByteStream(new byte[] { b }) {
                                @Override
                                ByteIteratorEx iteratorEx() {
                                    throw new IllegalStateException("byte iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("byte close boom");
                            });
                        }));

                assertEquals("byte iteratorEx boom", thrown.getMessage());
            }

            // flatMap: cur.hasNext() failure
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "byte hasNext close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMap(b -> {
                            if (b == 1) {
                                return ByteStream.empty();
                            }

                            return ByteStream.of(new ByteIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("byte hasNext boom");
                                }

                                @Override
                                public byte nextByte() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("byte hasNext close boom");
                            });
                        }));

                assertEquals("byte hasNext boom", thrown.getMessage());
            }

            // flatMap: cur.nextByte() failure
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "byte next close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMap(b -> {
                            if (b == 1) {
                                return ByteStream.empty();
                            }

                            return ByteStream.of(new ByteIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public byte nextByte() {
                                    throw new IllegalStateException("byte next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("byte next close boom");
                            });
                        }));

                assertEquals("byte next boom", thrown.getMessage());
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt() failures
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "int close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToInt(b -> {
                            if (b == 1) {
                                return IntStream.empty();
                            }

                            return new ArrayIntStream(new int[] { b }) {
                                @Override
                                IntIteratorEx iteratorEx() {
                                    throw new IllegalStateException("int iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("int close boom");
                            });
                        }));

                assertEquals("int iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "int hasNext close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToInt(b -> {
                            if (b == 1) {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("int hasNext boom");
                                }

                                @Override
                                public int nextInt() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("int hasNext close boom");
                            });
                        }));

                assertEquals("int hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "int next close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToInt(b -> {
                            if (b == 1) {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public int nextInt() {
                                    throw new IllegalStateException("int next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("int next close boom");
                            });
                        }));

                assertEquals("int next boom", thrown.getMessage());
            }

            // flatMapToObj: iteratorEx(), hasNext(), next() failures
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "obj close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToObj(b -> {
                            if (b == 1) {
                                return Stream.<String> empty();
                            }

                            return new ArrayStream<String>(new String[] { "v" + b }) {
                                @Override
                                ObjIteratorEx<String> iteratorEx() {
                                    throw new IllegalStateException("obj iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("obj close boom");
                            });
                        }));

                assertEquals("obj iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "obj hasNext close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToObj(b -> {
                            if (b == 1) {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("obj hasNext boom");
                                }

                                @Override
                                public String next() {
                                    return null;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("obj hasNext close boom");
                            });
                        }));

                assertEquals("obj hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "obj next close boom",
                        createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).flatMapToObj(b -> {
                            if (b == 1) {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public String next() {
                                    throw new IllegalStateException("obj next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("obj next close boom");
                            });
                        }));

                assertEquals("obj next boom", thrown.getMessage());
            }
        }
    }

    @Test
    public void testFlatMapAndFlatMapArrayEarlyCloseConcurrency() {
        final byte[] input = new byte[32];
        for (int i = 0; i < input.length; i++) {
            input[i] = (byte) (i + 1);
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 5; iter++) {
                try (ByteStream s = createByteStreamWithStrategy(strategy, 4, false, input)
                        .flatMapArray(b -> new byte[] { b, (byte) (b + 1), (byte) (b + 2), (byte) (b + 3) })) {
                    final ByteIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextByte();
                }

                try (ByteStream s = createByteStreamWithStrategy(strategy, 4, false, input).flatMap(b -> ByteStream.of(b, (byte) (b + 1), (byte) (b + 2)))) {
                    final ByteIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextByte();
                }

                try (IntStream s = createByteStreamWithStrategy(strategy, 4, false, input).flatMapToInt(b -> IntStream.of(b, b + 1, b + 2))) {
                    final IntIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextInt();
                }

                try (Stream<Integer> s = createByteStreamWithStrategy(strategy, 4, false, input).flatMapToObj(b -> Stream.of((int) b, b + 1, b + 2))) {
                    final Iterator<Integer> it = s.iterator();
                    assertTrue(it.hasNext());
                    it.next();
                }
            }
        }
    }

    @Test
    public void testToMapAndGroupToRewrittenParallelPathsAndEdgeCases() {
        // 1. toMap happy path under SplitStrategy.ITERATOR
        final Map<Integer, Integer> iterMap = createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6)
                .toMap(b -> b % 2, b -> (int) b, Integer::sum, HashMap::new);
        assertEquals(9, iterMap.get(1));
        assertEquals(12, iterMap.get(0));

        // 2. toMap / groupTo merge partial results in slice order under SplitStrategy.ARRAY, so encounter order is kept for
        //    mergeFunction, LinkedHashMap key order and order-sensitive downstream collectors. 256 elements with a yield per
        //    element make the workers interleave, so handing out elements through a shared cursor (what the former boxed()
        //    delegation did whatever the split strategy) reliably breaks the orders checked here.
        final byte[] ordered = new byte[256];

        for (int i = 0; i < ordered.length; i++) {
            ordered[i] = (byte) i;
        }

        final Map<String, String> expectedOrderMap = ByteStream.of(ordered)
                .toMap(b -> b % 2 == 0 ? "even" : "odd", String::valueOf, (a, b) -> a + "," + b, HashMap::new);
        final List<Byte> expectedKeyOrder = ByteStream.of(ordered).boxed().toList();
        final Map<Integer, List<Byte>> expectedGroups = ByteStream.of(ordered).groupTo(b -> b & 3, java.util.stream.Collectors.toList(), HashMap::new);

        for (int round = 0; round < 5; round++) {
            final Map<String, String> orderMap = createByteStreamWithStrategy(SplitStrategy.ARRAY, 4, false, ordered).toMap(b -> {
                Thread.yield();
                return b % 2 == 0 ? "even" : "odd";
            }, String::valueOf, (a, b) -> a + "," + b, HashMap::new);
            assertEquals(expectedOrderMap, orderMap);

            final Map<Byte, Byte> keyOrderMap = createByteStreamWithStrategy(SplitStrategy.ARRAY, 4, false, ordered).toMap(b -> {
                Thread.yield();
                return b;
            }, b -> b, (a, b) -> a, java.util.LinkedHashMap::new);
            assertEquals(expectedKeyOrder, new ArrayList<>(keyOrderMap.keySet()));

            final Map<Integer, List<Byte>> grouped = createByteStreamWithStrategy(SplitStrategy.ARRAY, 4, false, ordered).groupTo(b -> {
                Thread.yield();
                return b & 3;
            }, java.util.stream.Collectors.toList(), HashMap::new);
            assertEquals(expectedGroups, grouped);
        }

        // 3. toMap permits null keys when mapFactory permits them, and rejects null mapFactory result
        final Map<String, Integer> nullKeyMap = arrayParallel(2, (byte) 1, (byte) 2, (byte) 3).toMap(b -> (String) null, b -> (int) b, Integer::sum,
                HashMap::new);
        assertEquals(6, nullKeyMap.get(null));

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            assertThrows(NullPointerException.class, () -> createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2).toMap(b -> b, b -> b,
                    (a, b) -> a, () -> (Map<Byte, Byte>) null));
        }

        // 4. groupTo happy path under SplitStrategy.ITERATOR
        final Map<Integer, Long> iterGrouped = createStreamWithIteratorSplitStrategy((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6)
                .groupTo(b -> b % 2, java.util.stream.Collectors.counting(), HashMap::new);
        assertEquals(3L, iterGrouped.get(0));
        assertEquals(3L, iterGrouped.get(1));

        // 5. groupTo closes source stream when downstream Collector accessor throws
        final AtomicBoolean closedOnAccessorFailure = new AtomicBoolean(false);
        final Collector<Byte, List<Byte>, List<Byte>> failingAccessorCollector = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Byte>> supplier() {
                throw new IllegalStateException("supplier accessor boom");
            }

            @Override
            public java.util.function.BiConsumer<List<Byte>, Byte> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Byte>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Byte>, List<Byte>> finisher() {
                return x -> x;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
        assertThrows(IllegalStateException.class, () -> arrayParallel(2, (byte) 1, (byte) 2, (byte) 3).onClose(() -> closedOnAccessorFailure.set(true))
                .groupTo(b -> b, failingAccessorCollector, HashMap::new));
        assertTrue(closedOnAccessorFailure.get());

        // 6. groupTo rejects null keys, handles null downstream containers, skips finisher for IDENTITY_FINISH, and applies finisher otherwise
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
            // (round 12, D1): a null key is permitted now (was NullPointerException); the stream is still closed.
            assertEquals(java.util.Collections.singletonMap(null, 3L),
                    createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2, (byte) 3).onClose(() -> closedOnNullKey.set(true))
                            .groupTo(b -> (String) null, java.util.stream.Collectors.counting(), HashMap::new));
            assertTrue(closedOnNullKey.get());

            final AtomicInteger nullSupplierCalls = new AtomicInteger(0);
            final AtomicInteger nullAccumCalls = new AtomicInteger(0);
            final Collector<Byte, Object, Object> nullContainerCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<Object> supplier() {
                    return () -> {
                        nullSupplierCalls.incrementAndGet();
                        return null;
                    };
                }

                @Override
                public java.util.function.BiConsumer<Object, Byte> accumulator() {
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
            final Map<String, Object> nullContainerMap = createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2, (byte) 3, (byte) 4)
                    .groupTo(b -> "same", nullContainerCollector, HashMap::new);
            assertTrue(nullContainerMap.containsKey("same"));
            assertNull(nullContainerMap.get("same"));
            assertEquals(4, nullAccumCalls.get());
            // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
            assertEquals(4, nullSupplierCalls.get());

            final Collector<Byte, List<Byte>, Integer> nonIdentityCollector = Collector.of(ArrayList::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            }, List::size);
            final Map<Integer, Integer> finishedMap = createByteStreamWithStrategy(strategy, 2, false, (byte) 1, (byte) 2, (byte) 3, (byte) 4)
                    .groupTo(b -> b % 2, nonIdentityCollector, HashMap::new);
            assertEquals(2, finishedMap.get(0));
            assertEquals(2, finishedMap.get(1));
        }
    }

    @Test
    public void testZipWithForwardsCancelUncompletedThreads() throws InterruptedException {
        // 2-arg zipWith
        assertByteZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ByteStream.of((byte) 10, (byte) 20), (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (byte) (a + b);
                }));

        // 3-arg zipWith
        assertByteZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ByteStream.of((byte) 10, (byte) 20),
                ByteStream.of((byte) 100, (byte) 101), (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (byte) (a + b);
                }));

        // 2-arg zipWith with defaults
        assertByteZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ByteStream.of((byte) 10, (byte) 20), (byte) 0, (byte) 0, (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (byte) (a + b);
                }));

        // 3-arg zipWith with defaults
        assertByteZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(ByteStream.of((byte) 10, (byte) 20),
                ByteStream.of((byte) 100, (byte) 101), (byte) 0, (byte) 0, (byte) 0, (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (byte) (a + b);
                }));
    }

    @FunctionalInterface
    private interface ByteZipFactory {
        ByteStream create(ByteStream source, CountDownLatch slowStarted, CountDownLatch releaseLatch, AtomicBoolean interrupted,
                CountDownLatch interruptedLatch);
    }

    private static void assertByteZipCancelsOnEarlyClose(final ByteZipFactory factory) throws InterruptedException {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final ByteStream source = createByteStreamWithStrategy(SplitStrategy.ARRAY, 2, true, (byte) 1, (byte) 2);

        try {
            try (ByteStream zipped = factory.create(source, slowStarted, releaseLatch, interrupted, interruptedLatch)) {
                final ByteIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextByte();
                assertTrue(slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
            assertTrue(interrupted.get());
        } finally {
            releaseLatch.countDown();
        }
    }

    @Test
    public void testClosePropagatesToSequentialViewAndSuppressesSecondaryException() {
        // Normal close propagation to the cached sequential() view and its close handlers
        {
            final AtomicBoolean parallelClosed = new AtomicBoolean(false);
            final AtomicBoolean seqClosed = new AtomicBoolean(false);
            final ByteStream par = createStream((byte) 1, (byte) 2, (byte) 3);
            final ByteStream seq = par.sequential();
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
            final ByteStream par = createStream((byte) 1, (byte) 2, (byte) 3);
            final ByteStream seq = par.sequential();
            seq.onClose(() -> {
                throw new IllegalArgumentException("seq close failure");
            });

            final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, par::close);
            assertEquals("seq close failure", thrown.getMessage());
        }

        // Both super.close() and seq.close() throw -> seq exception suppressed on primary
        {
            final ByteStream par = createStream((byte) 1, (byte) 2, (byte) 3);
            final ByteStream seq = par.sequential();
            par.onClose(() -> {
                throw new IllegalStateException("parallel close primary");
            });
            seq.onClose(() -> {
                throw new IllegalArgumentException("seq close secondary");
            });

            final IllegalStateException thrown = assertThrows(IllegalStateException.class, par::close);
            assertEquals("parallel close primary", thrown.getMessage());
            assertSuppressedContains(thrown, "seq close secondary");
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
        final byte[] backing = new byte[64];

        for (int i = 0; i < backing.length; i++) {
            backing[i] = (byte) (i + 1);
        }

        final byte last = backing[backing.length - 1];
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
                createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).forEach(b -> count.incrementAndGet());
                return count.get();
            });
            ops.put("toMap",
                    () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).toMap(b -> b, b -> b, (a, b) -> a, HashMap::new).size());
            ops.put("groupTo",
                    () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing)
                            .groupTo(b -> b & 1, java.util.stream.Collectors.counting(), HashMap::new)
                            .size());
            ops.put("reduce(identity)",
                    () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).reduce((byte) 0, (a, b) -> (byte) (a + b)));
            ops.put("reduce", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).reduce((a, b) -> (byte) (a + b)).get());
            ops.put("collect",
                    () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing)
                            .collect(AtomicInteger::new, (acc, b) -> acc.incrementAndGet(), (a, b) -> a.addAndGet(b.get()))
                            .get());
            ops.put("anyMatch", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).anyMatch(b -> false));
            ops.put("allMatch", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).allMatch(b -> true));
            ops.put("noneMatch", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).noneMatch(b -> false));
            ops.put("findFirst", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).findFirst(b -> b == last).get());
            ops.put("findAny", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).findAny(b -> b == last).get());
            ops.put("findLast", () -> createByteStreamWithStrategy(SplitStrategy.ITERATOR, 4, false, backing).findLast(b -> b == backing[0]).get());

            final Map<String, Object> expected = new java.util.LinkedHashMap<>();
            expected.put("forEach", backing.length);
            expected.put("toMap", backing.length);
            expected.put("groupTo", 2);
            expected.put("reduce(identity)", ByteStream.of(backing).reduce((byte) 0, (a, b) -> (byte) (a + b)));
            expected.put("reduce", ByteStream.of(backing).reduce((a, b) -> (byte) (a + b)).get());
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

    @Test
    public void testConstructorMaxThreadNumClampAndFlatMapArrayToObj() {
        try (ParallelArrayByteStream s = new ParallelArrayByteStream(new byte[] { 1, 2 }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        assertArrayEquals(new byte[] { 5, 6 }, ByteStream.of((byte) 5).parallel(4).flatMapArray(b -> new byte[] { b, (byte) (b + 1) }).toArray());

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.List<String> res = new ParallelArrayByteStream(new byte[] { 1, 2, 3, 4, 5 }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(b -> b == 2 ? null : (b == 4 ? new String[0] : new String[] { "a" + b, "b" + b }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(java.util.Arrays.asList("a1", "a3", "a5", "b1", "b3", "b5"), res);
            assertTrue(closed.get());
        }

        assertEquals(java.util.Arrays.asList("x7", "y7"),
                ByteStream.of((byte) 7).parallel(4).flatMapArrayToObj(b -> new String[] { "x" + b, "y" + b }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ByteStream.of((byte) 1, (byte) 2, (byte) 3).parallel(2).flatMapArrayToObj(b -> {
                    if (b == 2) {
                        throw new IllegalStateException("boom");
                    }
                    return new String[] { String.valueOf(b) };
                }).toList());
    }
}
