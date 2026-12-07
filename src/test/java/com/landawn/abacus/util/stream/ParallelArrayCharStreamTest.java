package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.CharToIntFunction;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelArrayCharStreamTest extends TestBase {

    private static final int testMaxThreadNum = 4;
    private static final char[] TEST_ARRAY = { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't', 'u', 'v',
            'w', 'x', 'y', 'z' };

    private CharStream stream;

    protected CharStream createCharStream(char... elements) {
        return CharStream.of(elements).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
    }

    protected CharStream createIteratorSplitStrategyCharStream(char... elements) {
        return new ParallelArrayCharStream(elements, 0, elements.length, false, testMaxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
    }

    @BeforeEach
    public void setUp() {
        stream = createCharStream(TEST_ARRAY);
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final CharStream testStream = createCharStream('a', 'b').onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce((char) 0, (left, right) -> {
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

    // Covers the iterator-based terminal-operation branch in ParallelArrayCharStream.
    @Test
    public void testReduceAndFindMethods_IteratorSplitStrategy() {
        assertEquals('e', createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').reduce((left, right) -> (char) Math.max(left, right)).get());

        OptionalChar reduced = createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').reduce((left, right) -> (char) Math.max(left, right));
        assertTrue(reduced.isPresent());
        assertEquals('e', reduced.get());

        OptionalChar firstVowel = createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').findFirst(c -> c == 'a' || c == 'e');
        assertTrue(firstVowel.isPresent());
        assertEquals('a', firstVowel.get());

        OptionalChar anyVowel = createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').findAny(c -> c == 'a' || c == 'e');
        assertTrue(anyVowel.isPresent());
        assertTrue(anyVowel.get() == 'a' || anyVowel.get() == 'e');

        OptionalChar lastVowel = createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').findLast(c -> c == 'a' || c == 'e');
        assertTrue(lastVowel.isPresent());
        assertEquals('e', lastVowel.get());

        OptionalChar notFound = createIteratorSplitStrategyCharStream('d', 'b', 'a', 'c', 'e').findAny(c -> c == 'z');
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFilter() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharPredicate predicate = c -> c > 'm';
        List<Character> result = stream.filter(predicate).toList();
        assertEquals(13, result.size());
        assertTrue(result.contains('n'));
        assertFalse(result.contains('a'));
    }

    @Test
    public void testLargeArrays() {
        char[] largeArray = new char[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = (char) ('a' + (i % 26));
        }

        CharStream largeStream = createCharStream(largeArray);
        assertEquals(1000, largeStream.count());

        largeStream = createCharStream(largeArray);
        long aCount = largeStream.filter(c -> c == 'a').count();
        assertTrue(aCount > 0);
    }

    @Test
    public void testEdgeCases() {
        CharStream emptyStream = createCharStream(new char[0]);
        assertEquals(0, emptyStream.count());

        CharStream singleStream = createCharStream(new char[] { 'z' });
        assertEquals('z', singleStream.first().get());

        CharStream mixedStream = createCharStream(new char[] { 'A', 'z', '0', '9' });
        long digitCount = mixedStream.filter(Character::isDigit).count();
        assertEquals(2, digitCount);
    }

    // ---- Sequential-fallback path tests (single-element array => canBeSequential == true) ----

    /** Single-element triggers canBeSequential path in filter. */
    @Test
    public void testFilter_SequentialFallback() {
        List<Character> result = createCharStream(new char[] { 'm' }).filter(c -> c == 'm').toList();
        assertEquals(1, result.size());
        assertEquals('m', result.get(0));

        List<Character> empty = createCharStream(new char[] { 'm' }).filter(c -> c == 'z').toList();
        assertEquals(0, empty.size());
    }

    @Test
    public void testStreamStateAfterOperations() {
        CharStream s = createCharStream(TEST_ARRAY);
        s.count();

        assertThrows(IllegalStateException.class, () -> {
            s.filter(c -> c > 'm').count();
        });
    }

    @Test
    public void testExceptionHandling() {
        assertThrows(RuntimeException.class, () -> {
            createCharStream(TEST_ARRAY).filter(c -> {
                if (c == 'e') {
                    throw new RuntimeException("Test exception in filter");
                }
                return true;
            }).count();
        });

        assertThrows(RuntimeException.class, () -> {
            createCharStream(TEST_ARRAY).map(c -> {
                if (c == 'g') {
                    throw new RuntimeException("Test exception in map");
                }
                return c;
            }).toArray();
        });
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
        List<Character> result = createCharStream(new char[] { 'a' }).takeWhile(c -> c < 'z').toList();
        assertEquals(1, result.size());
        assertEquals('a', result.get(0));
    }

    @Test
    public void testDropWhile() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharPredicate predicate = c -> c < 'd';
        List<Character> result = stream.dropWhile(predicate).toList();
        assertEquals(TEST_ARRAY.length - 3, result.size());
        assertTrue(result.contains('d'));
        assertFalse(result.contains('c'));
    }

    @Test
    public void testDropWhile_SequentialFallback() {
        List<Character> result = createCharStream(new char[] { 'a' }).dropWhile(c -> c < 'z').toList();
        assertEquals(0, result.size());

        List<Character> result2 = createCharStream(new char[] { 'z' }).dropWhile(c -> c < 'a').toList();
        assertEquals(1, result2.size());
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
        List<Character> result = createCharStream(new char[] { 'a' }).map(c -> (char) (c + 1)).toList();
        assertEquals(1, result.size());
        assertEquals('b', result.get(0));
    }

    @Test
    public void testMapToInt() {
        CharStream stream = createCharStream(TEST_ARRAY);
        CharToIntFunction mapper = c -> c - 'a';
        List<Integer> result = stream.mapToInt(mapper).toList();
        assertEquals(TEST_ARRAY.length, result.size());
        assertTrue(result.contains(0));
        assertTrue(result.contains(25));
    }

    @Test
    public void testMapToInt_SequentialFallback() {
        List<Integer> result = createCharStream(new char[] { 'a' }).mapToInt(c -> c - 'a').toList();
        assertEquals(1, result.size());
        assertEquals(0, result.get(0));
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
        List<String> result = createCharStream(new char[] { 'a' }).mapToObj(c -> String.valueOf(c).toUpperCase()).toList();
        assertEquals(1, result.size());
        assertEquals("A", result.get(0));
    }

    @Test
    public void testFlatMapCharStream() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<CharStream> mapper = c -> CharStream.of(c, (char) (c + 1));
        List<Character> result = stream.flatMap(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
        assertTrue(result.contains('c'));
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
    public void testFlatMap_SequentialFallback() {
        List<Character> result = createCharStream(new char[] { 'a' }).flatMap(c -> CharStream.of(c, (char) (c + 1))).toList();
        assertEquals(2, result.size());
        assertTrue(result.contains('a'));
        assertTrue(result.contains('b'));
    }

    @Test
    public void testFlatmap_SequentialFallback() {
        List<Character> result = createCharStream(new char[] { 'a' }).flatMapArray(c -> new char[] { c, (char) (c + 1) }).toList();
        assertEquals(2, result.size());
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
    public void testFlatmapCharArray() {
        List<Character> result = createCharStream(new char[] { 'a', 'b' }).flatMapArray(c -> new char[] { c, Character.toUpperCase(c) }).boxed().toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList('a', 'A', 'b', 'B')));
    }

    // Tests covering parallel code paths with large array (26 elements forces parallel path)

    @Test
    public void testFlatMap_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatMap(c -> CharStream.of(c, Character.toUpperCase(c))).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmap_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatMapArray(c -> new char[] { c, Character.toUpperCase(c) }).count();
        assertEquals(52, count);
    }

    @Test
    public void testFlatmapCollection_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatmap(c -> Arrays.asList(c, Character.toUpperCase(c))).count();
        assertEquals(TEST_ARRAY.length * 2L, count);
    }

    @Test
    public void testFlatmapCollection() {
        // sequential fallback (small input)
        List<Character> small = createCharStream(new char[] { 'a', 'b' }).flatmap(c -> Arrays.asList(c, Character.toUpperCase(c))).boxed().toList();
        assertEquals(4, small.size());
        assertTrue(small.containsAll(Arrays.asList('a', 'A', 'b', 'B')));

        // empty stream
        assertEquals(0, createCharStream(new char[] {}).flatmap(c -> Arrays.asList((Character) c)).count());

        // empty collection
        assertEquals(0, createCharStream(TEST_ARRAY).flatmap(c -> java.util.Collections.<Character> emptyList()).count());

        // null collection
        assertEquals(0, createCharStream(TEST_ARRAY).flatmap(c -> (java.util.Collection<Character>) null).count());

        // null elements -> (char) 0
        char[] withNulls = createCharStream(new char[] { 'a', 'b' }).flatmap(c -> Arrays.asList((Character) null, c)).toArray();
        assertEquals(4, withNulls.length);
        java.util.Arrays.sort(withNulls);
        // Result should contain two (char) 0 and {'a','b'}
        assertEquals((char) 0, withNulls[0]);
        assertEquals((char) 0, withNulls[1]);
        assertEquals('a', withNulls[2]);
        assertEquals('b', withNulls[3]);
    }

    @Test
    public void testFlatMapToInt() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<IntStream> mapper = c -> IntStream.of(c - 'a', c - 'a' + 1);
        List<Integer> result = stream.flatMapToInt(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains(0));
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
    }

    @Test
    public void testFlatMapToInt_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatMapToInt(c -> IntStream.of((int) c)).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToInt_SequentialFallback() {
        List<Integer> result = createCharStream(new char[] { 'a' }).flatMapToInt(c -> IntStream.of((int) c)).toList();
        assertEquals(1, result.size());
        assertEquals('a', result.get(0));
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
    public void testFlatMapToObjCollection() {
        CharStream stream = createCharStream(new char[] { 'a', 'b' });
        CharFunction<Collection<String>> mapper = c -> {
            List<String> list = new ArrayList<>();
            list.add(String.valueOf(c));
            list.add(String.valueOf((char) (c + 1)));
            return list;
        };
        List<String> result = stream.flatmapToObj(mapper).toList();
        assertEquals(4, result.size());
        assertTrue(result.contains("a"));
        assertTrue(result.contains("b"));
        assertTrue(result.contains("c"));
    }

    @Test
    public void testFlatMapToObj_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatMapToObj(c -> Stream.of(String.valueOf(c))).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatmapToObj_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).flatmapToObj(c -> Arrays.asList(String.valueOf(c))).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToObj_SequentialFallback() {
        List<String> result = createCharStream(new char[] { 'a' }).flatMapToObj(c -> Stream.of(String.valueOf(c))).toList();
        assertEquals(1, result.size());
        assertEquals("a", result.get(0));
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
    public void testFlatmapToObjCollection() {
        List<String> result = createCharStream(new char[] { 'a', 'b' })
                .flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertEquals(4, result.size());
        assertTrue(result.containsAll(Arrays.asList("a", "A", "b", "B")));
    }

    @Test
    public void testFlatmapToObj_SequentialFallback() {
        List<String> result = createCharStream(new char[] { 'a' }).flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toUpperCase(c))))
                .toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testOnEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        List<Character> result = createCharStream(new char[] { 'a' }).peek(c -> count.incrementAndGet()).toList();
        assertEquals(1, result.size());
        assertEquals(1, count.get());
    }

    @Test
    public void testOnEach_ParallelPath() {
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
    public void testForEach_IteratorSplitStrategy() {
        AtomicInteger count = new AtomicInteger(0);
        createIteratorSplitStrategyCharStream('a', 'b', 'c', 'd', 'e').forEach(c -> count.incrementAndGet());
        assertEquals(5, count.get());
    }

    @Test
    public void testForEach_ParallelPath() {
        AtomicInteger count = new AtomicInteger(0);
        createCharStream(TEST_ARRAY).forEach(c -> count.incrementAndGet());
        assertEquals(TEST_ARRAY.length, count.get());
    }

    @Test
    public void testForEach_SequentialFallback() {
        AtomicInteger count = new AtomicInteger(0);
        createCharStream(new char[] { 'a' }).forEach(c -> count.incrementAndGet());
        assertEquals(1, count.get());
    }

    @Test
    public void testForEach() {
        CharStream stream = createCharStream(TEST_ARRAY);
        List<Character> consumed = new ArrayList<>();
        CharConsumer action = it -> {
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
    public void testToMap() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        Map<String, String> result = stream.toMap(c -> String.valueOf(c), c -> String.valueOf(c), (v1, v2) -> v1 + v2, ConcurrentHashMap::new);
        assertEquals(3, result.size());
        assertEquals("a", result.get("a"));
        assertEquals("b", result.get("b"));
        assertEquals("c", result.get("c"));
    }

    @Test
    public void testToMapWithMergeFunction() {
        Map<String, Integer> result = createCharStream(new char[] { 'a', 'b', 'a' }).toMap(c -> String.valueOf(c), c -> (int) c, (v1, v2) -> v1 + v2);
        assertEquals(2, result.size());
        assertEquals(97 + 97, (int) result.get("a"));
        assertEquals(98, (int) result.get("b"));
    }

    @Test
    public void testToMap_ParallelPath() {
        Map<Character, Integer> result = createCharStream(TEST_ARRAY).toMap(c -> c, c -> (int) c, (a, b) -> a, java.util.HashMap::new);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testToMap_SequentialFallback() {
        Map<String, String> result = createCharStream(new char[] { 'a' }).toMap(c -> String.valueOf(c), c -> String.valueOf(c).toUpperCase(), (v1, v2) -> v1,
                java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals("A", result.get("a"));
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
    public void testGroupTo_ParallelPath() {
        Map<Boolean, List<Character>> result = createCharStream(TEST_ARRAY).groupTo(c -> c < 'n', Collectors.toList(), java.util.HashMap::new);
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupTo_SequentialFallback() {
        Map<Boolean, List<Character>> result = createCharStream(new char[] { 'a' }).groupTo(c -> Character.isLowerCase(c), Collectors.toList(),
                java.util.HashMap::new);
        assertEquals(1, result.size());
        assertEquals(1, result.get(true).size());
    }

    @Test
    public void testReduceIdentity() {
        int sum = stream.reduce((char) 0, (c1, c2) -> (char) (c1 + c2));

        int sumExpected = N.toList(TEST_ARRAY).stream().mapToInt(c -> (int) c).sum();
        assertEquals(sumExpected, sum);

        sum = createCharStream(new char[] {}).reduce('Z', (c1, c2) -> c1);
        assertEquals('Z', sum);
    }

    @Test
    public void testReduceWithIdentity() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        CharBinaryOperator op = (c1, c2) -> (char) (c1 + c2 - 'a');
        char result = stream.reduce('a', op);
        assertEquals('d', result);

        CharStream emptyStream = createCharStream(new char[] {});
        char emptyResult = emptyStream.reduce('X', op);
        assertEquals('X', emptyResult);
    }

    @Test
    public void testReduceWithoutIdentity() {
        CharStream stream = createCharStream(new char[] { 'a', 'b', 'c' });
        CharBinaryOperator accumulator = (c1, c2) -> (char) (c1 + c2 - 'a');
        OptionalChar result = stream.reduce(accumulator);
        assertTrue(result.isPresent());
        assertEquals('d', result.get());

        CharStream emptyStream = createCharStream(new char[] {});
        OptionalChar emptyResult = emptyStream.reduce(accumulator);
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduce_WithIdentity_ParallelPath() {
        // reduce with identity using large array
        char result = createCharStream(TEST_ARRAY).reduce((char) 0, (c1, c2) -> (char) Math.max(c1, c2));
        assertEquals('z', result);
    }

    @Test
    public void testReduce_NoIdentity_ParallelPath() {
        OptionalChar result = createCharStream(TEST_ARRAY).reduce((c1, c2) -> (char) Math.max(c1, c2));
        assertTrue(result.isPresent());
        assertEquals('z', result.get());
    }

    @Test
    public void testReduce_SequentialFallback() {
        char result = createCharStream(new char[] { 'a' }).reduce('a', (c1, c2) -> (char) Math.max(c1, c2));
        assertEquals('a', result);

        OptionalChar opt = createCharStream(new char[] { 'z' }).reduce((c1, c2) -> (char) Math.max(c1, c2));
        assertTrue(opt.isPresent());
        assertEquals('z', opt.get());
    }

    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_SparseMatch() {
        assertEquals('o', createIteratorSplitStrategyCharStream('e', 'b', 'd', 'i', 'k', 'o').reduce('a', (left, right) -> (char) Math.max(left, right)));

        OptionalChar reduced = createIteratorSplitStrategyCharStream('e', 'b', 'd', 'i', 'k', 'o').reduce((left, right) -> (char) Math.max(left, right));
        assertTrue(reduced.isPresent());
        assertEquals('o', reduced.get());

        OptionalChar firstMatch = createIteratorSplitStrategyCharStream('e', 'b', 'd', 'i', 'k', 'o').findFirst(c -> {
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

        OptionalChar anyMatch = createIteratorSplitStrategyCharStream('e', 'b', 'd', 'i', 'k', 'o').findAny(c -> c == 'e' || c == 'i' || c == 'o');
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 'e' || anyMatch.get() == 'i' || anyMatch.get() == 'o');

        OptionalChar lastMatch = createIteratorSplitStrategyCharStream('e', 'b', 'd', 'i', 'k', 'o').findLast(c -> {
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
        assertEquals("abc", sb.toString());
    }

    @Test
    public void testCollect_ParallelPath() {
        List<Character> result = createCharStream(TEST_ARRAY).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertEquals(TEST_ARRAY.length, result.size());
    }

    @Test
    public void testCollect_SequentialFallback() {
        StringBuilder sb = createCharStream(new char[] { 'a' }).collect(StringBuilder::new, StringBuilder::append, StringBuilder::append);
        assertEquals("a", sb.toString());
    }

    @Test
    public void testCollect_IteratorSplitStrategy() {
        List<Character> result = createIteratorSplitStrategyCharStream('a', 'b', 'c').collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        assertHaveSameElements(List.of('a', 'b', 'c'), result);
    }

    @Test
    public void testAnyMatch() {
        assertTrue(createCharStream(TEST_ARRAY).anyMatch(c -> c == 'm'));
        assertFalse(createCharStream(TEST_ARRAY).anyMatch(c -> c == 'Z'));
        assertFalse(createCharStream(new char[] {}).anyMatch(c -> true));
    }

    @Test
    public void testAnyMatch_SequentialFallback() {
        assertTrue(createCharStream(new char[] { 'a' }).anyMatch(c -> c == 'a'));
        assertFalse(createCharStream(new char[] { 'a' }).anyMatch(c -> c == 'z'));
    }

    @Test
    public void testAllMatch() {
        assertTrue(createCharStream(TEST_ARRAY).allMatch(c -> c >= 'a' && c <= 'z'));
        assertFalse(createCharStream(TEST_ARRAY).allMatch(c -> c < 'z'));
        assertTrue(createCharStream(new char[] {}).allMatch(c -> false));
    }

    @Test
    public void testAllMatch_SequentialFallback() {
        assertTrue(createCharStream(new char[] { 'a' }).allMatch(c -> Character.isLowerCase(c)));
        assertFalse(createCharStream(new char[] { 'A' }).allMatch(c -> Character.isLowerCase(c)));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(createCharStream(TEST_ARRAY).noneMatch(c -> c == 'Z'));
        assertFalse(createCharStream(TEST_ARRAY).noneMatch(c -> c == 'a'));
        assertTrue(createCharStream(new char[] {}).noneMatch(c -> true));
    }

    // Cover the ITERATOR splitStrategy path for anyMatch / allMatch / noneMatch / collect / forEach
    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        assertTrue(createIteratorSplitStrategyCharStream('a', 'b', 'c', 'd', 'e').anyMatch(c -> c == 'e'));
        assertFalse(createIteratorSplitStrategyCharStream('a', 'b', 'c').anyMatch(c -> c == 'z'));

        assertTrue(createIteratorSplitStrategyCharStream('a', 'b', 'c').allMatch(c -> c >= 'a' && c <= 'z'));
        assertFalse(createIteratorSplitStrategyCharStream('a', 'b', 'C').allMatch(c -> c >= 'a' && c <= 'z'));

        assertTrue(createIteratorSplitStrategyCharStream('a', 'b', 'c').noneMatch(c -> c == 'z'));
        assertFalse(createIteratorSplitStrategyCharStream('a', 'b', 'c').noneMatch(c -> c == 'c'));
    }

    @Test
    public void testNoneMatch_SequentialFallback() {
        assertTrue(createCharStream(new char[] { 'a' }).noneMatch(c -> c == 'Z'));
        assertFalse(createCharStream(new char[] { 'a' }).noneMatch(c -> c == 'a'));
    }

    @Test
    public void testFindFirst_SequentialFallback() {
        OptionalChar found = createCharStream(new char[] { 'a' }).findFirst(c -> c == 'a');
        assertTrue(found.isPresent());
        assertEquals('a', found.get());

        OptionalChar notFound = createCharStream(new char[] { 'a' }).findFirst(c -> c == 'z');
        assertFalse(notFound.isPresent());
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
    public void testFindAny_SequentialFallback() {
        OptionalChar found = createCharStream(new char[] { 'a' }).findAny(c -> c == 'a');
        assertTrue(found.isPresent());
        assertEquals('a', found.get());

        OptionalChar notFound = createCharStream(new char[] { 'a' }).findAny(c -> c == 'z');
        assertFalse(notFound.isPresent());
    }

    @Test
    public void testFindAny() {
        CharStream stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar result = stream.findAny(c -> c == 'a');
        assertTrue(result.isPresent());
        assertEquals('a', result.get());

        stream = createCharStream(new char[] { 'd', 'b', 'a', 'c', 'a' });
        OptionalChar notFound = stream.findAny(c -> c == 'x');
        assertFalse(notFound.isPresent());

        OptionalChar empty = createCharStream(new char[] {}).findAny(c -> true);
        assertFalse(empty.isPresent());
    }

    @Test
    public void testFindLast_SequentialFallback() {
        OptionalChar found = createCharStream(new char[] { 'a' }).findLast(c -> c == 'a');
        assertTrue(found.isPresent());
        assertEquals('a', found.get());

        OptionalChar notFound = createCharStream(new char[] { 'a' }).findLast(c -> c == 'z');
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
    public void testZipWithBinaryOperator() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b', 'c' });
        CharStream streamB = CharStream.of('x', 'y', 'z');
        CharBinaryOperator zipper = (c1, c2) -> (char) (c1 + c2 - 'a');
        List<Character> result = streamA.zipWith(streamB, zipper).toList();
        assertEquals(3, result.size());
        assertHaveSameElements(List.of('x', (char) ('y' + 1), (char) ('z' + 2)), result);
    }

    @Test
    public void testZipWithBinaryOperatorWithNoneValues() {
        CharStream streamA = createCharStream(new char[] { 'a', 'b' });
        CharStream streamB = CharStream.of('x', 'y', 'z');
        char valA = '*';
        char valB = '#';
        CharBinaryOperator zipper = (c1, c2) -> {
            return (char) (c1 + c2 - 'a');
        };
        List<Character> result = streamA.zipWith(streamB, valA, valB, zipper).sorted().toList();
        assertEquals(3, result.size());
        assertHaveSameElements(List.of('x', (char) ('y' + 1), (char) ('z' + '*' - 'a')), result);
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
    public void testZipWithBinary_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).zipWith(CharStream.of(TEST_ARRAY), (a, b) -> (char) Math.max(a, b)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernary_ParallelPath() {
        long count = createCharStream(TEST_ARRAY).zipWith(CharStream.of(TEST_ARRAY), CharStream.of(TEST_ARRAY), (a, b, c) -> (char) Math.max(a, Math.max(b, c)))
                .count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_ParallelPath() {
        char[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createCharStream(TEST_ARRAY).zipWith(CharStream.of(shorter), (char) 0, (char) 0, (a, b) -> (char) Math.max(a, b)).count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithTernaryDefaults_ParallelPath() {
        char[] shorter = java.util.Arrays.copyOf(TEST_ARRAY, 10);
        long count = createCharStream(TEST_ARRAY)
                .zipWith(CharStream.of(shorter), CharStream.of(shorter), (char) 0, (char) 0, (char) 0, (a, b, c) -> (char) Math.max(a, Math.max(b, c)))
                .count();
        assertEquals(TEST_ARRAY.length, count);
    }

    @Test
    public void testZipWithBinaryDefaults_SequentialFallback() {
        List<Character> result = CharStream.of('a', 'b')
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .zipWith(CharStream.of('x'), '0', '?', (a, b) -> b == '?' ? a : b)
                .toList();

        assertEquals(Arrays.asList('x', 'b'), result);
    }

    @Test
    public void testIsParallel() {
        CharStream stream = createCharStream(TEST_ARRAY);
        assertTrue(stream.isParallel());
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
    public void testSequential_ParallelPath() {
        CharStream parallel = createCharStream(TEST_ARRAY);
        assertTrue(parallel.isParallel());
        CharStream seq = parallel.sequential();
        assertFalse(seq.isParallel());
        assertEquals(TEST_ARRAY.length, seq.count());
    }

    @Test
    public void testMaxThreadNum() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(testMaxThreadNum, ((ParallelArrayCharStream) createCharStream(TEST_ARRAY)).maxThreadNum());
    }

    @Test
    public void testSplitStrategy() throws IllegalAccessException, NoSuchFieldException {
        assertEquals(SplitStrategy.ARRAY, ((ParallelArrayCharStream) createCharStream(TEST_ARRAY)).splitStrategy());
    }

    @Test
    public void testAsyncExecutor() throws IllegalAccessException, NoSuchFieldException {
        assertTrue(((ParallelArrayCharStream) createCharStream(TEST_ARRAY)).asyncExecutor() != null);
    }

    @Test
    public void testOnClose() {
        CharStream stream = createCharStream(TEST_ARRAY);
        AtomicBoolean closedFlag = new AtomicBoolean(false);
        Runnable closeHandler = () -> closedFlag.set(true);

        CharStream newStream = stream.onClose(closeHandler);
        assertFalse(closedFlag.get());
        newStream.close();
        assertTrue(closedFlag.get());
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
    public void testOnCloseEmptyHandler() {
        CharStream stream = createCharStream(TEST_ARRAY);

        assertThrows(IllegalArgumentException.class, () -> stream.onClose(null));
        stream.close();
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final CharStream source = CharStream.of(new char[] { 1, 2, 3 }).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final char[] source = { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j' };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals('j', CharStream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals('j', CharStream.of(source).parallel(ps).reduce('?', (a, b) -> b));

        final List<Character> collected = CharStream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(Arrays.asList('a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j'), collected);
    }

    // ---- perf review 2026-09-26 G101 begin ----
    // G101-01: findFirst/findLast return the lowest/highest matching index for both split strategies (also over a sub-range)
    @Test
    public void testFindFirstFindLast_manyElements_bothSplitStrategies() {
        final char[] source = new char[2000];

        for (int i = 0; i < source.length; i++) {
            source[i] = (char) (1000 + i);
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(testMaxThreadNum).build();

            assertEquals((char) 1300, CharStream.of(source).parallel(ps).findFirst(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals((char) 2900, CharStream.of(source).parallel(ps).findLast(v -> v >= 1300 && v % 100 == 0).get());
            assertEquals((char) 1000, CharStream.of(source).parallel(ps).findFirst(v -> v == 1000 || v == 2999).get());
            assertEquals((char) 2999, CharStream.of(source).parallel(ps).findLast(v -> v == 1000 || v == 2999).get());
            assertEquals((char) 1000, CharStream.of(source).parallel(ps).findFirst(v -> true).get());
            assertEquals((char) 2999, CharStream.of(source).parallel(ps).findLast(v -> true).get());
            assertFalse(CharStream.of(source).parallel(ps).findFirst(v -> v < 0).isPresent());
            assertFalse(CharStream.of(source).parallel(ps).findLast(v -> v < 0).isPresent());

            assertEquals((char) 1100,
                    new ParallelArrayCharStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> true)
                            .get());
            assertEquals((char) 2899,
                    new ParallelArrayCharStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> true)
                            .get());
            assertFalse(
                    new ParallelArrayCharStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findFirst(v -> v == 1000)
                            .isPresent());
            assertFalse(
                    new ParallelArrayCharStream(source, 100, 1900, false, testMaxThreadNum, strategy, null, false, new ArrayList<>()).findLast(v -> v == 2999)
                            .isPresent());
        }
    }

    // ---- perf review 2026-09-26 G101 end ----
    // ---- deep review 2026-11-02 G107 begin ----
    // G107-01 (pin): the parallel flatMapArray workers index the mapped array directly; null and empty arrays contribute
    // nothing, every element of every non-empty array is emitted once, and a mapper exception propagates.
    @Test
    public void testFlatMapArray_parallelNullEmptyAndMultiElementArrays() {
        final char[] source = new char[37];
        for (int i = 0; i < source.length; i++) {
            source[i] = (char) ('a' + (i % 26));
        }

        final CharFunction<char[]> mapper = c -> {
            switch (c % 4) {
                case 0:
                    return null;
                case 1:
                    return new char[0];
                case 2:
                    return new char[] { c };
                default:
                    return new char[] { c, Character.toUpperCase(c), '#' };
            }
        };

        for (final int from : new int[] { 0, 3 }) {
            final int to = source.length - from;
            final char[] expected = CharStream.of(source, from, to).flatMapArray(mapper).toArray();
            Arrays.sort(expected);

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                for (int threads = 2; threads <= 5; threads++) {
                    final char[] actual = CharStream.of(source, from, to)
                            .parallel(new ParallelSettings(threads, strategy, null))
                            .flatMapArray(mapper)
                            .toArray();
                    Arrays.sort(actual);
                    assertArrayEquals(expected, actual, strategy + "/" + threads + "/" + from);
                }
            }
        }

        // Only null / empty arrays -> empty result; one source element per worker.
        assertEquals(0, CharStream.of('a', 'b', 'c', 'd').parallel(4).flatMapArray(c -> c % 2 == 0 ? null : new char[0]).count());
        assertArrayEquals(new char[] { 'x', 'x', 'x', 'x' }, CharStream.of('a', 'b', 'c', 'd').parallel(4).flatMapArray(c -> new char[] { 'x' }).toArray());

        final RuntimeException failure = new IllegalStateException("G107 boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> CharStream.of(source).parallel(3).flatMapArray(c -> {
            if (c == 'k') {
                throw failure;
            }

            return new char[] { c };
        }).toArray());
        assertTrue(thrown == failure || thrown.getCause() == failure, String.valueOf(thrown));
    }
    // ---- deep review 2026-11-02 G107 end ----

    private static CharStream par(final SplitStrategy strategy, final char... a) {
        return new ParallelArrayCharStream(a, 0, a.length, false, 4, strategy, null, false, null);
    }

    @Test
    public void testDropWhileDropsEverything() {
        final char[] a = new char[200];

        for (int i = 0; i < a.length; i++) {
            a[i] = (char) ('a' + (i % 26));
        }

        assertEquals(0, par(null, a).dropWhile(c -> true).count());
    }

    @Test
    public void testDropWhileKeepsTail() {
        final char[] r = par(null, 'a', 'a', 'a', 'b', 'c', 'd').dropWhile(c -> c == 'a').sorted().toArray();
        assertArrayEquals(new char[] { 'b', 'c', 'd' }, r);
    }

    @Test
    public void testReduceArraySplitWithEmptySlice() {
        assertEquals('e', par(SplitStrategy.ARRAY, 'a', 'b', 'c', 'd', 'e').reduce((x, y) -> x > y ? x : y).get());
    }

    @Test
    public void testZipWithSequentialFallback() {
        final char[] single = { 'a' };
        assertArrayEquals(new char[] { 'b' },
                new ParallelArrayCharStream(single, 0, 1, false, 4, null, null, false, null).zipWith(CharStream.of('b'), (x, y) -> x > y ? x : y).toArray());
        assertArrayEquals(new char[] { 'c' },
                new ParallelArrayCharStream(single, 0, 1, false, 4, null, null, false, null).zipWith(CharStream.of('b'), CharStream.of('c'), (x, y, z) -> z)
                        .toArray());
    }

    private static CharStream createCharStreamWithStrategy(final SplitStrategy strategy, final int threads, final char... elements) {
        return new ParallelArrayCharStream(elements, 0, elements.length, false, threads, strategy, null, false, null);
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
            // flatMap: iteratorEx(), hasNext(), nextChar()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char iteratorEx close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMap(c -> {
                            if (c == 'a') {
                                return CharStream.empty();
                            }

                            return new ArrayCharStream(new char[] { c }) {
                                @Override
                                CharIteratorEx iteratorEx() {
                                    throw new IllegalStateException("char iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char iteratorEx close boom");
                            });
                        }));

                assertEquals("char iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char hasNext close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMap(c -> {
                            if (c == 'a') {
                                return CharStream.empty();
                            }

                            return CharStream.of(new CharIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("char hasNext boom");
                                }

                                @Override
                                public char nextChar() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char hasNext close boom");
                            });
                        }));

                assertEquals("char hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char next close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMap(c -> {
                            if (c == 'a') {
                                return CharStream.empty();
                            }

                            return CharStream.of(new CharIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public char nextChar() {
                                    throw new IllegalStateException("char next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char next close boom");
                            });
                        }));

                assertEquals("char next boom", thrown.getMessage());
            }

            // flatMapToInt: iteratorEx(), hasNext(), nextInt()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->int iteratorEx close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToInt(c -> {
                            if (c == 'a') {
                                return IntStream.empty();
                            }

                            return new ArrayIntStream(new int[] { c }) {
                                @Override
                                IntIteratorEx iteratorEx() {
                                    throw new IllegalStateException("char->int iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->int iteratorEx close boom");
                            });
                        }));

                assertEquals("char->int iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->int hasNext close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToInt(c -> {
                            if (c == 'a') {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("char->int hasNext boom");
                                }

                                @Override
                                public int nextInt() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->int hasNext close boom");
                            });
                        }));

                assertEquals("char->int hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->int next close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToInt(c -> {
                            if (c == 'a') {
                                return IntStream.empty();
                            }

                            return IntStream.of(new IntIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public int nextInt() {
                                    throw new IllegalStateException("char->int next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->int next close boom");
                            });
                        }));

                assertEquals("char->int next boom", thrown.getMessage());
            }

            // flatMapToObj: iteratorEx(), hasNext(), next()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->obj iteratorEx close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToObj(c -> {
                            if (c == 'a') {
                                return Stream.<String> empty();
                            }

                            return new ArrayStream<String>(new String[] { String.valueOf(c) }) {
                                @Override
                                ObjIteratorEx<String> iteratorEx() {
                                    throw new IllegalStateException("char->obj iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->obj iteratorEx close boom");
                            });
                        }));

                assertEquals("char->obj iteratorEx boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->obj hasNext close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToObj(c -> {
                            if (c == 'a') {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("char->obj hasNext boom");
                                }

                                @Override
                                public String next() {
                                    return null;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->obj hasNext close boom");
                            });
                        }));

                assertEquals("char->obj hasNext boom", thrown.getMessage());
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertFailureSurfacesWithMappedStreamAlreadyClosed(closed, "char->obj next close boom",
                        createCharStreamWithStrategy(strategy, 2, 'a', 'b').flatMapToObj(c -> {
                            if (c == 'a') {
                                return Stream.<String> empty();
                            }

                            return Stream.of(new Iterator<String>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public String next() {
                                    throw new IllegalStateException("char->obj next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("char->obj next close boom");
                            });
                        }));

                assertEquals("char->obj next boom", thrown.getMessage());
            }
        }
    }

    @Test
    public void testFlatMapAndFlatMapArrayEarlyCloseConcurrency() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 5; iter++) {
                try (CharStream s = createCharStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMapArray(c -> new char[] { c, c, c, c })) {
                    final CharIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextChar();
                }

                try (CharStream s = createCharStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMap(c -> CharStream.of(c, c, c))) {
                    final CharIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextChar();
                }

                try (IntStream s = createCharStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMapToInt(c -> IntStream.of(c, c + 1, c + 2))) {
                    final IntIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextInt();
                }

                try (Stream<Character> s = createCharStreamWithStrategy(strategy, 4, TEST_ARRAY).flatMapToObj(c -> Stream.of(c, c, c))) {
                    final Iterator<Character> it = s.iterator();
                    assertTrue(it.hasNext());
                    it.next();
                }
            }
        }
    }

    @Test
    public void testToMapAndGroupToRewrittenParallelPathsAndEdgeCases() {
        // 1. toMap happy path under SplitStrategy.ITERATOR
        final Map<Integer, Integer> iterMap = createIteratorSplitStrategyCharStream('a', 'b', 'c', 'd', 'e', 'f').toMap(c -> (c - 'a') % 2, c -> c - 'a' + 1,
                Integer::sum, HashMap::new);
        assertEquals(9, iterMap.get(0));
        assertEquals(12, iterMap.get(1));

        // 2. toMap / groupTo merge partial results in slice order under SplitStrategy.ARRAY, so encounter order is kept for
        //    mergeFunction, LinkedHashMap key order and order-sensitive downstream collectors. 256 elements with a yield per
        //    element make the workers interleave, so handing out elements through a shared cursor (what the former boxed()
        //    delegation did whatever the split strategy) reliably breaks the orders checked here.
        final char[] ordered = new char[256];

        for (int i = 0; i < ordered.length; i++) {
            ordered[i] = (char) ('a' + i);
        }

        final Map<String, String> expectedOrderMap = CharStream.of(ordered)
                .toMap(c -> c % 2 == 0 ? "even" : "odd", String::valueOf, (a, b) -> a + "," + b, HashMap::new);
        final List<Character> expectedKeyOrder = CharStream.of(ordered).boxed().toList();
        final Map<Integer, List<Character>> expectedGroups = CharStream.of(ordered).groupTo(c -> c & 3, Collectors.toList(), HashMap::new);

        for (int round = 0; round < 5; round++) {
            final Map<String, String> orderMap = createCharStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).toMap(c -> {
                Thread.yield();
                return c % 2 == 0 ? "even" : "odd";
            }, String::valueOf, (a, b) -> a + "," + b, HashMap::new);
            assertEquals(expectedOrderMap, orderMap);

            final Map<Character, Character> keyOrderMap = createCharStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).toMap(c -> {
                Thread.yield();
                return c;
            }, c -> c, (a, b) -> a, java.util.LinkedHashMap::new);
            assertEquals(expectedKeyOrder, new ArrayList<>(keyOrderMap.keySet()));

            final Map<Integer, List<Character>> grouped = createCharStreamWithStrategy(SplitStrategy.ARRAY, 4, ordered).groupTo(c -> {
                Thread.yield();
                return c & 3;
            }, Collectors.toList(), HashMap::new);
            assertEquals(expectedGroups, grouped);
        }

        // 3. toMap permits null keys with HashMap, rejects null mapFactory result
        final Map<String, Integer> nullKeyMap = createCharStreamWithStrategy(SplitStrategy.ARRAY, 2, 'a', 'b', 'c').toMap(c -> (String) null, c -> 1,
                Integer::sum, HashMap::new);
        assertEquals(3, nullKeyMap.get(null));

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            assertThrows(NullPointerException.class,
                    () -> createCharStreamWithStrategy(strategy, 2, 'a', 'b').toMap(c -> c, c -> c, (a, b) -> a, () -> (Map<Character, Character>) null));
        }

        // 4. groupTo happy path under SplitStrategy.ITERATOR
        final Map<Integer, Long> iterGrouped = createIteratorSplitStrategyCharStream('a', 'b', 'c', 'd', 'e', 'f').groupTo(c -> (c - 'a') % 2,
                Collectors.counting(), HashMap::new);
        assertEquals(3L, iterGrouped.get(0));
        assertEquals(3L, iterGrouped.get(1));

        // 5. groupTo closes source stream when downstream Collector accessor throws
        final AtomicBoolean closedOnAccessorFailure = new AtomicBoolean(false);
        final Collector<Character, List<Character>, List<Character>> failingAccessorCollector = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Character>> supplier() {
                throw new IllegalStateException("char supplier accessor boom");
            }

            @Override
            public java.util.function.BiConsumer<List<Character>, Character> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Character>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Character>, List<Character>> finisher() {
                return x -> x;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
        assertThrows(IllegalStateException.class,
                () -> createCharStreamWithStrategy(SplitStrategy.ARRAY, 2, 'a', 'b', 'c').onClose(() -> closedOnAccessorFailure.set(true))
                        .groupTo(c -> c, failingAccessorCollector, HashMap::new));
        assertTrue(closedOnAccessorFailure.get());

        // 6. groupTo null-key rejection, nullable downstream containers, IDENTITY_FINISH skipping finisher, non-IDENTITY_FINISH replacement
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicBoolean closedOnNullKey = new AtomicBoolean(false);
            // (round 12, D1): a null key is permitted now (was NullPointerException); the stream is still closed.
            assertEquals(java.util.Collections.singletonMap(null, 3L),
                    createCharStreamWithStrategy(strategy, 2, 'a', 'b', 'c').onClose(() -> closedOnNullKey.set(true))
                            .groupTo(c -> (String) null, Collectors.counting(), HashMap::new));
            assertTrue(closedOnNullKey.get());

            final AtomicInteger nullSupplierCalls = new AtomicInteger(0);
            final AtomicInteger nullAccumCalls = new AtomicInteger(0);
            final Collector<Character, Object, Object> nullContainerCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<Object> supplier() {
                    return () -> {
                        nullSupplierCalls.incrementAndGet();
                        return null;
                    };
                }

                @Override
                public java.util.function.BiConsumer<Object, Character> accumulator() {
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
            final Map<String, Object> nullContainerMap = createCharStreamWithStrategy(strategy, 2, 'a', 'b', 'c', 'd').groupTo(c -> "same",
                    nullContainerCollector, HashMap::new);
            assertTrue(nullContainerMap.containsKey("same"));
            assertNull(nullContainerMap.get("same"));
            assertEquals(4, nullAccumCalls.get());
            // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
            assertEquals(4, nullSupplierCalls.get());

            final Collector<Character, List<Character>, Integer> nonIdentityCollector = Collector.of(ArrayList::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            }, List::size);
            final Map<Integer, Integer> finishedMap = createCharStreamWithStrategy(strategy, 2, 'a', 'b', 'c', 'd').groupTo(c -> (c - 'a') % 2,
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
            final CharStream par = createCharStream('a', 'b', 'c');
            final CharStream seq = par.sequential();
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
            final CharStream par = createCharStream('a', 'b', 'c');
            final CharStream seq = par.sequential();
            seq.onClose(() -> {
                throw new IllegalArgumentException("seq close failure");
            });

            final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, par::close);
            assertEquals("seq close failure", thrown.getMessage());
        }

        // Both super.close() and seq.close() throw -> seq exception suppressed on primary
        {
            final CharStream par = createCharStream('a', 'b', 'c');
            final CharStream seq = par.sequential();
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
        final char[] backing = new char[64];

        for (int i = 0; i < backing.length; i++) {
            backing[i] = (char) (i + 1);
        }

        final char last = backing[backing.length - 1];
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
                createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).forEach(c -> count.incrementAndGet());
                return count.get();
            });
            ops.put("toMap", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).toMap(c -> c, c -> c, (a, b) -> a, HashMap::new).size());
            ops.put("groupTo",
                    () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing)
                            .groupTo(c -> c & 1, java.util.stream.Collectors.counting(), HashMap::new)
                            .size());
            ops.put("reduce(identity)", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).reduce((char) 0, (a, b) -> (char) (a + b)));
            ops.put("reduce", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).reduce((a, b) -> (char) (a + b)).get());
            ops.put("collect",
                    () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing)
                            .collect(AtomicInteger::new, (acc, c) -> acc.incrementAndGet(), (a, b) -> a.addAndGet(b.get()))
                            .get());
            ops.put("anyMatch", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).anyMatch(c -> false));
            ops.put("allMatch", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).allMatch(c -> true));
            ops.put("noneMatch", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).noneMatch(c -> false));
            ops.put("findFirst", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findFirst(c -> c == last).get());
            ops.put("findAny", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findAny(c -> c == last).get());
            ops.put("findLast", () -> createCharStreamWithStrategy(SplitStrategy.ITERATOR, 4, backing).findLast(c -> c == backing[0]).get());

            final Map<String, Object> expected = new java.util.LinkedHashMap<>();
            expected.put("forEach", backing.length);
            expected.put("toMap", backing.length);
            expected.put("groupTo", 2);
            expected.put("reduce(identity)", CharStream.of(backing).reduce((char) 0, (a, b) -> (char) (a + b)));
            expected.put("reduce", CharStream.of(backing).reduce((a, b) -> (char) (a + b)).get());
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
        assertCharZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(CharStream.of((char) 10, (char) 20), (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (char) (a + b);
                }));

        // 3-arg zipWith
        assertCharZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(CharStream.of((char) 10, (char) 20),
                CharStream.of((char) 100, (char) 101), (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (char) (a + b);
                }));

        // 2-arg zipWith with defaults
        assertCharZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(CharStream.of((char) 10, (char) 20), (char) 0, (char) 0, (a, b) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (char) (a + b);
                }));

        // 3-arg zipWith with defaults
        assertCharZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(CharStream.of((char) 10, (char) 20),
                CharStream.of((char) 100, (char) 101), (char) 0, (char) 0, (char) 0, (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return (char) (a + b);
                }));
    }

    @FunctionalInterface
    private interface CharZipFactory {
        CharStream create(CharStream source, CountDownLatch slowStarted, CountDownLatch releaseLatch, AtomicBoolean interrupted,
                CountDownLatch interruptedLatch);
    }

    private static void assertCharZipCancelsOnEarlyClose(final CharZipFactory factory) throws InterruptedException {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final CharStream source = new ParallelArrayCharStream(new char[] { 1, 2 }, 0, 2, false, 2, SplitStrategy.ARRAY, null, true, null);

        try {
            try (CharStream zipped = factory.create(source, slowStarted, releaseLatch, interrupted, interruptedLatch)) {
                final CharIterator it = zipped.iterator();
                assertTrue(it.hasNext());
                it.nextChar();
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
        try (ParallelArrayCharStream s = new ParallelArrayCharStream(new char[] { 'a', 'b' }, 0, 2, false, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        org.junit.jupiter.api.Assertions.assertArrayEquals(new char[] { 'x', 'y' },
                CharStream.of('x').parallel(4).flatMapArray(c -> new char[] { c, (char) (c + 1) }).toArray());

        for (final BaseStream.SplitStrategy strategy : BaseStream.SplitStrategy.values()) {
            final AtomicBoolean closed = new AtomicBoolean();
            final java.util.List<String> res = new ParallelArrayCharStream(new char[] { 'a', 'b', 'c', 'd', 'e' }, 0, 5, false, 3, strategy, null, false, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArrayToObj(c -> c == 'b' ? null : (c == 'd' ? new String[0] : new String[] { "1" + c, "2" + c }))
                    .toList();
            java.util.Collections.sort(res);
            assertEquals(java.util.Arrays.asList("1a", "1c", "1e", "2a", "2c", "2e"), res);
            assertTrue(closed.get());
        }

        assertEquals(java.util.Arrays.asList("x", "z"),
                CharStream.of('z').parallel(4).flatMapArrayToObj(c -> new String[] { "x", String.valueOf(c) }).toList());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> CharStream.of('a', 'b', 'c').parallel(2).flatMapArrayToObj(c -> {
            if (c == 'b') {
                throw new IllegalStateException("boom");
            }
            return new String[] { String.valueOf(c) };
        }).toList());
    }
}
