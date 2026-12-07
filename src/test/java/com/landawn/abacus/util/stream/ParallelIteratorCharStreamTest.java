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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelIteratorCharStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final char[] TEST_ARRAY = { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't', 'u', 'v',
            'w', 'x', 'y', 'z' };

    private CharStream stream;

    protected CharStream createCharStream(char... elements) {
        return CharStream.of(elements)
                .map(e -> (char) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final CharStream testStream = createCharStream('a', 'b').onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce('\0', (left, right) -> {
            if (right == 'b') {
                slowWorkerStarted.countDown();
                sleepForWorkerOverlap();
                slowWorkerFinished.set(true);
                return (char) (left + right);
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
        stream = createCharStream(TEST_ARRAY);
    }

    // ---- Sequential-fallback path: 1-thread iterator stream => canBeSequential(maxThreadNum) == true ----

    private CharStream createSingleThreadStream(char... elements) {
        return CharStream.of(elements)
                .map(e -> (char) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build());
    }

    @Test
    public void testFilter() {
        CharStream stream = createCharStream(TEST_ARRAY);
        List<Character> result = stream.filter(c -> c >= 'x').toList();
        assertEquals(3, result.size());
        assertTrue(result.contains('x'));
        assertTrue(result.contains('y'));
        assertTrue(result.contains('z'));

        CharStream emptyStream = createCharStream(new char[] {});
        List<Character> emptyResult = emptyStream.filter(c -> true).toList();
        assertEquals(0, emptyResult.size());
    }

    @Test
    public void testFilter_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b', 'c', 'd').filter(c -> c > 'b').toList();
        assertHaveSameElements(Arrays.asList('c', 'd'), result);
    }

    @Test
    public void testTakeWhile() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharPredicate predicate = c -> c < 'd';
        List<Character> result = stream.takeWhile(predicate).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
        assertTrue(result.contains('c'));
        assertFalse(result.contains('d'));
    }

    @Test
    public void testTakeWhile_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b', 'c', 'd').takeWhile(c -> c < 'c').toList();
        assertHaveSameElements(Arrays.asList('a', 'b'), result);
    }

    @Test
    public void testDropWhile() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' });
        List<Character> result = stream.dropWhile(c -> c < 'd').toList();
        assertHaveSameElements(Arrays.asList('d', 'e'), result);

        CharStream stream2 = createCharStream(new char[] { 'a', 'b', 'c' });
        List<Character> result2 = stream2.dropWhile(c -> true).toList();
        assertEquals(0, result2.size());
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b', 'c', 'd').dropWhile(c -> c < 'c').toList();
        assertHaveSameElements(Arrays.asList('c', 'd'), result);
    }

    @Test
    public void testMap() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharUnaryOperator mapper = c -> (char) (c + 1);
        List<Character> result = stream.map(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains('b'));
        assertFalse(result.contains('a'));
    }

    @Test
    public void testMap_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b', 'c').map(c -> (char) (c + 1)).toList();
        assertHaveSameElements(Arrays.asList('b', 'c', 'd'), result);
    }

    @Test
    public void testMapToInt() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        List<Integer> result = stream.mapToInt(c -> (int) c).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains((int) 'a'));
        assertTrue(result.contains((int) 'b'));
        assertTrue(result.contains((int) 'c'));
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream('a', 'b', 'c').mapToInt(c -> c - 'a').toList();
        assertHaveSameElements(Arrays.asList(0, 1, 2), result);
    }

    @Test
    public void testMapToObj() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharFunction<String> mapper = c -> String.valueOf(c).toUpperCase();
        List<String> result = stream.mapToObj(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains("A"));
        assertTrue(result.contains("Z"));
    }

    @Test
    public void testMapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream('a', 'b').mapToObj(c -> String.valueOf(c).toUpperCase()).toList();
        assertHaveSameElements(Arrays.asList("A", "B"), result);
    }

    @Test
    public void testFlatMapCharArray() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<char[]> mapper = c -> new char[] { c, (char) (c + 1) };
        List<Character> result = stream.flatMapArray(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
        assertTrue(result.contains('c'));
    }

    @Test
    public void testFlatMap() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).flatMap(c -> createCharStream(new char[] { c, Character.toUpperCase(c) }))
                .boxed()
                .toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList('a', 'A', 'b', 'B')));
    }

    @Test
    public void testFlatMap_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b').flatMap(c -> CharStream.of(c, (char) (c + 1))).toList();
        assertHaveSameElements(Arrays.asList('a', 'b', 'b', 'c'), result);
    }

    @Test
    public void testFlatmap_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b').flatMapArray(c -> new char[] { c, Character.toUpperCase(c) }).toList();
        assertHaveSameElements(Arrays.asList('a', 'A', 'b', 'B'), result);
    }

    @Test
    public void testFlatmapCollection() {
        List<Character> r = createCharStream(new char[] { 'a', 'b' }).flatmap(c -> Arrays.asList(c, Character.toUpperCase(c))).boxed().toList();
        assertHaveSameElements(Arrays.asList('a', 'A', 'b', 'B'), r);

        // empty stream
        assertEquals(0, createCharStream(new char[] {}).flatmap(c -> Arrays.asList((Character) c)).count());

        // empty / null collection
        assertEquals(0, createCharStream(new char[] { 'a' }).flatmap(c -> java.util.Collections.<Character> emptyList()).count());
        assertEquals(0, createCharStream(new char[] { 'a' }).flatmap(c -> (java.util.Collection<Character>) null).count());

        // null elements -> (char) 0
        char[] withNulls = createCharStream(new char[] { 'a' }).flatmap(c -> Arrays.asList((Character) null, 'z')).toArray();
        assertHaveSameElements(new char[] { 0, 'z' }, withNulls);
    }

    @Test
    public void testFlatmapCollection_SequentialFallback() {
        List<Character> result = createSingleThreadStream('a', 'b').flatmap(c -> Arrays.asList(c, Character.toUpperCase(c))).boxed().toList();
        assertHaveSameElements(Arrays.asList('a', 'A', 'b', 'B'), result);

        char[] withNulls = createSingleThreadStream('a').flatmap(c -> Arrays.asList((Character) null, c)).toArray();
        assertEquals(2, withNulls.length);
        assertEquals((char) 0, withNulls[0]);
        assertEquals('a', withNulls[1]);
    }

    @Test
    public void testFlatMapToInt() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        List<Integer> result = stream.flatMapToInt(c -> IntStream.of(c, c + 1)).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains((int) 'a'));
        assertTrue(result.contains('a' + 1));
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createSingleThreadStream('a', 'b').flatMapToInt(c -> IntStream.of((int) c)).toList();
        assertHaveSameElements(Arrays.asList((int) 'a', (int) 'b'), result);
    }

    @Test
    public void testFlatMapToObjStream() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<Stream<String>> mapper = c -> Stream.of(String.valueOf(c), String.valueOf((char) (c + 1)));
        List<String> result = stream.flatMapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("a"));
        assertTrue(result.contains("b"));
        assertTrue(result.contains("c"));
    }

    @Test
    public void testFlatMapToObj_largeArray() {
        List<String> result = createCharStream(TEST_ARRAY).flatMapToObj(c -> Stream.of(new String[] { String.valueOf(c) })).toList();
        assertEquals(26, result.size());
        assertTrue(result.contains("a"));
        assertTrue(result.contains("z"));
    }

    @Test
    public void testFlatmapToObj_largeArray() {
        List<String> result = createCharStream(TEST_ARRAY).flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf((char) (c + 1)))).toList();
        assertEquals(52, result.size());
    }

    @Test
    public void testFlatMapToObj() {
        List<String> result = createCharStream(new char[] { 'x', 'y' })
                .flatMapToObj(c -> Stream.of(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("x", "X", "y", "Y")));
    }

    @Test
    public void testFlatmapToObj() {
        List<String> result = createCharStream(new char[] { 'a', 'b' })
                .flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("a", "A", "b", "B")));
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream('a', 'b').flatMapToObj(c -> Stream.of(String.valueOf(c))).toList();
        assertHaveSameElements(Arrays.asList("a", "b"), result);
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createSingleThreadStream('a', 'b').flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertHaveSameElements(Arrays.asList("a", "A", "b", "B"), result);
    }

    @Test
    public void testOnEach_ParallelPath_Iterator() {
        AtomicInteger count = new AtomicInteger(0);
        long total = createCharStream(TEST_ARRAY).peek(c -> count.incrementAndGet()).count();
        assertEquals(TEST_ARRAY.length, total);
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testOnEach() {
        CharStream stream = createCharStream(TEST_ARRAY);
        List<Character> consumed = new ArrayList<>();
        CharConsumer action = it -> {
            synchronized (consumed) {
                consumed.add(it);
            }
        };
        stream.peek(action).forEach(c -> {
        });
        assertEquals(TEST_ARRAY.length, consumed.size());

        assertHaveSameElements(N.toList(TEST_ARRAY), consumed);
    }

    @Test
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream('a', 'b', 'c').peek(c -> count.incrementAndGet()).count();
        assertEquals(3, count.get());
    }

    @Test
    public void testForEach_ParallelPath_Iterator() {
        AtomicInteger count = new AtomicInteger(0);
        createCharStream(TEST_ARRAY).forEach(c -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createSingleThreadStream('a', 'b', 'c').forEach(c -> count.incrementAndGet());
        assertEquals(3, count.get());
    }

    @Test
    public void testForEachWithException() {
        CharStream stream = createCharStream(TEST_ARRAY);
        AtomicInteger count = new AtomicInteger(0);
        assertThrows(RuntimeException.class, () -> {
            stream.forEach(c -> {
                if (count.incrementAndGet() > 5) {
                    throw new RuntimeException("Test Exception");
                }
            });
        });
    }

    @Test
    public void testToMapWithMergeFunction() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c, (v1, v2) -> v1 + v2);
        assertEquals(2, result.size());
        assertEquals(97 + 97, (int) result.get("a"));
        assertEquals(98, (int) result.get("b"));
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, Integer> result = createSingleThreadStream('a', 'b').toMap(c -> String.valueOf(c), c -> (int) c, (v1, v2) -> v1, ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals((int) 'a', (int) result.get("a"));
    }

    @Test
    public void testGroupTo() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'a', 'c', 'b' });
        Map<String, List<Character>> result = stream.groupTo(c -> String.valueOf(c), Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals(List.of('a', 'a'), result.get("a"));
        assertEquals(List.of('b', 'b'), result.get("b"));
        assertEquals(List.of('c'), result.get("c"));
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Character>> result = createSingleThreadStream('a', 'b', 'c', 'd').groupTo(c -> c < 'c', Collectors.toList(), ConcurrentHashMap::new);
        assertEquals(2, result.size());
        assertEquals(2, result.get(true).size());
        assertEquals(2, result.get(false).size());
    }

    @Test
    public void testReduceWithIdentity() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        CharBinaryOperator op = (c1, c2) -> (char) (c1 + c2 - 'a');
        char result = stream.reduce('a', op);
        assertEquals('d', result);

        CharStream emptyStream = createCharStream(new char[] {});
        char emptyResult = emptyStream.reduce((char) 0, (a, b) -> (char) (a + b));
        assertEquals((char) 0, emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        OptionalChar result = stream.reduce((c1, c2) -> (char) (c1 + c2 - 'a'));
        assertTrue(result.isPresent());

        CharStream emptyStream = createCharStream(new char[] {});
        OptionalChar emptyResult = emptyStream.reduce((c1, c2) -> (char) (c1 + c2));
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_parallelWithLargeArray() {
        // Just ensure reduce works with parallel execution
        OptionalChar opt = createCharStream(TEST_ARRAY).reduce((a, b) -> (char) Math.max(a, b));
        assertTrue(opt.isPresent());
        assertEquals('z', opt.get());
    }

    @Test
    public void testReduce_withIdentityParallel() {
        char result = createCharStream(new char[] { 'a', 'b', 'c' }).reduce('a', (a, b) -> (char) Math.max(a, b));
        assertEquals('c', result);
    }

    @Test
    public void testReduce_emptyStreamParallel() {
        // With max operator, identity 'a' accumulated across threads: max('a','a') = 'a'
        char result = createCharStream(new char[0]).reduce('a', (a, b) -> (char) Math.max(a, b));
        assertEquals('a', result);

        OptionalChar opt = createCharStream(new char[0]).reduce((a, b) -> (char) Math.max(a, b));
        assertFalse(opt.isPresent());
    }

    @Test
    public void testConstructor_withDefaultValues() {
        CharStream stream = CharStream.of('a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't').parallel();
        OptionalChar opt = stream.reduce((a, b) -> (char) Math.max(a, b));
        assertTrue(opt.isPresent());
        assertEquals('t', opt.get());
    }

    // Covers delayed-match ordering for iterator-backed terminal operations.
    @Test
    public void testReduceAndFindOperations_DelayedMatchOrdering() {
        assertEquals('o', createCharStream('e', 'b', 'd', 'i', 'k', 'o').reduce('a', (left, right) -> (char) Math.max(left, right)));

        OptionalChar reduced = createCharStream('e', 'b', 'd', 'i', 'k', 'o').reduce((left, right) -> (char) Math.max(left, right));
        assertTrue(reduced.isPresent());
        assertEquals('o', reduced.get());

        OptionalChar firstMatch = createCharStream('e', 'b', 'd', 'i', 'k', 'o').findFirst(c -> {
            if (c == 'e') {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException ex) {
                    throw new RuntimeException(ex);
                }
            }

            return c == 'e' || c == 'i' || c == 'o';
        });
        assertTrue(firstMatch.isPresent());
        assertEquals('e', firstMatch.get());

        OptionalChar anyMatch = createCharStream('e', 'b', 'd', 'i', 'k', 'o').findAny(c -> c == 'e' || c == 'i' || c == 'o');
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 'e' || anyMatch.get() == 'i' || anyMatch.get() == 'o');

        OptionalChar lastMatch = createCharStream('e', 'b', 'd', 'i', 'k', 'o').findLast(c -> {
            if (c == 'o') {
                try {
                    Thread.sleep(10L);
                } catch (InterruptedException ex) {
                    throw new RuntimeException(ex);
                }
            }

            return c == 'e' || c == 'i' || c == 'o';
        });
        assertTrue(lastMatch.isPresent());
        assertEquals('o', lastMatch.get());
    }

    @Test
    public void testCollect() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        StringBuilder sb = stream.collect(StringBuilder::new, StringBuilder::append, StringBuilder::append);
        assertHaveSameElements("abc".toCharArray(), sb.toString().toCharArray());
    }

    @Test
    public void testCollect_SequentialFallback() {
        StringBuilder sb = createSingleThreadStream('a', 'b', 'c').collect(StringBuilder::new, StringBuilder::append, StringBuilder::append);
        assertEquals(3, sb.length());
        assertTrue(sb.toString().contains("a"));
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createCharStream(TEST_ARRAY).anyMatch(c -> c == 'z'));
        assertFalse(createCharStream(TEST_ARRAY).anyMatch(c -> c == '1'));
        assertFalse(createCharStream(new char[] {}).anyMatch(c -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream('a', 'b', 'c').anyMatch(c -> c == 'c'));
        assertFalse(createSingleThreadStream('a', 'b', 'c').anyMatch(c -> c == 'z'));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createCharStream(TEST_ARRAY).allMatch(c -> c >= 'a' && c <= 'z'));
        assertFalse(createCharStream(TEST_ARRAY).allMatch(c -> c < 'z'));
        assertTrue(createCharStream(new char[] {}).allMatch(c -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream('a', 'b', 'c').allMatch(c -> c >= 'a' && c <= 'z'));
        assertFalse(createSingleThreadStream('a', 'B', 'c').allMatch(c -> c >= 'a' && c <= 'z'));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createCharStream(TEST_ARRAY).noneMatch(c -> c == '1'));
        assertFalse(createCharStream(TEST_ARRAY).noneMatch(c -> c == 'a'));
        assertTrue(createCharStream(new char[] {}).noneMatch(c -> true));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createSingleThreadStream('a', 'b', 'c').noneMatch(c -> c == 'z'));
        assertFalse(createSingleThreadStream('a', 'b', 'c').noneMatch(c -> c == 'a'));
    }

    @Test
    public void testFindFirst() {
        CharStream stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar result = stream.findFirst(c -> c == 'a');
        assertTrue(result.isPresent());
        assertEquals('a', result.get());

        stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar notFound = stream.findFirst(c -> c == 'x');
        assertFalse(notFound.isPresent());

        OptionalChar empty = createCharStream(new char[] {}).findFirst(c -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindFirst_SequentialFallback() {
        OptionalChar found = createSingleThreadStream('a', 'b', 'c').findFirst(c -> c == 'b');
        assertTrue(found.isPresent());
        assertEquals('b', found.get());

        OptionalChar notFound = createSingleThreadStream('a', 'b', 'c').findFirst(c -> c == 'z');
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindAny() {
        CharStream stream = createCharStream(TEST_ARRAY);
        OptionalChar result = stream.findAny(c -> c == 'm');
        assertTrue(result.isPresent());
        assertEquals('m', result.get());

        CharStream stream2 = createCharStream(TEST_ARRAY);
        OptionalChar notFound = stream2.findAny(c -> c == '1');
        assertFalse(notFound.isPresent());

        OptionalChar empty = createCharStream(new char[] {}).findAny(c -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindAny_SequentialFallback() {
        OptionalChar found = createSingleThreadStream('a', 'b', 'c').findAny(c -> c == 'b');
        assertTrue(found.isPresent());

        OptionalChar notFound = createSingleThreadStream('a', 'b', 'c').findAny(c -> c == 'z');
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindLast() {
        CharStream stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar result = stream.findLast(c -> c == 'a');
        assertTrue(result.isPresent());
        assertEquals('a', result.get());

        stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar notFound = stream.findLast(c -> c == 'x');
        assertFalse(notFound.isPresent());

        OptionalChar empty = createCharStream(new char[] {}).findLast(c -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindLast_SequentialFallback() {
        OptionalChar found = createSingleThreadStream('a', 'b', 'a', 'c').findLast(c -> c == 'a');
        assertTrue(found.isPresent());
        assertEquals('a', found.get());

        OptionalChar notFound = createSingleThreadStream('a', 'b', 'c').findLast(c -> c == 'z');
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testZipWithTwoStreams() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream streamB = CharStream.of('x', 'y', 'z');
        List<Character> result = streamA.zipWith(streamB, (c1, c2) -> (char) (c1 + c2 - 'a')).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testZipWithTwoStreamsWithDefaultValues() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream streamB = CharStream.of('x');
        char defaultA = '*';
        char defaultB = '#';
        List<Character> result = streamA.zipWith(streamB, defaultA, defaultB, (c1, c2) -> (char) (c1 + c2 - 'a')).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testZipWithTernaryOperator() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b' });
        CharStream streamB = CharStream.of('x', 'y');
        CharStream streamC = CharStream.of('1', '2');
        CharTernaryOperator zipper = (c1, c2, c3) -> (char) (c1 + c2 + c3 - 2 * 'a');
        List<Character> result = streamA.zipWith(streamB, streamC, zipper).sorted().toList();
        assertEquals(2, result.size());
        assertEquals((char) ('a' + 'x' + '1' - 2 * 'a'), result.get(0));
        assertEquals((char) ('b' + 'y' + '2' - 2 * 'a'), result.get(1));
    }

    @Test
    public void testZipWithTernaryOperatorWithNoneValues() {
        CharStream streamA = createCharStream(new char[] { 'a' });
        CharStream streamB = CharStream.of('x', 'y');
        CharStream streamC = CharStream.of('1', '2', '3');
        char valA = '*';
        char valB = '#';
        char valC = '@';
        CharTernaryOperator zipper = (c1, c2, c3) -> {
            return (char) (c1 + c2 + c3 - 2 * 'a');
        };
        List<Character> result = streamA.zipWith(streamB, streamC, valA, valB, valC, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertHaveSameElements(List.of((char) ('a' + 'x' + '1' - 2 * 'a'), (char) ('*' + 'y' + '2' - 2 * 'a'), (char) ('*' + '#' + '3' - 2 * 'a')), result);
    }

    @Test
    public void testZipWithDefaultValues_SequentialFallback() {
        List<Character> result = CharStream.of('a', 'b')
                .map(e -> (char) (e + 0))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .zipWith(CharStream.of('x'), '0', '?', (a, b) -> b == '?' ? a : b)
                .toList();

        assertEquals(Arrays.asList('x', 'b'), result);
    }

    @Test
    public void testIsParallel() {
        CharStream stream = createCharStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
        stream.close();
    }

    @Test
    public void testSequential() {
        CharStream parallelStream = createCharStream(TEST_ARRAY);
        CharStream sequentialStream = parallelStream.sequential();
        assertFalse(sequentialStream.isParallel());
        List<Character> result = sequentialStream.toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertArrayEquals(TEST_ARRAY, result.stream().map(Object::toString).collect(Collectors.joining()).toCharArray());
        parallelStream.close();
        sequentialStream.close();
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelIteratorCharStream) createCharStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ITERATOR, ((ParallelIteratorCharStream) createCharStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelIteratorCharStream) createCharStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testOnCloseMultipleHandlers() {
        CharStream stream = createCharStream(TEST_ARRAY);
        AtomicInteger closedCount = new AtomicInteger(0);
        Runnable handler1 = () -> closedCount.incrementAndGet();
        Runnable handler2 = () -> closedCount.incrementAndGet();

        CharStream newStream = stream.onClose(handler1).onClose(handler2);
        assertEquals(0, closedCount.get());
        newStream.close();
        assertEquals(2, closedCount.get());
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final CharStream source = CharStream.of(com.landawn.abacus.util.CharIterator.of(new char[] { 1, 2, 3 })).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    // ---- perf review 2026-09-26 G103 begin ----
    private static ParallelIteratorCharStream g103Parallel(final char... values) {
        return new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(values), false, 4, null, null, false, null);
    }

    private static char[] g103Values(final int size) {
        final char[] values = new char[size];

        for (int i = 0; i < size; i++) {
            values[i] = (char) i;
        }

        return values;
    }

    // G103-01: findFirst must keep the lowest-index match while several workers race over the shared iterator
    @Test
    public void testFindFirst_lowestIndexMatchAmongRacingWorkers() {
        final char[] values = g103Values(3000);
        final char threshold = values[1000];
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
        final char[] values = g103Values(3000);
        final char threshold = values[1000];
        final char upper = values[10];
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
        final char[] values = g103Values(3000);
        final char failAt = values[1500];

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
        final char[] source = new char[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (char) ('a' + i % 26);
        }

        final com.landawn.abacus.util.function.CharFunction<char[]> mapper = v -> {
            switch (((int) v) % 4) {
                case 0:
                    return null;
                case 1:
                    return new char[0];
                case 2:
                    return new char[] { v };
                default:
                    return new char[] { v, (char) (v + 100), (char) -1 };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final char[] expected = CharStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);
            assertEquals(from == 0 ? 37 : 29, expected.length);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final char[] actual = new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(source, from, to), false, threads, strategy,
                            null, false, null).flatMapArray(mapper).toArray();
                    Arrays.sort(actual);
                    org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        final char[] four = { source[0], source[1], source[2], source[3] };
        assertEquals(0,
                new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> ((int) v) % 2 == 0 ? null : new char[0])
                        .count());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { (char) 7, (char) 7, (char) 7, (char) 7 },
                new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(four), false, 4, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> new char[] { (char) 7 })
                        .toArray());

        final RuntimeException failure = new IllegalStateException("G120 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(source), false, 3, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapArray(v -> {
                            if (v == source[10]) {
                                throw failure;
                            }

                            return new char[] { v };
                        })
                        .toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G120 end ----

    private static CharStream par(final int threads, final char... chars) {
        return new ParallelIteratorCharStream(CharIteratorEx.of(chars), false, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static char[] sortedArray(final CharStream s) {
        final char[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    @Test
    public void testTakeWhileAllMatching() {
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, sortedArray(par(3, 'a', 'b', 'c', 'd').takeWhile(c -> true)));
    }

    @Test
    public void testReduceSingleThread() {
        assertEquals((char) ('a' + 2), par(1, 'a', (char) 1, (char) 1).reduce((char) 0, (x, y) -> (char) (x + y)));
        assertEquals((char) ('a' + 2), par(1, 'a', (char) 1, (char) 1).reduce((x, y) -> (char) (x + y)).get());
    }

    @Test
    public void testZipWithSingleThread() {
        assertArrayEquals(new char[] { 'b', 'd' }, par(1, 'a', 'b').zipWith(CharStream.of((char) 1, (char) 2), (x, y) -> (char) (x + y)).toArray());
        assertArrayEquals(new char[] { 'c', 'e' },
                par(1, 'a', 'b').zipWith(CharStream.of((char) 1, (char) 2), CharStream.of((char) 1, (char) 1), (x, y, z) -> (char) (x + y + z)).toArray());
        assertArrayEquals(new char[] { 'b', 'z' },
                par(1, 'a', 'b').zipWith(CharStream.of((char) 1), CharStream.of((char) 0), 'x', (char) 24, (char) 0, (x, y, z) -> (char) (x + y + z))
                        .toArray());
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final char[] source = new char[40];
        for (int i = 0; i < source.length; i++) {
            source[i] = (char) ('a' + (i % 26));
        }

        for (int round = 0; round < 20; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final CharStream s = new ParallelIteratorCharStream(com.landawn.abacus.util.CharIterator.of(source), false, 4, SplitStrategy.ITERATOR, null, true,
                    null).onClose(() -> closed.set(true)).flatMapArray(v -> {
                        final char[] arr = new char[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });

            final com.landawn.abacus.util.CharIterator iter = s.iterator();
            assertTrue(iter.hasNext());
            iter.nextChar();
            s.close();

            while (iter.hasNext()) {
                iter.nextChar();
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
                () -> new ParallelIteratorCharStream((CharIterator) null, false, 2, SplitStrategy.ITERATOR, null, false, nullIteratorHandlers));
        assertEquals(1, ctorClosed.get());

        final Deque<StreamBase.LocalRunnable> negativeThreadHandlers = new StreamBase.LocalArrayDeque<>(1);
        negativeThreadHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorCharStream(CharIterator.of('a', 'b'), false, -1, SplitStrategy.ITERATOR, null, false, negativeThreadHandlers));
        assertEquals(2, ctorClosed.get());

        final CharStream closedSource = CharStream.of('a', 'b');
        closedSource.close();
        final Deque<StreamBase.LocalRunnable> closedSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        closedSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalStateException.class,
                () -> new ParallelIteratorCharStream(closedSource, false, 2, SplitStrategy.ITERATOR, null, false, closedSourceHandlers));
        assertEquals(3, ctorClosed.get());

        final Stream<Character> closedBoxedSource = Stream.of('a', 'b');
        closedBoxedSource.close();
        final Deque<StreamBase.LocalRunnable> closedBoxedSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        closedBoxedSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalStateException.class,
                () -> new ParallelIteratorCharStream(closedBoxedSource, false, 2, SplitStrategy.ITERATOR, null, false, closedBoxedSourceHandlers));
        assertEquals(4, ctorClosed.get());

        // Negative maxThreadNum with a stream source: the handlers run and the (still open) source stream is closed too.
        final AtomicBoolean sourceClosed = new AtomicBoolean(false);
        final CharStream openSource = CharStream.of('a', 'b').onClose(() -> sourceClosed.set(true));
        final Deque<StreamBase.LocalRunnable> openSourceHandlers = new StreamBase.LocalArrayDeque<>(1);
        openSourceHandlers.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorCharStream(openSource, false, -1, SplitStrategy.ITERATOR, null, false, openSourceHandlers));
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
                final IllegalStateException primary = new IllegalStateException("char flatMap boom mode=" + mode);
                final CharStream outer = new ParallelIteratorCharStream(CharIterator.of('a', 'b'), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMap(v -> {
                            if (v != 'a') {
                                return CharStream.empty();
                            }

                            final CharStream child;
                            if (mode == 0) {
                                child = new IteratorCharStream(CharIterator.of('x')) {
                                    @Override
                                    CharIteratorEx iteratorEx() {
                                        throw primary;
                                    }
                                };
                            } else {
                                child = CharStream.of(new CharIterator() {
                                    @Override
                                    public boolean hasNext() {
                                        if (mode == 1) {
                                            throw primary;
                                        }
                                        return true;
                                    }

                                    @Override
                                    public char nextChar() {
                                        throw primary;
                                    }
                                });
                            }

                            return child.onClose(() -> innerClosed.set(true));
                        });

                assertMappedStreamClosedOnFailure("flatMap mode=" + mode, primary, innerClosed, () -> {
                    final CharIterator it = outer.iterator();
                    while (it.hasNext()) {
                        it.nextChar();
                    }
                }, outer::close);
            }

            {
                final AtomicBoolean innerClosed = new AtomicBoolean(false);
                final IllegalStateException primary = new IllegalStateException("char flatMapToInt boom mode=" + mode);
                final IntStream outer = new ParallelIteratorCharStream(CharIterator.of('a', 'b'), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToInt(v -> {
                            if (v != 'a') {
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
                final IllegalStateException primary = new IllegalStateException("char flatMapToObj boom mode=" + mode);
                final Stream<String> outer = new ParallelIteratorCharStream(CharIterator.of('a', 'b'), false, 2, SplitStrategy.ITERATOR, null, false, null)
                        .flatMapToObj(v -> {
                            if (v != 'a') {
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
        final CharStream par = CharStream.of(CharIterator.of('a', 'b', 'c', 'd')).parallel(2).onClose(() -> parallelHandler.set(true));
        final CharStream seq = par.sequential().onClose(() -> sequentialHandler.set(true));

        assertEquals(4L, par.count());
        assertTrue(parallelHandler.get());
        assertTrue(sequentialHandler.get(), "A handler registered on the sequential() view must run when the parallel stream is closed");
        assertThrows(IllegalStateException.class, seq::count);

        final CharStream par2 = CharStream.of(CharIterator.of('a', 'b', 'c')).parallel(2);
        final CharStream seq2 = par2.sequential();
        par2.close();
        assertThrows(IllegalStateException.class, seq2::count, "The sequential() view must be closed together with the parallel stream");
    }

    @Test
    public void testToMapParallelErrorPathsAndCheckedExceptions() {
        final AtomicBoolean closedOnKeyEx = new AtomicBoolean(false);
        final Throwables.CharFunction<String, IOException> failingKeyMapper = v -> {
            if (v == 'c') {
                throw new IOException("key io failure");
            }
            return "k" + v;
        };
        final IOException keyEx = assertThrows(IOException.class, () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnKeyEx.set(true))
                .toMap(failingKeyMapper, v -> (int) v, Integer::sum, HashMap::new));
        assertEquals("key io failure", keyEx.getMessage());
        assertTrue(closedOnKeyEx.get());

        final AtomicBoolean closedOnValueEx = new AtomicBoolean(false);
        final Throwables.CharFunction<Integer, IOException> failingValueMapper = v -> {
            if (v == 'b') {
                throw new IOException("value io failure");
            }
            return (int) v;
        };
        final IOException valueEx = assertThrows(IOException.class, () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnValueEx.set(true))
                .toMap(v -> "k" + v, failingValueMapper, Integer::sum, HashMap::new));
        assertEquals("value io failure", valueEx.getMessage());
        assertTrue(closedOnValueEx.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnNullMap.set(true))
                .toMap(v -> "k" + v, v -> (int) v, Integer::sum, () -> (HashMap<String, Integer>) null));
        assertTrue(closedOnNullMap.get());
    }

    @Test
    public void testGroupToParallelErrorPaths() {
        final AtomicBoolean closedOnAccessor = new AtomicBoolean(false);
        final Collector<Character, Object, Object> throwingCollector = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                throw new IllegalStateException("supplier accessor failure");
            }

            @Override
            public BiConsumer<Object, Character> accumulator() {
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
                () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnAccessor.set(true)).groupTo(v -> "k" + v, throwingCollector, HashMap::new));
        assertEquals("supplier accessor failure", accessorEx.getMessage());
        assertTrue(closedOnAccessor.get());

        final AtomicBoolean closedOnNullMap = new AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnNullMap.set(true))
                .groupTo(v -> "k" + v, Collectors.toList(), () -> (HashMap<String, List<Character>>) null));
        assertTrue(closedOnNullMap.get());

        final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
        // (round 12, D1): a null key is permitted now (was NullPointerException); the source stream is still closed.
        final Map<String, List<Character>> nullKeyGroups = createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnNullKey.set(true))
                .groupTo(v -> v == 'b' ? null : "k" + v, Collectors.toList(), HashMap::new);
        assertEquals(Arrays.asList('b'), nullKeyGroups.get(null));
        assertEquals(4, nullKeyGroups.size());
        assertTrue(closedOnNullKey.get());

        final AtomicBoolean closedOnCheckedEx = new AtomicBoolean(false);
        final Throwables.CharFunction<String, IOException> checkedKeyMapper = v -> {
            if (v == 'c') {
                throw new IOException("groupTo key io failure");
            }
            return "k" + v;
        };
        final IOException checkedEx = assertThrows(IOException.class, () -> createCharStream('a', 'b', 'c', 'd').onClose(() -> closedOnCheckedEx.set(true))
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

        final CharStream a = new ParallelIteratorCharStream(CharIterator.of('a', 'b'), false, 2, SplitStrategy.ITERATOR, null, true, null);
        final CharStream zipped;

        if (overload == 0) {
            zipped = a.zipWith(CharStream.of('k', 'l'), (x, y) -> blockOnSecondChar(x, (char) (x + y), workerBlocked, release, workerInterrupted));
        } else if (overload == 1) {
            zipped = a.zipWith(CharStream.of('k', 'l'), CharStream.of('u', 'v'),
                    (x, y, z) -> blockOnSecondChar(x, (char) (x + y + z), workerBlocked, release, workerInterrupted));
        } else if (overload == 2) {
            zipped = a.zipWith(CharStream.of('k'), '0', '9', (x, y) -> blockOnSecondChar(x, (char) (x + y), workerBlocked, release, workerInterrupted));
        } else {
            zipped = a.zipWith(CharStream.of('k'), CharStream.of('u'), '0', '9', '8',
                    (x, y, z) -> blockOnSecondChar(x, (char) (x + y + z), workerBlocked, release, workerInterrupted));
        }

        try {
            final CharIterator iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.nextChar();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker (overload " + overload + ")");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close (overload " + overload + ")");
        } finally {
            release.countDown();
            zipped.close();
        }
    }

    private static char blockOnSecondChar(final char x, final char result, final CountDownLatch workerBlocked, final CountDownLatch release,
            final CountDownLatch workerInterrupted) {
        if (x == 'b') {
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
        final java.util.List<String> res = CharStream.of(CharIterator.of('a', 'b', 'c', 'd'))
                .onClose(() -> closed.set(true))
                .parallel(3)
                .flatMapArrayToObj(c -> c == 'b' ? null : (c == 'c' ? new String[0] : new String[] { "1" + c, "2" + c }))
                .toList();
        java.util.Collections.sort(res);
        assertEquals(java.util.Arrays.asList("1a", "1d", "2a", "2d"), res);
        assertTrue(closed.get());

        final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger();
        // Review 2026-11-28: the mapper fails exactly once, so the other workers stop only because that failure stops them;
        // a broken stop would drain the bounded source (1,000,000 mapper calls) instead of returning promptly.
        final java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger callsAfterFailure = new java.util.concurrent.atomic.AtomicInteger();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> CharStream.generate(() -> (char) ('a' + (seq.incrementAndGet() % 26))).limit(1_000_000).parallel(3).flatMapArrayToObj(c -> {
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
